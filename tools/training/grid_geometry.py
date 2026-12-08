"""
Persian work-form grid detection  (final algorithm, used as the reference
specification for the Kotlin implementation).

Steps
-----
1.  grayscale -> deskew -> background normalisation -> binary
2.  horizontal rules  : Hough segments clustered into lines -> row bands
3.  vertical rules    : Hough segments clustered into lines -> support profile
4.  rule matching     : the printed form has 11 columns with known relative
    widths.  The observed rules are matched to the template by *sequential gap
    matching*: walk the observed rules from left to right and decide, for each
    gap, how many template columns it spans (1..3).  This is robust because it
    uses only local gap ratios, and it detects cropped pages naturally (the
    walk starts at any template column).
5.  snapping          : every predicted rule is snapped to the strongest nearby
    observed rule (or kept as predicted when no evidence exists, e.g. a rule
    hidden in a shadow).
"""
import sys, os, json, math
sys.path.insert(0, '/tmp/work')
import cv2, numpy as np
import lines2, ocrlib

# logical columns in page order (left -> right)
ORDER_LTR = ['serial', 'toll', 'food', 'hotel', 'highway', 'hours', 'km',
             'dest', 'origin', 'date', 'rownum']
ALL_COLUMNS = ORDER_LTR
COLUMN_LABELS_FA = {
    'serial': 'سری', 'toll': 'عوارض', 'food': 'غذا', 'hotel': 'هتل',
    'highway': 'عوارض بزرگراه', 'hours': 'ساعات در اختیار', 'km': 'کیلومتر',
    'dest': 'مقصد', 'origin': 'مبداء', 'date': 'تاریخ', 'rownum': 'ردیف'}
NUMERIC_COLUMNS = {'serial', 'toll', 'food', 'hotel', 'highway', 'hours', 'km', 'rownum'}

# Physical widths of the 11 printed columns, in an arbitrary but *absolute* unit
# (measured on form D where every vertical rule is visible).  They are kept
# unnormalised on purpose: only the page scale varies between scans, so the
# template must stay in physical units for the scale to be meaningful.
WIDTHS_MM = np.array([104, 164, 185, 205, 164, 101, 100, 342, 262, 221, 81],
                     dtype=np.float64)
FP_MM_WIDTH = float(WIDTHS_MM.sum())            # 1929 units
# K = table width / row pitch, measured on every reference scan (31.6 .. 32.0)
ASPECT_K = 31.6
CUMS = np.concatenate([[0.0], np.cumsum(WIDTHS_MM)])
WIDTHS = WIDTHS_MM                              # backwards-compatible alias

def imread(p):
    return cv2.imdecode(np.fromfile(p, dtype=np.uint8), cv2.IMREAD_COLOR)

def prepare(path):
    b = imread(path)
    g = cv2.cvtColor(b, cv2.COLOR_BGR2GRAY)
    ang = ocrlib.estimate_skew(g)
    g2 = ocrlib.rotate(g, ang)
    gn = ocrlib.normalize_bg(g2)
    bw = ocrlib.bin_inv(gn)
    return gn, bw, ang

def mid_y(d, w): return d['slope'] * w / 2 + d['intercept']
def mid_x(d, h): return d['slope'] * h / 2 + d['intercept']

def dedupe(lines, midfn, tol):
    out = []
    for d in sorted(lines, key=midfn):
        if out and abs(midfn(d) - midfn(out[-1])) < tol:
            if d['support'] > out[-1]['support']:
                out[-1] = d
        else:
            out.append(d)
    return out

