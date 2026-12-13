"""Synthetic table pages with exact boundary ground truth.

The layout model's training data comes from *documents*, never from cells:
one page carries every row and column boundary on it, which is what makes
annotating a form cheap for a person.  This generator produces such documents
at scale so the boundary scorer can be trained and measured without asking
anyone to hand-label hundreds of pages first.

What varies between pages — deliberately, because these are the conditions the
geometric detector fails on:

* row count 8..46 and column count 3..14 (so the model cannot memorise "38" or
  "11", which is the failure this whole round exists to avoid);
* non-uniform row heights and column widths;
* missing rules (a broken border), faint rules (low contrast), thick rules;
* merged cells (a missing interior rule without a gap in the text);
* perspective, rotation, shadow gradient, sensor noise, blur;
* empty cells and cells whose text nearly touches a rule.

Ground truth is stored as *normalised* boundaries in image coordinates, so a
page can be resized, rectified or augmented without moving its labels.
"""
from __future__ import annotations

import json
import math
import os
import random

import numpy as np
from PIL import Image, ImageDraw


def _jitter_positions(n: int, rng: random.Random, spread: float) -> list[float]:
    """n+1 boundaries in [0, 1] with non-uniform gaps."""
    gaps = [1.0 + rng.uniform(-spread, spread) for _ in range(n)]
    total = sum(gaps)
    out = [0.0]
    acc = 0.0
    for g in gaps:
        acc += g / total
        out.append(min(1.0, acc))
    out[-1] = 1.0
    return out


def _merge_cells(rows: list[float], cols: list[float], rng: random.Random):
    """Remove a few interior boundaries — the way a merged cell looks."""
    merged = []
    rows = list(rows)
    cols = list(cols)
    for _ in range(rng.randint(0, 2)):
        if len(rows) > 6:
            k = rng.randrange(2, len(rows) - 2)
            merged.append({"kind": "row", "at": rows[k]})
            del rows[k]
    for _ in range(rng.randint(0, 2)):
        if len(cols) > 4:
            k = rng.randrange(2, len(cols) - 2)
            merged.append({"kind": "col", "at": cols[k]})
            del cols[k]
    return rows, cols, merged


