#!/usr/bin/env python3
"""Train (fine-tune from scratch) the Persian line / digit recogniser.

This is a real training script: it builds the dataset, runs the optimiser, saves
checkpoints, measures CER/WER on held-out documents and exports ONNX.  It refuses
to run — and refuses to write a model card — when there is not enough verified
data, because a "successful training" that trained on fifteen lines is a lie told
in JSON.

Usage
-----
    python tools/training/train_text.py --dataset dataset.zip --target text --out runs/text-v1
    python tools/training/train_text.py --dataset ds/ --target digits --out runs/digits-v1 --epochs 20

Outputs (in --out)
------------------
    best.pt              checkpoint with the charset and metadata
    model.onnx           deployable model, input [1,1,H,W] -> logits [1,T,C]
    charset.txt          one token per line; line 0 is the CTC blank
    model_card.json      what the app's training centre imports (metrics included)
    evaluation.json      full metrics on the test split
    predictions.jsonl    every test prediction, so the numbers can be re-derived
    report.md            human-readable summary, including what was *not* achieved
"""
from __future__ import annotations

import argparse
import io
import json
import os
import random
import time

import numpy as np
import torch
import torch.nn as nn

import dataset as dsmod
import metrics as M
import persian_norm as pn
from text_model import (
    TARGET_SHAPES,
    TextCRNN,
    build_charset,
    decode,
    encode,
    export_onnx,
    save_checkpoint,
)

MIN_TRAIN_SAMPLES = 30
MIN_VALIDATION_SAMPLES = 5


# ------------------------------------------------------------------ images


def load_gray(blob: bytes):
    from PIL import Image

    img = Image.open(io.BytesIO(blob)).convert("L")
    return img


def prepare(img, height: int, width: int, augment: bool = False, rng: random.Random | None = None):
    """Aspect-preserving resize to the model's height, then pad to [H, W]."""
    from PIL import Image

    rng = rng or random.Random(0)
    w, h = img.size
    scale = height / max(1, h)
    nw = max(1, min(width, int(round(w * scale))))
    img = img.resize((nw, height), Image.BILINEAR)
    if augment:
        angle = rng.uniform(-1.2, 1.2)
        img = img.rotate(angle, resample=Image.BILINEAR, fillcolor=255)
        # Contrast / brightness jitter: pen pressure and lamp differences.
        arr = np.asarray(img, dtype=np.float32)
        arr = arr * rng.uniform(0.88, 1.08) + rng.uniform(-14, 14)
        arr = np.clip(arr, 0, 255)
        if rng.random() < 0.25:
            arr = arr + np.random.normal(0, rng.uniform(2, 6), arr.shape)
        img = Image.fromarray(np.clip(arr, 0, 255).astype(np.uint8))
    canvas = Image.new("L", (width, height), 255)
    canvas.paste(img, (0, 0))
    arr = np.asarray(canvas, dtype=np.float32) / 255.0
    ink = 1.0 - arr                                  # ink = dark
    return torch.from_numpy(ink).unsqueeze(0)         # [1, H, W]


def batch_to_tensor(samples, charset, height, width, augment=False):
    xs = [prepare(load_gray(s.image), height, width, augment) for s in samples]
    x = torch.stack(xs)
    targets, target_lens = [], []
    for s in samples:
        ids = encode(s.canonical, charset)
        if not ids:
            ids = [1]
        targets.extend(ids)
        target_lens.append(len(ids))
    return x, torch.tensor(targets, dtype=torch.long), torch.tensor(target_lens, dtype=torch.long)


# ------------------------------------------------------------------ evaluation


def predict_all(model, samples, charset, height, width, batch=16):
    model.eval()
    out = []
    with torch.no_grad():
        for i in range(0, len(samples), batch):
            chunk = samples[i:i + batch]
            x = torch.stack([prepare(load_gray(s.image), height, width) for s in chunk])
            logits = model(x)
            for s, row in zip(chunk, logits):
                out.append(M.Pair(reference=s.canonical, hypothesis=decode(row, charset), category=s.category))
    return out


def evaluate(model, samples, charset, height, width) -> dict:
    if not samples:
        return M.evaluate([])
    return M.evaluate(predict_all(model, samples, charset, height, width))


