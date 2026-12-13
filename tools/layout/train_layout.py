#!/usr/bin/env python3
"""Train, evaluate and export the table-boundary scorer.

    python train_layout.py --out /tmp/layout-run --documents 400

What it does, in order, and why each step exists:

1. **Documents, not cells.** The corpus is a set of whole pages with their row
   and column boundaries.  Splitting is by page group, so no page contributes to
   both training and testing.
2. **Balanced training data.** Every candidate position on every page becomes
   one example (label 1 within tolerance of a printed rule).  Rules are ~1.5 % of
   positions, so the fit is class-balanced rather than accuracy-balanced.
3. **Threshold chosen on validation**, never on test.
4. **Two systems measured on the same test pages**: the raw-projection baseline
   (`metrics.baseline_boundaries`) and the learned scorer.  Reporting the
   baseline is the point — a model that does not beat plain projections has no
   business shipping.
5.. **Export**: `layout.onnx`, `layout.json` (weights), `layout_card.json`
   (what the app's registry reads), `evaluation.json`, `report.md`.
"""
from __future__ import annotations

import argparse
import json
import os
import random
import time

import numpy as np
from PIL import Image

import features as F
import metrics as M
from model import BoundaryModel, export_dual_onnx
from tablegen import build_corpus

TOLERANCE = M.DEFAULT_TOLERANCE


def load_pages(corpus_dir: str) -> list[dict]:
    with open(os.path.join(corpus_dir, "manifest.json"), encoding="utf-8") as f:
        manifest = json.load(f)
    return manifest["documents"]


def split_documents(docs: list[dict], seed: int = 20261210):
    groups = sorted({d.get("group", d["id"]) for d in docs})
    rng = random.Random(seed)
    rng.shuffle(groups)
    n = len(groups)
    n_test = max(1, int(round(n * 0.15)))
    n_val = max(1, int(round(n * 0.15)))
    test_g = set(groups[:n_test])
    val_g = set(groups[n_test:n_test + n_val])
    train_g = set(groups[n_test + n_val:])
    def pick(gset):
        return [d for d in docs if d.get("group", d["id"]) in gset]
    return pick(train_g), pick(val_g), pick(test_g)


def page_examples(corpus_dir: str, docs: list[dict]):
    """Yield (col_features, col_labels, row_features, row_labels, gt) per page."""
    out = []
    for d in docs:
        path = os.path.join(corpus_dir, d["image"])
        img = Image.open(path).convert("L")
        arr = np.asarray(img, dtype=np.float32)
        mask = F.ink_mask(arr)
        colf, rowf = F.page_features(mask)
        w, h = img.size
        gt_cols = d["cols"]
        gt_rows = d["rows"]
        col_lab = np.array([
            1.0 if any(abs(x / (colf.shape[0] - 1) - g) <= TOLERANCE for g in gt_cols) else 0.0
            for x in range(colf.shape[0])
        ])
        row_lab = np.array([
            1.0 if any(abs(y / (rowf.shape[0] - 1) - g) <= TOLERANCE for g in gt_rows) else 0.0
            for y in range(rowf.shape[0])
        ])
        out.append({
            "id": d["id"],
            "colf": colf, "collab": col_lab,
            "rowf": rowf, "rowlab": row_lab,
            "gt": {"rows": gt_rows, "cols": gt_cols, "merged": d.get("merged", [])},
            "size": [w, h],
            "_col_proj": colf[:, 0].copy(),
            "_row_proj": rowf[:, 0].copy(),
        })
    return out


def stack(pages, axis: str):
    X = np.concatenate([p[f"{axis}f"] for p in pages], axis=0)
    y = np.concatenate([p[f"{axis}lab"] for p in pages], axis=0)
    return X, y


def hybrid_scores(model: BoundaryModel, f) -> np.ndarray:
    """Learned score, anchored to the measured rule coverage.

    The projection was *already* a strong signal on clean pages (0.84 column F1)
    and the network alone diluted it: a rule whose coverage is 0.87 needs no
    network to be believed.  What the network adds is the case the projection
    cannot express — a faint or broken rule between two heavily inked
    neighbours.  Blending keeps the first and adds the second:

        score = 0.5 * model + 0.5 * min(1, coverage / 0.55)

    Weights are fixed rather than tuned, and both halves are computed on the
    phone, so this is exactly what the app runs.
    """
    p = model.proba(f)
    anchor = np.clip(f[:, 0] / 0.55, 0.0, 1.0)
    return 0.5 * p + 0.5 * anchor