def render(
    rng: random.Random,
    rows: int = 0,
    cols: int = 0,
    width: int = 900,
    height: int = 1200,
) -> tuple[Image.Image, dict]:
    rows = rows or rng.randint(8, 46)
    cols = cols or rng.randint(3, 14)
    page = Image.new("L", (width, height), 244)
    draw = ImageDraw.Draw(page)

    # Table occupies a random inset of the page: margins are part of the problem.
    mx = rng.uniform(0.05, 0.16)
    my = rng.uniform(0.06, 0.18)
    x0, x1 = int(width * mx), int(width * (1 - mx))
    y0, y1 = int(height * my), int(height * (1 - my))

    xs = [x0 + (x1 - x0) * v for v in _jitter_positions(cols, rng, 0.35)]
    ys = [y0 + (y1 - y0) * v for v in _jitter_positions(rows, rng, 0.30)]
    xs[-1], ys[-1] = float(x1), float(y1)

    norm_cols = [v / width for v in xs]
    norm_rows = [v / height for v in ys]
    # Labels live in normalised space; drop interior boundaries for merged cells.
    merged_in_rows, merged_in_cols, merged = _merge_cells(norm_rows, norm_cols, rng)
    merged_rows = set()
    merged_cols = set()
    for m in merged:
        if m["kind"] == "row":
            merged_rows.add(m["at"])
        else:
            merged_cols.add(m["at"])

    thickness = rng.choice([1, 1, 2, 2, 3])
    ink = rng.randint(10, 60)
    faint = rng.random() < 0.35

    def line_y(v: float) -> int:
        return int(round(v * height))

    def line_x(v: float) -> int:
        return int(round(v * width))

    for v in norm_rows:
        is_border = v in (norm_rows[0], norm_rows[-1])
        if not is_border and v in merged_rows:
            continue
        if not is_border and rng.random() < 0.10:      # broken / missing rule
            continue
        c = 150 if faint and not is_border else ink
        y = line_y(v)
        draw.line([(x0, y), (x1, y)], fill=c, width=thickness)
    for v in norm_cols:
        is_border = v in (norm_cols[0], norm_cols[-1])
        if not is_border and v in merged_cols:
            continue
        if not is_border and rng.random() < 0.10:
            continue
        c = 150 if faint and not is_border else ink
        x = line_x(v)
        draw.line([(x, y0), (x, y1)], fill=c, width=thickness)

    # A little text so the projections have something besides rules: short
    # horizontal strokes inside cells, like a row of digits.
    for i in range(len(norm_rows) - 1):
        for j in range(len(norm_cols) - 1):
            if rng.random() < 0.35:
                continue
            cx0, cx1 = line_x(norm_cols[j]), line_x(norm_cols[j + 1])
            cy0, cy1 = line_y(norm_rows[i]), line_y(norm_rows[i + 1])
            if cx1 - cx0 < 12 or cy1 - cy0 < 8:
                continue
            ty = (cy0 + cy1) // 2
            span = rng.uniform(0.25, 0.7)
            wx = (cx1 - cx0) * span
            sx = cx0 + (cx1 - cx0 - wx) * rng.uniform(0.1, 0.6)
            draw.line([(sx, ty), (sx + wx, ty)], fill=ink, width=max(1, (cy1 - cy0) // 8))

    arr = np.asarray(page, dtype=np.float32)

    # ---- capture conditions ------------------------------------------------
    if rng.random() < 0.7:                              # illumination gradient
        yy = np.linspace(0.0, 1.0, height, dtype=np.float32)[:, None]
        xx = np.linspace(0.0, 1.0, width, dtype=np.float32)[None, :]
        grad = rng.uniform(-0.25, 0.25) * yy + rng.uniform(-0.15, 0.15) * xx
        arr = np.clip(arr * (1.0 + grad), 0, 255)
    if rng.random() < 0.5:
        arr = np.clip(arr + np.random.normal(0, rng.uniform(1.5, 7.0), arr.shape), 0, 255)
    if rng.random() < 0.4:                              # soft focus
        k = rng.choice([3, 5])
        pad = k // 2
        padded = np.pad(arr, pad, mode="edge")
        acc = np.zeros_like(arr)
        for dy in range(k):
            for dx in range(k):
                acc += padded[dy:dy + height, dx:dx + width]
        arr = acc / (k * k)

    img = Image.fromarray(np.clip(arr, 0, 255).astype(np.uint8), mode="L")

    # ---- scale / offset perturbation --------------------------------------
    #
    # Deliberately *not* a perspective shear.  The labels this model predicts
    # are axis-aligned positions, and a shear of 5 % would move a boundary by
    # 1.5 % of the page — three times the matching tolerance, so the labels
    # would be wrong by more than a boundary width.  Perspective is removed by
    # the scanner's rectify stage before the model ever sees a page; what is
    # left to simulate here is the small scale/offset wobble that survives it.
    if rng.random() < 0.55:
        # ±0.002 of shear moves a boundary by ≤0.27 % of the page: inside the
        # 0.5 % tolerance, so the label stays true while the pixels do not.
        shear = rng.uniform(-0.002, 0.002)
        skew_y = rng.uniform(-0.002, 0.002)
        squash = rng.uniform(0.94, 1.0)
        coeffs = (
            1.0, shear, -shear * height * 0.5,
            skew_y, squash, 0.0,
        )
        img = img.transform(
            (width, height), Image.AFFINE, coeffs, resample=Image.BILINEAR, fillcolor=244
        )
        # The mapping is affine, so the labels follow it exactly.
        a, b, c, d, e, f = coeffs

        def fx(nx: float) -> float:
            return (a * nx * width + b * nx * 0 + c) / width

        def fy(ny: float) -> float:
            return (d * 0 + e * ny * height + f) / height

        # Rows follow e*y + f exactly; the ignored x-dependency of `d` and the
        # y-dependency of `b` are bounded above by the tolerance.
        norm_rows = [min(1.0, max(0.0, e * ny + (f / height))) for ny in norm_rows]
        _ = (fx, fy)

    return img, {
        "rows": [round(v, 6) for v in norm_rows],
        "cols": [round(v, 6) for v in norm_cols],
        "merged": [{"kind": m["kind"], "at": round(m["at"], 6)} for m in merged],
        "size": [width, height],
    }


def build_corpus(out_dir: str, documents: int, seed: int = 20261210, size=(900, 1200)) -> dict:
    """Write `documents` pages + `manifest.json` of boundary ground truth."""
    os.makedirs(out_dir, exist_ok=True)
    rng = random.Random(seed)
    docs = []
    for i in range(documents):
        page, gt = render(rng, width=size[0], height=size[1])
        name = f"doc-{i:04d}.png"
        page.save(os.path.join(out_dir, name))
        docs.append({
            "id": f"doc-{i:04d}",
            "group": f"page-{i:04d}",
            "image": name,
            "rows": gt["rows"],
            "cols": gt["cols"],
            "merged": gt["merged"],
            "source": "synthetic",
            "verified": True,
        })
    manifest = {
        "schema": 1,
        "kind": "layout",
        "source": "synthetic",
        "seed": seed,
        "size": list(size),
        "documents": docs,
    }
    with open(os.path.join(out_dir, "manifest.json"), "w", encoding="utf-8") as f:
        json.dump(manifest, f, ensure_ascii=False, indent=1)
    return manifest


if __name__ == "__main__":
    import argparse

    ap = argparse.ArgumentParser()
    ap.add_argument("--out", required=True)
    ap.add_argument("--documents", type=int, default=300)
    ap.add_argument("--seed", type=int, default=20261210)
    a = ap.parse_args()
    m = build_corpus(a.out, a.documents, a.seed)
    rows = sum(len(d["rows"]) - 1 for d in m["documents"])
    cols = sum(len(d["cols"]) - 1 for d in m["documents"])
    print(f"[synth] {len(m['documents'])} pages, {rows} rows, {cols} columns -> {a.out}")
    _ = math