# ------------------------------------------------------------------ training


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description="Train the formocr Persian CRNN")
    ap.add_argument("--dataset", required=True, help="zip exported by the app, or a synth_lines.py dir")
    ap.add_argument("--target", choices=["text", "digits"], default="text")
    ap.add_argument("--out", required=True)
    ap.add_argument("--epochs", type=int, default=12)
    ap.add_argument("--batch", type=int, default=8)
    ap.add_argument("--lr", type=float, default=1e-3)
    ap.add_argument("--seed", type=int, default=1234)
    ap.add_argument("--min-train", type=int, default=MIN_TRAIN_SAMPLES)
    ap.add_argument("--max-train", type=int, default=20000)
    ap.add_argument("--baseline", default=None,
                    help="directory of a previous run (its model_card.json) to compare against")
    ap.add_argument("--threads", type=int, default=2)
    args = ap.parse_args(argv)

    torch.manual_seed(args.seed)
    random.seed(args.seed)
    np.random.seed(args.seed)
    torch.set_num_threads(max(1, args.threads))
    os.makedirs(args.out, exist_ok=True)
    t_start = time.time()

    manifest, raw = dsmod.read_dataset(args.dataset)
    ds = dsmod.build(raw, target=args.target)
    print(f"[data] {dsmod.summary(ds)}")
    print(dsmod.split_counts(ds))
    for w in ds.warnings:
        print(f"[data] warning: {w}")

    problems = dsmod.training_problems(ds)
    if len(ds.train) < args.min_train:
        problems.append(f"not enough verified training samples for '{args.target}': "
                        f"{len(ds.train)} < {args.min_train} - please add more samples via the Lab")
    if problems:
        msg = "; ".join(problems)
        print(f"[data] REFUSING: {msg}")
        with open(os.path.join(args.out, "REFUSED.txt"), "w", encoding="utf-8") as f:
            f.write(msg + "\n\n" + dsmod.summary(ds) + "\n")
        return 2
    if len(ds.validation) < MIN_VALIDATION_SAMPLES:
        print(f"[data] warning: only {len(ds.validation)} validation samples; "
              "the checkpoint choice will be noisy")

    train = ds.train[: args.max_train]
    height, width = TARGET_SHAPES[args.target]
    charset = build_charset([s.canonical for s in train], args.target)
    print(f"[model] target={args.target} input={height}x{width} classes={len(charset)}")

    model = TextCRNN(n_classes=len(charset), width=width, height=height)
    opt = torch.optim.AdamW(model.parameters(), lr=args.lr, weight_decay=1e-4)
    ctc = nn.CTCLoss(blank=0, zero_infinity=True)

    best_cer = float("inf")
    best_path = os.path.join(args.out, "best.pt")
    history = []
    rng = random.Random(args.seed)

    for epoch in range(1, args.epochs + 1):
        model.train()
        order = list(range(len(train)))
        rng.shuffle(order)
        epoch_loss = 0.0
        batches = 0
        for start in range(0, len(order), args.batch):
            chunk = [train[i] for i in order[start:start + args.batch]]
            chunk = [s for s in chunk if encode(s.canonical, charset)]
            if not chunk:
                continue
            x, targets, target_lens = batch_to_tensor(chunk, charset, height, width, augment=True)
            logits = model(x)                              # [B, T, C]
            log_probs = logits.log_softmax(dim=-1).permute(1, 0, 2)   # [T, B, C]
            input_lens = model.input_lengths(len(chunk), x.device)
            loss = ctc(log_probs, targets, input_lens, target_lens)
            opt.zero_grad()
            loss.backward()
            nn.utils.clip_grad_norm_(model.parameters(), 5.0)
            opt.step()
            epoch_loss += float(loss.item())
            batches += 1
        mean_loss = epoch_loss / max(1, batches)
        val = evaluate(model, ds.validation, charset, height, width)
        improved = val["cer"] < best_cer
        if improved:
            best_cer = val["cer"]
            save_checkpoint(best_path, model, charset, {
                "target": args.target, "epoch": epoch, "val_cer": best_cer,
                "samples": len(train), "dataset": os.path.basename(args.dataset),
            })
        history.append({
            "epoch": epoch, "train_loss": round(mean_loss, 6),
            "val_cer": val["cer"], "val_wer": val["wer"], "improved": improved,
        })
        print(f"[epoch {epoch:02d}] loss={mean_loss:.4f} val_cer={val['cer']:.4f} "
              f"val_wer={val['wer']:.4f}{' *' if improved else ''}")

    if not os.path.exists(best_path):
        print("[train] no checkpoint was produced; that is a failure, not a result")
        return 3

    model, charset, meta = __import__("text_model").load_checkpoint(best_path)
    export_onnx(model, os.path.join(args.out, "model.onnx"))
    with open(os.path.join(args.out, "charset.txt"), "w", encoding="utf-8") as f:
        f.write("\n".join(charset) + "\n")

    test = evaluate(model, ds.test, charset, height, width) if ds.test else None
    validation = evaluate(model, ds.validation, charset, height, width)
    baseline_card = None
    if args.baseline:
        bpath = os.path.join(args.baseline, "model_card.json")
        if os.path.exists(bpath):
            baseline_card = json.load(open(bpath, encoding="utf-8"))
            baseline_card = baseline_card.get("metrics", baseline_card)
    decision = M.gate(test, baseline_card) if test else None

    elapsed = round(time.time() - t_start, 1)
    card_metrics = dict(test or {})
    card_metrics["validation"] = {"cer": validation.get("cer"), "wer": validation.get("wer")}
    card = {
        "id": f"{args.target}-{int(time.time())}",
        "name": f"{'متن فارسی' if args.target == 'text' else 'ارقام'} — {os.path.basename(args.out)}",
        "category": args.target,
        "version": time.strftime("%Y.%m.%d-%H%M"),
        "trained_at": int(time.time() * 1000),
        "samples": len(train),
        "file": "model.onnx",
        "charset": "charset.txt",
        "metrics": card_metrics,
        "evaluation_split": "test",
        "input": {"height": height, "width": width, "classes": len(charset)},
        "dataset": {
            "name": os.path.basename(args.dataset),
            "groups": ds.counts()["groups"],
            "train": len(ds.train), "validation": len(ds.validation), "test": len(ds.test),
        },
        "training": {"epochs": args.epochs, "batch": args.batch, "lr": args.lr,
                     "seconds": elapsed, "history": history},
        "gate": decision,
        "notes": "آموزش واقعی روی دادهٔ تأییدشده؛ سنجه‌ها از بخش آزمون (برگه‌های جدا) هستند.",
    }
    with open(os.path.join(args.out, "model_card.json"), "w", encoding="utf-8") as f:
        json.dump(card, f, ensure_ascii=False, indent=2)
    with open(os.path.join(args.out, "evaluation.json"), "w", encoding="utf-8") as f:
        json.dump({"test": test, "validation": validation, "gate": decision,
                   "baseline": baseline_card,
                   "counts": ds.counts(), "warnings": ds.warnings}, f,
                  ensure_ascii=False, indent=2)
    if test:
        with open(os.path.join(args.out, "predictions.jsonl"), "w", encoding="utf-8") as f:
            for p in predict_all(model, ds.test, charset, height, width):
                f.write(json.dumps({"reference": p.reference, "hypothesis": p.hypothesis,
                                    "category": p.category}, ensure_ascii=False) + "\n")

    write_report(os.path.join(args.out, "report.md"), args, ds, test, validation, decision,
                 card, elapsed, baseline_card)
    print(f"[done] {args.out}: checkpoint, onnx, charset, card, evaluation ({elapsed}s)")
    if test:
        print(f"[test] n={test['test_samples']} cer={test['cer']:.4f} wer={test['wer']:.4f} "
              f"exact={test['exact']:.3f}")
    if decision:
        print(f"[gate] promote={decision['promote']} reasons={decision['reasons']}")
    return 0