def find_row_lines(Hs, w, h):
    """Find the table's row lattice among the detected horizontal rules.

    The rows of a printed form are evenly pitched, but the detected rules are
    not clean: handwriting underlines, stamp edges and half-visible rules show
    up between the real ones.  On form C there is a spurious rule about 40 px
    into an 89 px row, and a naive "longest run of near-equal gaps" scan stops
    at it and silently drops the last rows of the table.

    This walks the rules as a lattice instead: step to the next rule when the
    gap is the current pitch (or two of them, bridging one rule the detector
    missed), and ignore anything lying between lattice points.  The best ladder
    is the one that counts the most rows while leaving the fewest holes and
    keeping the most regular pitch, so a run of noise cannot masquerade as a
    long table.

    Returns ``(i0, i1, pitch)`` indexing the caller's (y-sorted) list.
    """
    order = sorted(range(len(Hs)), key=lambda i: mid_y(Hs[i], w))
    ys = [mid_y(Hs[i], w) for i in order]
    n = len(ys)
    if n < 3:
        return 0, n - 1, None, list(range(n))

    floor = max(4.0, h * 0.004)

    def walk(start, tol):
        seq = [start]
        pitch = None
        for j in range(start + 1, n):
            d = ys[j] - ys[seq[-1]]
            if d < floor:
                continue                      # duplicate or noise
            if pitch is None:
                pitch, seq = d, seq + [j]
                continue
            k = int(round(d / pitch))
            if k < 1 or k > 2:
                continue                      # between points, or too far
            if abs(d - k * pitch) > tol * pitch:
                continue                      # off-lattice
            seq.append(j)
            pitch = 0.75 * pitch + 0.25 * (d / k)
        return seq, pitch

    best = None
    for tol in (0.12, 0.18):
        for start in range(n):
            seq, pitch = walk(start, tol)
            if len(seq) < 4 or not pitch:
                continue
            gaps = [ys[seq[k + 1]] - ys[seq[k]] for k in range(len(seq) - 1)]
            mult = [max(1, int(round(g / pitch))) for g in gaps]
            resid = [abs(g - mm * pitch) / (mm * pitch) for g, mm in zip(gaps, mult)]
            reg = 1.0 - float(np.mean(resid)) if resid else 0.0
            holes = sum(mm - 1 for mm in mult)
            # rows counted, then fewest holes, then most regular, then longest
            score = (len(seq) - 1, -holes, round(reg, 3), ys[seq[-1]] - ys[seq[0]])
            if best is None or score > best[0]:
                best = (score, seq, pitch)
    if best is None:
        return 0, n - 1, None
    _, seq, pitch = best

    # Prune intruders that *split* a real row.  When the rules either side of a
    # point are one pitch apart, the point between them cannot be a row
    # boundary -- a row is one pitch tall, so it is an artefact sitting inside a
    # row.  On form C this is what removes the rules 39 px into an 89 px row.
    # Re-estimate the pitch from the ladder itself before pruning.  The running
    # average carried along by the walk drifts towards the bridging gaps it just
    # accepted, so it is no longer a trustworthy reference here; the median of
    # the single-step gaps is.
    if len(seq) > 3:
        d = np.diff([ys[i] for i in seq])
        single = d[d <= 1.45 * np.median(d)]
        if len(single) >= 3:
            pitch = float(np.median(single))

    changed = True
    while changed and len(seq) > 3:
        changed = False
        for k in range(1, len(seq) - 1):
            d = ys[seq[k + 1]] - ys[seq[k - 1]]
            if abs(d - pitch) <= 0.28 * pitch:
                del seq[k]
                changed = True
                break

    return order[seq[0]], order[seq[-1]], pitch, [order[i] for i in seq]


