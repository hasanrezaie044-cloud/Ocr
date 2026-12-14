#!/usr/bin/env python3
"""Generates a synthetic Persian line corpus in the app's export format.

Why this exists
---------------
Real training data comes from the phone.  But a training pipeline that has never
been executed is not a pipeline — and the first thing a new install has is zero
samples.  This generator renders Persian text lines with the same fonts the app
bundles, in the same layout the trainer expects, so that:

* CI can run a real (small) training job end to end on every push and prove the
  code path works;
* a user can pre-train a usable starting point before collecting anything;
* the dataset reader, the splitter and the trainer can be tested without a phone.

It is honest about what it is: `manifest.json` records `"source": "synthetic"`,
and the synthetic corpus is a *starting point*, not evidence about real
handwriting.  Numbers measured on it are never presented as product accuracy.

Each "document" is a group with its own font, size and jitter, so the
document-level split used by the trainer has something meaningful to separate.
"""
from __future__ import annotations

import argparse
import io
import json
import os
import random

from PIL import Image, ImageDraw, ImageFont

PERSIAN_DIGITS = "۰۱۲۳۴۵۶۷۸۹"

WORDS = [
    "اصفهان", "فولاد", "بالعکس", "بهارستان", "کارتکس", "نیمه", "اول", "دوم",
    "باغ", "فردوس", "مسیر", "سفر", "راننده", "خودرو", "ساعت", "کیلومتر",
    "عوارض", "بزرگراه", "هتل", "غذا", "سوخت", "تعمیر", "بار", "خالی",
    "شرکت", "آتیه", "تعاون", "سپاهان", "فرم", "صورت", "حساب", "ماه",
    "مبلغ", "ریال", "تومان", "دریافت", "پرداخت", "تأیید", "امضا", "تاریخ",
]


def fa_number(rng: random.Random, digits: int) -> str:
    return "".join(rng.choice(PERSIAN_DIGITS) for _ in range(digits))


def make_text(rng: random.Random, kind: str) -> tuple[str, str]:
    """Returns (category, transcript)."""
    if kind == "date":
        # A valid Jalali shape: the validator (and the app) rejects month 13.
        month = rng.randint(1, 12)
        day = rng.randint(1, 28)
        return "date", f"۱۴۰۵/{month:02d}/{day:02d}".translate(
            str.maketrans("0123456789", PERSIAN_DIGITS)
        )
    if kind == "amount":
        return "amount", fa_number(rng, rng.choice([6, 7, 8]))
    if kind == "code":
        return "code", fa_number(rng, rng.choice([3, 4, 5]))
    if kind == "digits":
        return "digits", fa_number(rng, rng.choice([2, 3, 4]))
    words = rng.sample(WORDS, rng.choice([2, 2, 3]))
    if rng.random() < 0.3:
        words.append(fa_number(rng, rng.choice([2, 3])))
    return "text", " ".join(words)