def write_report(path, args, ds, test, validation, decision, card, elapsed, baseline_card=None):
    lines = [
        f"# نتیجهٔ آموزش — {card['name']}",
        "",
        f"- دسته (مدل): `{args.target}`  •  ورودی: `{card['input']['height']}×{card['input']['width']}`",
        f"- نمونه‌های آموزش: **{len(ds.train)}**  •  اعتبارسنجی: {len(ds.validation)}  •  آزمون: {len(ds.test)}",
        f"- برگه‌های (گروه‌های) مستقل: {ds.counts()['groups']}  •  تکراری حذف‌شده: {ds.counts()['duplicates']}"
        f"  •  ردشده: {ds.counts()['rejected']}",
        f"- زمان آموزش: {elapsed} ثانیه  •  دوره‌ها: {args.epochs}",
        "",
        "## سنجه‌ها",
        "",
    ]
    if test:
        lines += [
            "| سنجه | مقدار |",
            "|---|---|",
            f"| CER (آزمون) | {test['cer']:.4f} |",
            f"| WER (آزمون) | {test['wer']:.4f} |",
            f"| تطابق کامل | {test['exact']:.4f} |",
            f"| تعداد نمونه آزمون | {test['test_samples']} |",
            "",
        ]
        per = test.get("per_category", {})
        if per:
            lines += ["| دسته | n | CER | تطابق کامل |", "|---|---|---|---|"]
            for cat, v in per.items():
                lines.append(f"| {cat} | {v['n']} | {v['cer']:.4f} | {v['exact']:.4f} |")
            lines.append("")
    else:
        lines += ["بخش آزمون خالی بود؛ هیچ عدد آزمونی گزارش نمی‌شود.", ""]
    if validation:
        lines += [f"اعتبارسنجی: CER {validation['cer']:.4f} • WER {validation['wer']:.4f}", ""]
    if decision:
        lines += ["## دروازهٔ ارتقا", ""]
        lines.append(f"- نتیجه: **{'ارتقا مجاز' if decision['promote'] else 'ارتقا مسدود'}**")
        for r in decision["reasons"]:
            lines.append(f"- دلیل: {r}")
        for n in decision["notes"]:
            lines.append(f"- یادداشت: {n}")
        lines.append("")
    if baseline_card:
        lines += ["## مقایسه با مبنا", "",
                  f"- CER مبنا: {baseline_card.get('cer')}  •  CER نامزد: {(test or {}).get('cer')}", ""]
    if ds.warnings:
        lines += ["## هشدارها", ""] + [f"- {w}" for w in ds.warnings] + [""]
    lines += [
        "## آنچه این گزارش نمی‌گوید",
        "",
        "این اعداد فقط دربارهٔ همان برگه‌هایی است که در مجموعه بوده‌اند. مدل روی خطِ دست‌نویسِ",
        "این فرم آموزش دیده؛ دربارهٔ فونت‌ها، دوربین‌ها یا فرم‌های دیگر ادعایی ندارد.",
        "",
    ]
    with open(path, "w", encoding="utf-8") as f:
        f.write("\n".join(lines))


if __name__ == "__main__":
    raise SystemExit(main())