def match_rules(observed, span, w=None, n_rows=None):
    """Fit the observed vertical rules to the printed column template.

    The sheet is a fixed printed form, so two things are already known: the page
    scale follows from the measured row pitch
    (``scale = ASPECT_K * pitch / FP_MM_WIDTH``), and the template's cumulative
    column boundaries ``CUMS`` are fixed in physical units.

    What is unknown is *where the template sits on the page*, and which of the
    eleven columns is leftmost.  The search therefore anchors the template at
    the first detected rule and tries every ``a`` in 0..10, scoring each
    candidate on how many template boundaries land on a real rule.

    ``a`` is the index such that ``CUMS[a]`` is the leftmost template boundary
    on the page -- i.e. ``a`` counts the columns cropped off the left, and is
    also the index of the first visible column.  Keeping that identity explicit
    is what stops cropped scans from being read one column to the right.

    Returns ``(bounds, meta)``.
    """
    n = len(observed)
    if n < 2:
        return None
    if w is None:
        w = int(observed[-1]) + 1
    m = len(WIDTHS_MM)
    span = float(span)
    pitch = span / float(n_rows) if n_rows else span / 34.0
    sc = (ASPECT_K * pitch) / FP_MM_WIDTH
    if sc <= 0:
        return None
    tol = max(8.0, 0.010 * sc * FP_MM_WIDTH)

    m = len(WIDTHS_MM)

    # --- recover the template offset from the rules, by voting ---------------
    #
    # For every (observed rule, template boundary) pairing, the offset that the
    # pairing implies is  x0 = o - CUMS[k] * sc.  The correct table produces a
    # strong cluster of identical x0 values, because all of its genuine rules
    # imply the same origin.  Handwriting and page artefacts are not aligned
    # with the template, so they scatter and vote for nothing.
    #
    # This is why the fit does not anchor on "the first detected rule": that
    # rule may be a margin artefact (form A) or the boundary of a cropped column
    # (forms B and C), and in both cases the anchor is not a template boundary.
    votes = {}
    for o in observed:
        for k in range(m + 1):
            x0 = float(o) - CUMS[k] * sc
            # the fitted table has to land somewhere plausible on the page
            if x0 < -0.55 * w or x0 > 1.15 * w:
                continue
            key = int(round(x0 / 3.0))
            c = votes.setdefault(key, [0, 0.0, []])
            c[0] += 1
            c[1] += x0
            c[2].append(x0)
    if not votes:
        return None

    def score_cluster(v):
        n, total, xs = v
        x0 = total / n
        pred = x0 + CUMS * sc
        d = np.array([min(abs(q - o) for o in observed) for q in pred])
        hits = int((d <= tol).sum())
        onpaper = int(((pred >= -0.05 * w) & (pred <= 1.05 * w)).sum())
        return (hits, onpaper, -round(float(d.sum()), 1)), x0

    best = None
    for key in sorted(votes):
        sc_v, x0 = score_cluster(votes[key])
        if best is None or sc_v > best[0]:
            best = (sc_v, x0)

    # refine the winning offset: nudge it to minimise the residual over the
    # boundaries that actually have support
    _, x0 = best
    for _ in range(3):
        pred = x0 + CUMS * sc
        resid = []
        for q in pred:
            o = min(observed, key=lambda o: abs(o - q))
            if abs(o - q) <= 2.5 * tol:
                resid.append(o - q)
        if not resid:
            break
        x0 += float(np.median(resid))
    pred = x0 + CUMS * sc

    bounds = []
    for q in pred:
        near = [o for o in observed if abs(o - q) <= tol]
        bounds.append(int(round(min(near, key=lambda o: abs(o - q)))) if near else int(round(q)))
    for k in range(1, len(bounds)):
        if bounds[k] <= bounds[k - 1] + 4:
            bounds[k] = bounds[k - 1] + 4

    # --- which template columns are actually on the page --------------------
    # `first_col` is the index of the left boundary of the first column that is
    # wholly or partly on the page, which is also the index of that column.
    # Callers pair it up as (bounds[first_col], bounds[first_col + 1]).
    #
    # Note it is *not* "number of columns cropped": on form C the boundaries for
    # the cropped columns sit at negative x, so the first on-page boundary is
    # bounds[4] and the first readable column is 'highway' (index 4) -- taking
    # min(onpage) - 1 would hand the caller column 3, whose left edge is off the
    # paper, producing one garbage cell per row.
    onpage = [k for k in range(m + 1) if -0.02 * w <= bounds[k] <= 1.02 * w]
    first_col = min(onpage) if onpage else 0
    first_col = max(0, min(m - 1, first_col))
    hits = int(sum(1 for q in pred if min(abs(q - o) for o in observed) <= tol))

    return bounds, dict(offset=float(x0), scale=float(sc), hits=hits,
                        first_col=first_col, pitch=pitch,
                        pred=[float(v) for v in pred])