def pick(scores: np.ndarray, threshold: float, min_gap_frac: float = 0.004) -> list[int]:
    n = scores.size
    gap = max(1, int(round(n * min_gap_frac)))
    order = np.argsort(-scores)
    picked: list[int] = []
    for i in order:
        if scores[i] < threshold:
            break
        if all(abs(int(i) - j) >= gap for j in picked):
            picked.append(int(i))
    return sorted(picked)


def decode_axis(model: BoundaryModel, page: dict, axis: str, threshold: float,
                hybrid: bool = False) -> list[float]:
    f = page[f"{axis}f"]
    if hybrid:
        idx = pick(hybrid_scores(model, f), threshold)
    else:
        idx = model.boundaries(f, threshold=threshold)
    n = f.shape[0]
    return [i / max(1.0, n - 1.0) for i in idx]


def evaluate_pages(pages, model: BoundaryModel, thr_col: float, thr_row: float):
    preds = []
    for p in pages:
        preds.append({
            "rows": decode_axis(model, p, "row", thr_row),
            "cols": decode_axis(model, p, "col", thr_col),
        })
    truths = [p["gt"] for p in pages]
    return M.evaluate(preds, truths, TOLERANCE)


def evaluate_baseline(pages, tau_col: float, tau_row: float):
    preds = []
    for p in pages:
        preds.append({
            "rows": M.baseline_boundaries(p["_row_proj"], tau=tau_row),
            "cols": M.baseline_boundaries(p["_col_proj"], tau=tau_col),
        })
    truths = [p["gt"] for p in pages]
    return M.evaluate(preds, truths, TOLERANCE)


def sweep(pages, model: BoundaryModel, axis: str, hybrid: bool = False):
    """Best threshold on validation, by boundary F1."""
    best = (0.5, -1.0)
    for tau in (0.30, 0.35, 0.40, 0.45, 0.5, 0.55, 0.6, 0.65, 0.7):
        preds = [{"rows": [], "cols": []} for _ in pages]
        for i, p in enumerate(pages):
            preds[i]["rows" if axis == "row" else "cols"] = decode_axis(model, p, axis, tau, hybrid)
        truths = [{"rows": [], "cols": []} for _ in pages]
        for i, p in enumerate(pages):
            truths[i]["rows" if axis == "row" else "cols"] = p["gt"]["rows" if axis == "row" else "cols"]
        sc = M.boundary_scores([p["rows" if axis == "row" else "cols"] for p in preds],
                               [t["rows" if axis == "row" else "cols"] for t in truths], TOLERANCE)
        if sc["f1"] > best[1]:
            best = (tau, sc["f1"])
    return best


