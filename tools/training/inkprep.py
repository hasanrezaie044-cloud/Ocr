"""
Ink preparation for a single cell crop.

The sheet is a pre-printed grid whose numbers are written by hand *on* the
printed rulings.  Anything that survives this step is hand ink; anything the
clerk did not write is either a ruling (removed) or a small printed mark (kept,
because in this form the small printed mark in the units position *is* part of
the intended value: ۱۴۰ = ۱ + ۴ + one printed mark, and ۱۰ = ۱ + a mark with a
hand-written dot above it).

Outputs a binary ink mask plus per-blob geometry.
"""
import numpy as np
import cv2


def flatten(img, k=None):
    a = img.astype(np.float32)
    if k is None:
        k = max(3.0, img.shape[1] / 14.0)
    bg = cv2.GaussianBlur(a, (0, 0), k)
    return np.clip(bg - a, 0, 255)


def remove_rules(ink, max_run_frac=0.55, thick_frac=0.24):
    """Erase long straight runs (printed rules) from a binary ink mask."""
    m = (ink > 0).astype(np.uint8)
    if m.size == 0:
        return m
    h, w = m.shape
    out = m.copy()
    for axis in (0, 1):
        n = w if axis == 1 else h
        limit = int(max_run_frac * n)
        rr = out.copy() if axis == 0 else out.T.copy()
        hh, ww = rr.shape
        for y in range(hh):
            row = rr[y]
            x = 0
            while x < ww:
                if row[x]:
                    j = x
                    while j < ww and row[j]:
                        j += 1
                    if j - x > limit:
                        row[x:j] = 0
                    x = j
                else:
                    x += 1
        out = rr if axis == 0 else rr.T
    return out


def ink_mask(img, thr=0.22):
    f = flatten(img)
    if f.max() <= 1:
        return np.zeros(img.shape, np.uint8), f
    m = (f > max(6.0, thr * f.max())).astype(np.uint8)
    m = remove_rules(m)
    # drop specks smaller than 3 px
    n, lab, stats, _ = cv2.connectedComponentsWithStats(m, 8)
    keep = np.zeros_like(m)
    for k in range(1, n):
        if stats[k, cv2.CC_STAT_AREA] >= 3:
            keep[lab == k] = 1
    return keep, f


def blobs(mask, min_area=3):
    n, lab, stats, cent = cv2.connectedComponentsWithStats(mask, 8)
    out = []
    for k in range(1, n):
        x, y, w, h, a = stats[k]
        if a < min_area:
            continue
        out.append(dict(x=int(x), y=int(y), w=int(w), h=int(h), area=int(a),
                        cx=float(cent[k][0]), cy=float(cent[k][1])))
    out.sort(key=lambda b: b['x'])
    return out


def summarize(img):
    """Geometry the recogniser needs to place the digits."""
    m, f = ink_mask(img)
    h, w = m.shape
    bs = blobs(m)
    big = [b for b in bs if b['area'] >= 6 and b['w'] >= 2 and b['h'] >= 3]
    dots = [b for b in bs if b['w'] <= max(2, 0.035 * w) and b['h'] <= max(2, 0.09 * h)
            and b['area'] <= max(6, 0.0015 * w * h)]
    bigx = [b for b in big if b not in dots]
    gap = None
    if bigx:
        right = max(b['x'] + b['w'] for b in bigx)
    else:
        right = None
    dotset = {(b['x'], b['y']) for b in dots}
    return dict(mask=m, flat=f, blobs=bs, dots=dots, glyphs=bigx,
                rightmost_glyph_x=right, dot_positions=sorted(dotset),
                size=(w, h))


if __name__ == '__main__':
    import os, sys
    sys.path.insert(0, '/tmp/work')
    import gt
    base = '/tmp/work/cells2'
    stats = []
    for tag, rows in [('D', gt.D_ROWS), ('A', gt.A_ROWS), ('C', gt.C_ROWS)]:
        for col in ['km', 'hours', 'serial', 'toll', 'food', 'hotel']:
            for r in range(1, len(rows) + 1):
                p = os.path.join(base, tag, 'r%02d_%s.png' % (r, col))
                if not os.path.exists(p):
                    continue
                img = cv2.imread(p, cv2.IMREAD_GRAYSCALE)
                if img is None:
                    continue
                s = summarize(img)
                w = img.shape[1]
                g = s['glyphs']
                d = s['dots']
                val = rows[r - 1].get(col)
                stats.append(dict(tag=tag, col=col, row=r, val=val, w=w,
                                  nglyph=len(g), ndot=len(d),
                                  rightmost=(max([b['x'] + b['w'] for b in g], default=0)),
                                  dotx=[b['cx'] for b in d]))
    import collections
    # how often is there a mark right of the last real glyph?
    cnt = collections.Counter()
    for s in stats:
        if s['val'] is None:
            continue
        cnt[(s['col'], s['ndot'])] += 1
    for k in sorted(cnt):
        print(k, cnt[k])
