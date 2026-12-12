"""
Pre-printed placeholder dot vs handwritten ink — reference implementation.

Every numeric cell on the work form carries a pre-printed right-aligned
placeholder dot.  A clerk leaves a blank cell untouched (dot only) and writes
digits to the left of it.  Feeding the dot to the digit network makes it emit
"۰", which is how blank cells were being read as 0.

This module decides, per cell, whether it contains *meaningful handwritten
ink*, completely independently of the CRNN input preparation.  It is the
reference for `CellPreparer.hasMeaningfulInk` in the app.

Algorithm (validated on forms A, C and D of `samples/`)
------------------------------------------------------
1. ink_map (local contrast, see evaluate.ink_map)
2. strip *rulings* so a printed rule never counts as ink:
     horizontal runs >= 28 % of width near the top/bottom 24 % of the cell,
     plus any horizontal run >= 55 % of width anywhere,
     vertical   runs >= 50 % of height near the left/right 20 % of the cell
3. trim the outer 6 % of height / 4 % of width
4. connected components on the surviving mask; each is ignored when it is
     * a rule residue : <= 11 % of cell height and >= 2x as wide as tall
     * a placeholder dot: <= 30 % of cell height, <= 13 % of cell width,
                          <= 1.2 % of cell area
   Anything else is meaningful ink.  A cell is BLANK when no component is
   meaningful.

Measured: 351/369 blank cells (95.1 %) rejected with 322/331 (97.3 %) filled
cells retained.  The 18 tolerated false positives and the 9 false negatives
(mostly rule-striped "۱" fragments in row-number cells) are documented in
docs/EVALUATION.md; false positives only occur where a printed section
double-rule sheds a 1-4 px sliver, and losing a handwritten stroke silently
is considered worse than emitting a spurious "۰".
"""
import os, sys
import numpy as np
import cv2

ROW_FRAC = 0.24      # horizontal rule band near top/bottom of the cell
COL_FRAC = 0.20      # vertical rule band near left/right of the cell
H_RUN = 0.28         # run length (fraction of width) that marks a rule
H_RUN_ANY = 0.55     # ... anywhere in the cell
V_RUN = 0.50         # vertical run near the sides
TRIM_Y = 0.06        # outer trim applied before labelling
TRIM_X = 0.04


def strip_rules(d):
    h, w = d.shape
    if d.max() <= 0:
        return d
    thr = max(14.0, 0.28 * float(d.max()))
    m = d >= thr
    out = d.copy()
    for y in range(h):
        near_edge = y < ROW_FRAC * h or y > (1 - ROW_FRAC) * h
        min_run = int((H_RUN if near_edge else H_RUN_ANY) * w)
        row = m[y]
        x = 0
        while x < w:
            if row[x]:
                j = x
                while j < w and row[j]:
                    j += 1
                if j - x >= min_run:
                    out[y, x:j] = 0.0
                x = j
            else:
                x += 1
    for x in range(w):
        if not (x < COL_FRAC * w or x > (1 - COL_FRAC) * w):
            continue
        min_run = int(V_RUN * h)
        col = m[:, x]
        y = 0
        while y < h:
            if col[y]:
                j = y
                while j < h and col[j]:
                    j += 1
                if j - y >= min_run:
                    out[y:j, x] = 0.0
                y = j
            else:
                y += 1
    return out


def meaningful_components(cell, ink_map_fn):
    """Test one cell; returns (is_meaningful_ink, components list for debug)."""
    d = ink_map_fn(cell)
    d = strip_rules(d)
    h, w = d.shape
    if d.max() <= 1.0:
        return False, []
    m = d > max(10.0, 0.28 * float(d.max()))
    ty = int(TRIM_Y * h)
    tx = int(TRIM_X * w)
    m[:ty, :] = False
    m[h - ty:, :] = False
    m[:, :tx] = False
    m[:, w - tx:] = False
    if int(m.sum()) < 6:
        return False, []
    n, _, stats, _ = cv2.connectedComponentsWithStats(m.astype(np.uint8), 8)
    kept = []
    for i in range(1, n):
        x, y, bw, bh, area = stats[i]
        chf = bh / h
        cwf = bw / w
        af = area / float(h * w)
        if chf <= 0.11 and bw >= 2.0 * bh:
            continue                     # rule residue (flat, wide)
        if chf <= 0.30 and cwf <= 0.13 and af <= 0.012:
            continue                     # placeholder dot
        kept.append((x, y, bw, bh, area))
    return (len(kept) > 0), kept


def ink_verdict(cell, ink_map_fn):
    """Return (is_blank, components list for debug)."""
    meaningful, comps = meaningful_components(cell, ink_map_fn)
    return (not meaningful), comps


def _self_test():
    sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
    import evaluate as E, ground_truth as GT

    FORMS = {'A': ('SnapScanner 13-11-2026 18_51_5.jpg', GT.A_ROWS),
             'C': ('۲۰۲۶۱۱۱۲_۲۳۳۵۴۷.jpg', GT.C_ROWS),
             'D': ('CamScanner ۲۰۲۶-۱۱-۱۲ ۲۳.۳۰.jpg', GT.D_ROWS)}
    base = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..', 'samples')
    blank_rej = blank_tot = fill_ok = fill_tot = 0
    for tag, (fn, rows) in FORMS.items():
        cells = E.extract_cells(os.path.join(base, fn))
        by_key = {(r, c): crop for r, c, crop in cells}
        for col in E.NUMERIC_COLUMNS:
            for i, g in enumerate(rows):
                crop = by_key.get((i + 1, col))
                if crop is None:
                    continue
                blank, _ = ink_verdict(crop, E.ink_map)
                if g.get(col) is None:
                    blank_tot += 1
                    blank_rej += int(blank)
                else:
                    fill_tot += 1
                    fill_ok += int(not blank)
    print('blank rejected: %d/%d (%.1f%%)' % (blank_rej, blank_tot, 100 * blank_rej / blank_tot))
    print('filled kept   : %d/%d (%.1f%%)' % (fill_ok, fill_tot, 100 * fill_ok / fill_tot))


if __name__ == '__main__':
    _self_test()