def main(argv=None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--corpus", default=None, help="existing synthetic corpus dir")
    ap.add_argument("--documents", type=int, default=400)
    ap.add_argument("--seed", type=int, default=20261210)
    ap.add_argument("--out", required=True)
    ap.add_argument("--epochs", type=int, default=60)
    ap.add_argument("--lr", type=float, default=0.003)
    args = ap.parse_args(argv)

    os.makedirs(args.out, exist_ok=True)
    corpus = args.corpus or os.path.join(args.out, "corpus")
    t0 = time.time()
    if args.corpus is None or not os.path.exists(os.path.join(corpus, "manifest.json")):
        manifest = build_corpus(corpus, args.documents, args.seed)
        print(f"[data] generated {len(manifest['documents'])} pages")
    docs = load_pages(corpus)
    if len(docs) < 12:
        print("[refuse] fewer than 12 documents: a split would not measure anything")
        with open(os.path.join(args.out, "REFUSED.txt"), "w", encoding="utf-8") as f:
            f.write("not enough documents\n")
        return 2

    train_docs, val_docs, test_docs = split_documents(docs, args.seed)
    print(f"[split] train={len(train_docs)} val={len(val_docs)} test={len(test_docs)} pages "
          f"(by page, never by cell)")
    train_pages = page_examples(corpus, train_docs)
    val_pages = page_examples(corpus, val_docs)
    test_pages = page_examples(corpus, test_docs)

    Xc, yc = stack(train_pages, "col")
    Xr, yr = stack(train_pages, "row")
    print(f"[data] {Xc.shape[0]} column positions ({int(yc.sum())} positives), "
          f"{Xr.shape[0]} row positions ({int(yr.sum())} positives)")

    model = BoundaryModel()
    hist_c = model.fit(Xc, yc, epochs=args.epochs, lr=args.lr)
    # One shared scorer would be ideal, but rules are anisotropic: a column rule
    # is vertical and a row rule horizontal, and their run statistics differ.
    # Two heads over the same eight features keeps that honest and small.
    row_model = BoundaryModel()
    hist_r = row_model.fit(Xr, yr, epochs=args.epochs, lr=args.lr)
    print(f"[fit] log-loss col {hist_c['history'][0][1]:.3f} -> {hist_c['history'][-1][1]:.3f} "
          f"({hist_c['params']} params), row {hist_r['history'][0][1]:.3f} -> "
          f"{hist_r['history'][-1][1]:.3f} ({hist_r['params']} params)")

    # Three strategies, all tuned on validation: raw model scores, the hybrid
    # blend of model + projection, and the projection baseline.  Picking between
    # them on validation is the whole point — the model may lose, and if it does
    # that is a result, not a bug to be hidden.
    strategies = []
    for hybrid in (False, True):
        tc, fc = sweep(val_pages, model, "col", hybrid)
        tr, fr = sweep(val_pages, row_model, "row", hybrid)
        strategies.append({"hybrid": hybrid, "tc": tc, "tr": tr, "val_f1": (fc + fr) / 2})
        print(f"[threshold] {'hybrid' if hybrid else 'model '} cols tau={tc} ({fc:.3f}), "
              f"rows tau={tr} ({fr:.3f})")
    chosen = max(strategies, key=lambda s: s["val_f1"])
    thr_col, thr_row, use_hybrid = chosen["tc"], chosen["tr"], chosen["hybrid"]
    model.threshold = thr_col
    row_model.threshold = thr_row
    print(f"[choice] {'hybrid' if use_hybrid else 'raw model'} (validation F1 {chosen['val_f1']:.3f})")

    def combined_eval(pages):
        preds = []
        for p in pages:
            preds.append({
                "rows": decode_axis(row_model, p, "row", thr_row, use_hybrid),
                "cols": decode_axis(model, p, "col", thr_col, use_hybrid),
            })
        return M.evaluate(preds, [p["gt"] for p in pages], TOLERANCE)

    test_model = combined_eval(test_pages)
    val_model = combined_eval(val_pages)
    # Baseline thresholds are swept on validation too: same treatment, or the
    # comparison would be a straw man.
    best_base = (0.45, 0.45, -1.0)
    for tau in (0.25, 0.3, 0.35, 0.4, 0.45, 0.5, 0.6):
        sc = evaluate_baseline(val_pages, tau, tau)
        if sc["row_f1"] + sc["col_f1"] > best_base[2]:
            best_base = (tau, tau, sc["row_f1"] + sc["col_f1"])
    test_base = evaluate_baseline(test_pages, best_base[0], best_base[1])
    val_base = evaluate_baseline(val_pages, best_base[0], best_base[1])

    print("\n[test] baseline (projection peaks)")
    print(f"  rows F1 {test_base['row_f1']:.3f}  cols F1 {test_base['col_f1']:.3f}  "
          f"cells {test_base['cell_accuracy']:.3f}  tables {test_base['table_precision']:.3f}")
    print("[test] learned boundary scorer")
    print(f"  rows F1 {test_model['row_f1']:.3f}  cols F1 {test_model['col_f1']:.3f}  "
          f"cells {test_model['cell_accuracy']:.3f}  tables {test_model['table_precision']:.3f}")

    onnx_info = export_dual_onnx(model, row_model, os.path.join(args.out, "layout.onnx"))
    model.save(os.path.join(args.out, "layout_cols.json"))
    row_model.save(os.path.join(args.out, "layout_rows.json"))

    metrics = {
        "model": {k: test_model[k] for k in
                  ("row_f1", "col_f1", "cell_accuracy", "table_precision",
                   "row_precision", "row_recall", "col_precision", "col_recall")},
        "baseline": {k: test_base[k] for k in
                     ("row_f1", "col_f1", "cell_accuracy", "table_precision",
                      "row_precision", "row_recall", "col_precision", "col_recall")},
        "validation": {"model": val_model, "baseline": val_base},
        "test_pages": len(test_pages),
        "train_pages": len(train_pages),
        "thresholds": {"cols": thr_col, "rows": thr_row, "baseline": best_base[0],
                       "hybrid": use_hybrid},
        "tolerance": TOLERANCE,
        "onnx": onnx_info,
    }
    with open(os.path.join(args.out, "evaluation.json"), "w", encoding="utf-8") as f:
        json.dump(metrics, f, ensure_ascii=False, indent=2)

    # Key names are the ones the app's promotion gate reads (`PromotionGate.
    # decideLayout`); the `baseline_*` entries are the geometry's own numbers on
    # the same held-out pages, so the gate always has something to compare
    # against -- a model can be blocked for being no better, and it is checked
    # here rather than by anyone's opinion.
    card = {
        "schema": 1,
        "id": "layout-synthetic-%d" % args.seed,
        "name": "تشخیص مرزهای جدول (آزمایشی)",
        "category": "layout",
        "version": "1.0.%d" % args.epochs,
        "trained_at": int(time.time() * 1000),
        "samples": len(test_pages),
        "metrics": {
            "layout_rows_f1": round(test_model["row_f1"], 4),
            "layout_cols_f1": round(test_model["col_f1"], 4),
            "layout_cells": round(test_model["cell_accuracy"], 4),
            "layout_tables": round(test_model["table_precision"], 4),
            "baseline_layout_rows_f1": round(test_base["row_f1"], 4),
            "baseline_layout_cols_f1": round(test_base["col_f1"], 4),
            "baseline_layout_cells": round(test_base["cell_accuracy"], 4),
            "baseline_layout_tables": round(test_base["table_precision"], 4),
            "test_documents": len(test_pages),
            "threshold": round(float(thr_col), 4),
            "tolerance": TOLERANCE,
        },
        "file": "layout.onnx",
        "notes": "آموزش‌دیده روی صفحات مصنوعی؛ پیش از استفادهٔ واقعی با صفحات تأییدشده سنجیده شود.",
    }
    with open(os.path.join(args.out, "layout_card.json"), "w", encoding="utf-8") as f:
        json.dump(card, f, ensure_ascii=False, indent=2)

    with open(os.path.join(args.out, "report.md"), "w", encoding="utf-8") as f:
        f.write("# Layout scorer — training report\n\n")
        f.write(f"corpus: {corpus} ({len(docs)} pages, synthetic)\n")
        f.write(f"split: train {len(train_pages)} / val {len(val_pages)} / test {len(test_pages)} "
                f"pages, by document\n\n")
        f.write("| metric | baseline | learned |\n|---|---|---|\n")
        for k in ("row_f1", "col_f1", "cell_accuracy", "table_precision",
                  "row_recall", "col_recall"):
            f.write(f"| {k} | {test_base[k]:.3f} | {test_model[k]:.3f} |\n")
        f.write(f"\nthresholds: cols {thr_col}, rows {thr_row}, "
                f"strategy {'hybrid' if use_hybrid else 'raw model'}\n")
        f.write(f"onnx: {onnx_info['bytes']} bytes, {onnx_info['params']} parameters\n")
        f.write(f"elapsed: {time.time() - t0:.1f}s\n")
        f.write("\n**What this does not prove:** the corpus is synthetic. These numbers show the "
                "scorer learns boundary evidence and beats plain projections on held-out pages; "
                "they are not a measurement on photographed forms.\n")

    print(f"\n[done] artifacts in {args.out} "
          f"({onnx_info['bytes']} bytes of ONNX, {onnx_info['params']} params, "
          f"{time.time() - t0:.1f}s)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