def analyze(path, verbose=False):
    gn, bw, ang = prepare(path)
    h, w = bw.shape
    H, V = lines2.find_lines(bw)
    H = [d for d in H if 0.004 * h < mid_y(d, w) < 0.996 * h]
    Hs = dedupe(H, lambda d: mid_y(d, w), max(4, h * 0.008))
    i0, i1, med, kept = find_row_lines(Hs, w, h)
    y_top, y_bot = mid_y(Hs[i0], w), mid_y(Hs[i1], w)
    # keep only the lattice points: the rules that fell between rows were
    # artefacts, and leaving them in would create extra one-pixel-tall bands
    rowlines = [Hs[i] for i in kept]
    n_rows = len(rowlines) - 1
    span = max(1.0, y_bot - y_top)
    # observed vertical rules (strong, isolated)
    raw = np.zeros(w)
    for d in V:
        x = mid_x(d, h)
        if 0 <= x < w:
            raw[int(round(x))] = max(raw[int(round(x))], d['support'])
    obs = []
    min_sep = max(6, int(round(w * 0.006)))
    for x in range(1, w - 1):
        if raw[x] >= 0.30 * span and raw[x] >= raw[x - 1] and raw[x] >= raw[x + 1]:
            if obs and x - obs[-1] < min_sep:
                if raw[x] > raw[obs[-1]]:
                    obs[-1] = x
            else:
                obs.append(x)
    if len(obs) < 3:
        return None
    fit = match_rules(obs, span, w, n_rows)
    if fit is None:
        return None
    bounds, meta = fit
    cols = ORDER_LTR[:]
    info = dict(skew=ang, size=(w, h), y_top=y_top, y_bot=y_bot, bounds=bounds,
                cols=cols, n_rows=n_rows, obs=obs, **meta)
    if verbose:
        print('skew=%.2f size=%s' % (ang, (w, h)))
        print('   observed', obs)
        print('   bounds  ', bounds)
        print('   cols    ', cols)
        print('   meta    ', meta)
    return dict(gray=gn, bw=bw, rowlines=rowlines, bounds=bounds, cols=cols,
                info=info, size=(w, h))

def row_bands(res):
    Hs = res['rowlines']; w = res['size'][0]
    ys = [mid_y(d, w) for d in Hs]
    return [(ys[i], ys[i + 1], (Hs[i]['slope'], Hs[i]['intercept']),
             (Hs[i + 1]['slope'], Hs[i + 1]['intercept']))
            for i in range(len(ys) - 1) if ys[i + 1] - ys[i] > 6]

def cell_crop(gray, cyl, cxl, cyr, cxr, out_h=96, max_w=1400):
    th = max(4.0, (cyr[0] * cxl + cyr[1]) - (cyl[0] * cxl + cyl[1]))
    tw = cxr - cxl
    out_w = max(24, min(max_w, int(round(out_h * tw / max(1.0, th)))))
    poly = np.array([[cxl, cyl[0] * cxl + cyl[1]],
                     [cxr, cyl[0] * cxr + cyl[1]],
                     [cxr, cyr[0] * cxr + cyr[1]],
                     [cxl, cyr[0] * cxl + cyr[1]]], np.float32)
    dst = np.array([[0, 0], [out_w - 1, 0], [out_w - 1, out_h - 1], [0, out_h - 1]], np.float32)
    M = cv2.getPerspectiveTransform(poly, dst)
    return cv2.warpPerspective(gray, M, (out_w, out_h), flags=cv2.INTER_CUBIC,
                               borderMode=cv2.BORDER_REPLICATE)

if __name__ == '__main__':
    base = '/home/user/Ocr/samples/'
    for p in sorted(os.listdir(base)):
        r = analyze(base + p, verbose=True)
        if r is None:
            print('FAILED', p); continue
        print('   rows', len(row_bands(r)))
        vis = cv2.cvtColor(r['gray'], cv2.COLOR_GRAY2BGR)
        w, h = r['size']
        for x in r['bounds']:
            cv2.line(vis, (int(x), int(r['info']['y_top'])), (int(x), int(r['info']['y_bot'])), (0, 170, 0), 2)
        cv2.imwrite('/tmp/work/grid_%s.png' % p[:6].replace(' ', '_'),
                    cv2.resize(vis, None, fx=0.5, fy=0.5))
