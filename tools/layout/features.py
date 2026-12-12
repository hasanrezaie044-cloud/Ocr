"""Boundary features: the same eight numbers per candidate position, on the
phone and in training.

A table is printed as two families of straight rules.  Everything a boundary
detector can know about a candidate x (or y) is local: how much ink runs along
it, how thick that ink is, how much darker it is than the two strips beside it,
and — the part projections alone cannot see — where it sits on the page.

The learned model in `model.py` is a logistic regression over exactly these
eight numbers.  That is deliberate:

* it is ~30 parameters, so it cannot overfit a small number of real documents
  and it ships in a few hundred bytes;
* it is implemented identically in Kotlin (`BoundaryFeatures.kt`), so the
  numbers measured here are the numbers the phone computes;
* it is a *scorer* on top of the geometric detector, not a replacement: the
  detector keeps working when the model is absent, wrong, or refuses.

Everything is computed from a binary ink mask normalised to a fixed working
width, so a page photographed at any resolution produces the same features.
"""
from __future__ import annotations

import numpy as np

# Working width used for feature extraction.  Matches BoundaryFeatures.kt.
WORK_WIDTH = 800

# Feature vector layout, mirrored on the device.
FEATURES = (
    "coverage",       # share of the page length where this position is ink
    "wide_coverage",  # same, over a 3 px band (thick rules score higher)
    "contrast",       # coverage minus the mean coverage of the strips 3 px away
    "longest_run",    # longest unbroken ink run / length
    "fragmentation",  # short runs = handwriting; one long run = a printed rule
    "local_mean",     # mean coverage of neighbours within 1 % of the page
    "position",       # normalised coordinate (borders correlate with 0 and 1)
    "global_ink",     # page ink density (a dense page has texty false peaks)
)


def ink_mask(gray: np.ndarray, page: np.ndarray | None = None) -> np.ndarray:
    """Binary ink from a greyscale page, robust to shadows and gradients.

    A global Otsu threshold loses exactly what this model exists to see: a faint
    rule under a shadow gradient vanishes while a dark patch of paper turns into
    ink.  The mask is therefore *local* — ink is what is darker than the paper
    immediately around it (`background` = box blur, radius = 1/24 of the short
    side), by more than 8 grey levels.  `LayoutFeatures.kt` uses the same rule
    with the same radius formula, which is why the numbers measured here are the
    numbers the phone computes.
    """
    g = gray.astype(np.float32)
    h, w = g.shape
    r = max(3, min(h, w) // 24)
    bg = _box_blur(g, r)
    return (g < bg - 8.0)


def _box_blur(g: np.ndarray, r: int) -> np.ndarray:
    """Separable box blur via cumulative sums (O(1) per pixel)."""
    h, w = g.shape
    k = 2 * r + 1
    pad = np.pad(g, ((r + 1, r), (r + 1, r)), mode="edge")
    cs = np.cumsum(np.cumsum(pad, axis=0), axis=1)
    out = np.empty((h, w), dtype=np.float32)
    ys = np.arange(h) + r + 1
    xs = np.arange(w) + r + 1
    # integral image corners
    a = cs[np.ix_(ys - r - 1, xs - r - 1)]
    b = cs[np.ix_(ys - r - 1, xs + r)]
    c = cs[np.ix_(ys + r, xs - r - 1)]
    d = cs[np.ix_(ys + r, xs + r)]
    out[:, :] = (d - b - c + a) / (k * k)
    return out


def resize_mask(mask: np.ndarray, work_width: int = WORK_WIDTH) -> np.ndarray:
    """Nearest-neighbour resize of the mask to the working width."""
    h, w = mask.shape
    if w == work_width:
        return mask
    nw = work_width
    nh = max(8, int(round(h * nw / w)))
    ys = (np.arange(nh) * h // nh).clip(0, h - 1)
    xs = (np.arange(nw) * w // nw).clip(0, w - 1)
    return mask[np.ix_(ys, xs)]


def _axis_features(lines: np.ndarray) -> np.ndarray:
    """Features for every position along one axis.

    `lines` is (n_positions, length): one boolean row per candidate position,
    already oriented so that "ink runs along the candidate" means "this row is
    mostly true".
    """
    n, length = lines.shape
    cov = lines.mean(axis=1)
    wide = np.zeros(n, dtype=np.float32)
    for d in (-1, 0, 1):
        wide += np.roll(lines, d, axis=0).mean(axis=1)
    wide /= 3.0

    # runs per candidate row
    longest = np.zeros(n, dtype=np.float32)
    # Fragmentation: one long run is a printed rule, forty short ones are the
    # gaps inside a handwritten word.  (The previous version of this feature
    # divided total run length by ink mass, which is 1.0 by construction and
    # therefore taught the model nothing.)
    fragment = np.zeros(n, dtype=np.float32)
    for i in range(n):
        row = lines[i]
        if not row.any():
            continue
        padded = np.concatenate(([False], row, [False]))
        edges = np.flatnonzero(padded[1:] != padded[:-1])
        starts, ends = edges[0::2], edges[1::2]
        lens = (ends - starts).astype(np.float32)
        longest[i] = lens.max() / length
        # Fewer than three ink pixels is noise, not a stroke shape: the ratio
        # saturates to 1.0 there in exact arithmetic and turns a single stray
        # pixel into "maximally fragmented", which is the noisiest possible
        # reading of the least evidence.  Both implementations return 0.
        ink = int(np.count_nonzero(row))
        if ink >= 3:
            fragment[i] = min(1.0, lens.size * 3.0 / ink)

    radius = max(2, int(round(length * 0.01)))
    local = np.zeros(n, dtype=np.float32)
    for i in range(n):
        lo, hi = max(0, i - radius), min(n, i + radius + 1)
        local[i] = cov[lo:hi].mean()

    pos = np.arange(n, dtype=np.float32) / max(1.0, n - 1.0)
    glob = float(cov.mean())
    return np.stack([cov, wide, cov - local, longest, fragment, local, pos,
                     np.full(n, glob, dtype=np.float32)], axis=1)


def page_features(mask: np.ndarray, work_width: int = WORK_WIDTH):
    """Return (column_features, row_features) for a page's ink mask."""
    m = resize_mask(mask, work_width)
    # Column candidates: a vertical rule is a column that is mostly ink.
    col_lines = m.T                      # (w, h)
    row_lines = m                        # (h, w)
    return _axis_features(col_lines.astype(np.float32)), _axis_features(row_lines.astype(np.float32))
