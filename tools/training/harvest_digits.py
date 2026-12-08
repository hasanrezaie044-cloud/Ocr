"""
Harvest real handwritten Persian digit glyphs from the reference scans.

Two facts make this reliable:
  1. every numeric cell is known exactly (ground_truth.json), and
  2. Persian digits are written left-to-right numerically, so image glyph
     order == value digit order.

The printed template draws a small dot near the right edge of each numeric
cell (a form artefact, present in every row).  We learn that artefact per
column by taking the pixel-wise median *aligned to the right edge* of all rows
of that column, then subtract it, so the dot never becomes a label.

Output: realdigits/<digit>_<form>_<row>_<col>_<n>.png  (32x32, ink=white)
"""
import os, sys, json
from collections import defaultdict
import numpy as np
import cv2
sys.path.insert(0, '/tmp/work')
import ground_truth as gt

CELLS = '/tmp/work/cells2'
OUT = '/tmp/work/realdigits'
os.makedirs(OUT, exist_ok=True)

NUM_COLS = ['serial', 'km', 'hours', 'toll', 'food', 'hotel', 'rownum']
FORM_ROWS = {'A': gt.A_ROWS, 'C': gt.C_ROWS, 'D': gt.D_ROWS}


def flatten(img):
    a = img.astype(np.float32)
    w = img.shape[1]
    bg = cv2.GaussianBlur(a, (0, 0), max(4.0, w / 10.0))
    return np.clip(bg - a, 0, 255)


def column_artifact(files):
    """Pixel-wise median over all rows of one column: the pre-printed artwork."""
    imgs = []
    for f in files:
        a = cv2.imread(f, cv2.IMREAD_GRAYSCALE)
        if a is not None:
            imgs.append(flatten(a))
    if len(imgs) < 5:
        return None, None
    H = imgs[0].shape[0]; W = imgs[0].shape[1]
    A = np.stack([cv2.resize(i, (W, H), interpolation=cv2.INTER_AREA) for i in imgs])
    med = np.median(A, axis=0)
    return cv2.GaussianBlur(med.astype(np.float32), (0, 0), 1.6), W


def subtract_artifact(d, art, W):
    if art is None:
        return d
    a = cv2.resize(art, (d.shape[1], d.shape[0]), interpolation=cv2.INTER_AREA)
    return np.clip(d - a * 1.35, 0, 255)


def segment(d, n):
    """Split a cell into n glyphs using the ink profile."""
    h, w = d.shape
    x0, x1 = int(w * 0.05), int(w * 0.97)
    prof = d[:, x0:x1].sum(axis=0).astype(np.float32)
    if prof.max() <= 1:
        return None
    prof = prof / prof.max()
    ink = prof > 0.14
    if not ink.any():
        return None
    cols = np.where(ink)[0]
    a, b = cols[0], cols[-1]
    if n <= 1:
        return [(x0 + a, x0 + b + 1)]
    if b - a < n * 2.0:
        return None
    # candidate separators: local minima inside the ink run
    cand = []
    lo = a + max(1, int(0.35 * (b - a) / n))
    hi = b - max(1, int(0.35 * (b - a) / n))
    for s in range(max(lo, a + 1), min(hi, b)):
        cand.append((prof[s], s))
    cand.sort()
    min_sep = max(2, int(0.30 * (b - a) / n))
    picks = []
    for v, s in cand:
        if all(abs(s - p) >= min_sep for p in picks):
            picks.append(s)
        if len(picks) == n - 1:
            break
    if len(picks) < n - 1:
        return None
    picks.sort()
    edges = [a] + picks + [b]
    return [(x0 + edges[i], x0 + edges[i + 1] + 1) for i in range(len(edges) - 1)]


def digit_string(v):
    if v is None:
        return None
    s = str(v).strip()
    if not s or not s.isdigit():
        return None
    return s


def main():
    wrote = 0
    skipped = 0
    per_class = defaultdict(int)
    for tag, rows in FORM_ROWS.items():
        d = os.path.join(CELLS, tag)
        if not os.path.isdir(d):
            continue
        files = os.listdir(d)
        bykey = {}
        for f in files:
            if not f.endswith('.png'):
                continue
            try:
                bykey[(int(f[1:3]), f[4:-4])] = os.path.join(d, f)
            except ValueError:
                continue
        for col in NUM_COLS:
            colfiles = [p for (_, c), p in bykey.items() if c == col]
            art = column_artifact(colfiles) if len(colfiles) >= 8 else (None, None)
            artimg, AW = art if art else (None, None)
            for ri, gtrow in enumerate(rows):
                rownum = ri + 1
                p = bykey.get((rownum, col))
                if not p:
                    continue
                s = digit_string(gtrow.get(col))
                if not s:
                    continue
                img = cv2.imread(p, cv2.IMREAD_GRAYSCALE)
                if img is None:
                    continue
                dp = flatten(img)
                dp = subtract_artifact(dp, artimg, AW)
                segs = segment(dp, len(s))
                if not segs or len(segs) != len(s):
                    skipped += 1
                    continue
                for dig, (a, b) in zip(s, segs):
                    if b - a < 2:
                        continue
                    # cut from the raw (flattened) image, not the cleaned one,
                    # so the network sees real ink including any residual dot
                    sub = dp[:, a:b]
                    hh, ww = sub.shape
                    if hh < 4 or ww < 2:
                        continue
                    sub = cv2.resize(sub, (32, 32), interpolation=cv2.INTER_AREA)
                    mx = float(sub.max())
                    if mx < 6:
                        continue
                    sub = np.clip(sub / mx * 255, 0, 255).astype(np.uint8)
                    fn = os.path.join(OUT, '%d_%s_r%02d_%s_%d.png' % (int(dig), tag, rownum, col, wrote))
                    cv2.imwrite(fn, sub)
                    wrote += 1
                    per_class[int(dig)] += 1
    print('harvested %d glyphs, %d cells skipped' % (wrote, skipped))
    print('per class', dict(sorted(per_class.items())))


if __name__ == '__main__':
    main()