def render(text: str, font_path: str, size: int, rng: random.Random) -> bytes:
    font = ImageFont.truetype(font_path, size)
    pad = max(6, size // 3)
    tmp = Image.new("L", (10, 10), 255)
    draw = ImageDraw.Draw(tmp)
    box = draw.textbbox((0, 0), text, font=font)
    w = max(8, box[2] - box[0] + pad * 2)
    h = max(8, box[3] - box[1] + pad * 2)
    img = Image.new("L", (w, h), 255)
    draw = ImageDraw.Draw(img)
    # A little baseline wobble and per-line stroke variation.
    draw.text((pad - box[0], pad - box[1] + rng.randint(-1, 1)), text, font=font, fill=rng.randint(0, 40))
    if rng.random() < 0.4:
        img = img.rotate(rng.uniform(-1.0, 1.0), resample=Image.BILINEAR, fillcolor=255)
    if rng.random() < 0.3:
        import numpy as np

        arr = np.asarray(img, dtype=np.float32) + np.random.normal(0, 4, (img.size[1], img.size[0]))
        img = Image.fromarray(np.clip(arr, 0, 255).astype("uint8"))
    buf = io.BytesIO()
    img.save(buf, format="PNG")
    return buf.getvalue()


def main(argv=None) -> int:
    here = os.path.dirname(os.path.abspath(__file__))
    default_fonts = os.path.join(here, "..", "fonts")
    ap = argparse.ArgumentParser(description="Generate a synthetic Persian line corpus")
    ap.add_argument("--out", default="/tmp/formocr-synth")
    ap.add_argument("--docs", type=int, default=8, help="number of synthetic documents")
    ap.add_argument("--lines-per-doc", type=int, default=24)
    ap.add_argument("--fonts", default=default_fonts)
    ap.add_argument("--text-share", type=float, default=0.6)
    ap.add_argument("--seed", type=int, default=7)
    ap.add_argument("--val-share", type=float, default=0.15)
    ap.add_argument("--test-share", type=float, default=0.15)
    args = ap.parse_args(argv)

    fonts = sorted(
        os.path.join(args.fonts, f) for f in os.listdir(args.fonts) if f.lower().endswith(".ttf")
    ) if os.path.isdir(args.fonts) else []
    if not fonts:
        print(f"no .ttf fonts in {args.fonts}")
        return 2

    # Import late so the script works without the rest of the package installed.
    import sys
    sys.path.insert(0, here)
    import dataset as dsmod

    rng = random.Random(args.seed)
    os.makedirs(args.out, exist_ok=True)
    rows = []
    samples = []
    next_id = 1
    for d in range(args.docs):
        font = fonts[d % len(fonts)]
        size = rng.choice([42, 48, 54, 60, 66])
        group = f"synth-{d:03d}"
        for _ in range(args.lines_per_doc):
            kind = "text" if rng.random() < args.text_share else rng.choice(
                ["date", "amount", "code", "digits"]
            )
            category, text = make_text(rng, kind)
            png = render(text, font, size, rng)
            rel = f"samples/pending/{next_id}.png"
            s = dsmod.Sample(
                id=str(next_id), raw_text=text, canonical="", category=category,
                group=group, file=rel, image=png,
            )
            samples.append(s)
            next_id += 1

    dsmod.assign_splits(samples, args.val_share, args.test_share, args.seed)
    for s in samples:
        rel = f"samples/{s.split}/{s.id}.png"
        os.makedirs(os.path.dirname(os.path.join(args.out, rel)), exist_ok=True)
        with open(os.path.join(args.out, rel), "wb") as f:
            f.write(s.image)
        rows.append({
            "id": s.id, "file": rel, "text": s.raw_text, "category": s.category,
            "group": s.group, "split": s.split,
        })

    by_split = {}
    for s in samples:
        by_split[s.split] = by_split.get(s.split, 0) + 1
    # Per-model counts, the key the app and the dispatcher use to decide which
    # model a dataset should train (`manifest.targets`, added in 1.14.0).
    target_counts: dict[str, int] = {}
    for s in samples:
        key = dsmod.TARGET_OF.get(s.category, "text")
        target_counts[key] = target_counts.get(key, 0) + 1

    manifest = {
        "schema": 1,
        "source": "synthetic",
        "created_at": 0,
        "target": max(target_counts, key=target_counts.get) if target_counts else "text",
        "targets": target_counts,
        "seed": args.seed,
        "groups": args.docs,
        "counts": by_split,
        "note": "دادهٔ ساختگی برای آزمون خط لولهٔ آموزش؛ نه شاهدِ دقت روی دست‌نویس واقعی.",
    }
    with open(os.path.join(args.out, "manifest.json"), "w", encoding="utf-8") as f:
        json.dump(manifest, f, ensure_ascii=False, indent=2)
    with open(os.path.join(args.out, "samples.jsonl"), "w", encoding="utf-8") as f:
        for row in rows:
            f.write(json.dumps(row, ensure_ascii=False) + "\n")
    print(f"wrote {len(rows)} lines in {args.docs} documents to {args.out} "
          f"(split: {by_split})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
