"""
Line detection used by the grid geometry.

Given a binary ink image, `find_lines` returns the near-horizontal and
near-vertical straight runs that make up the printed table, each described by
its slope, its intercept, a coverage count and how many separate runs support it.

The implementation is deliberately simple and deterministic: probabilistic Hough
segments, then clustering by slope, then one line per cluster.  A more elaborate
estimator buys nothing here because the sheets are rigid and the only real
nuisance is handwriting crossing the rulings.
"""
import math

import cv2
import numpy as np


def _hough(bw, horizontal):
    """Hough segments split into near-horizontal and near-vertical rules.

    Orientation is decided from the segment's *angle*, not from a slope
    threshold in image coordinates.  A vertical rule is very tall, so its
    dy/dx is enormous and repeatedly overflows the guard tests; working from
    the angle keeps one code path for both directions.
    """
    img = bw if bw.dtype == np.uint8 else bw.astype(np.uint8)
    w = img.shape[1]
    min_len = int(w * 0.18)
    segs = cv2.HoughLinesP(
        img, rho=1, theta=np.pi / 360.0,
        threshold=max(30, int(w * 0.035)),
        minLineLength=min_len,
        maxLineGap=max(8, int(w * 0.02)),
    )
    out = []
    if segs is None:
        return out
    for s in segs:
        x1, y1, x2, y2 = s.reshape(-1)[:4].astype(float)
        dx, dy = x2 - x1, y2 - y1
        length = math.hypot(dx, dy)
        if length < 1:
            continue
        ang = math.degrees(math.atan2(dy, dx)) % 180.0
        # 0 deg = horizontal, 90 deg = vertical
        if horizontal:
            dev = min(ang, 180.0 - ang)
            if dev > 8.0:
                continue
            slope = dy / dx if abs(dx) > 1e-9 else 0.0
            out.append(dict(slope=slope,
                            intercept=(y1 + y2) / 2 - slope * (x1 + x2) / 2,
                            length=length))
        else:
            dev = abs(ang - 90.0)
            if dev > 8.0:
                continue
            slope = dx / dy if abs(dy) > 1e-9 else 0.0
            out.append(dict(slope=slope,
                            intercept=(x1 + x2) / 2 - slope * (y1 + y2) / 2,
                            length=length))
    return out


def _cluster(segs, intercept_key):
    """Group segments with near-identical slope+intercept into single lines."""
    if not segs:
        return []
    slope = np.array([s['slope'] for s in segs])
    icpt = np.array([s[intercept_key] for s in segs])
    order = np.argsort(slope)
    lines = []
    cur = []
    for i in order:
        if not cur:
            cur = [i]
            continue
        with np.errstate(invalid='ignore'):
            d_slope = abs(slope[i] - np.mean([slope[j] for j in cur]))
        if not np.isfinite(d_slope):
            d_slope = 0.0
        if d_slope < 0.02 and abs(icpt[i] - np.mean([icpt[j] for j in cur])) < 26:
            cur.append(i)
        else:
            lines.append(cur)
            cur = [i]
    if cur:
        lines.append(cur)
    out = []
    for idx in lines:
        s = float(np.mean([slope[j] for j in idx]))
        c = float(np.mean([icpt[j] for j in idx]))
        support = float(sum(segs[j]['length'] for j in idx))
        out.append(dict(slope=s, intercept=c, support=support,
                        n=len(idx), segments=[segs[j] for j in idx]))
    out.sort(key=lambda d: d['intercept'])
    return out


def find_lines(bw, min_support_frac=0.0):
    """
    Return dicts of horizontal and vertical rules.

    Each entry is {slope, intercept, support, n}.  `support` is the summed
    length of the supporting Hough segments; for a full printed rule it is
    roughly n_rows * table_width, i.e. it saturates, so callers must treat rule
    evidence as binary rather than as a graded coverage score.
    """
    hb = np.zeros_like(bw)
    hb[bw > 0] = 255
    hs = _hough(hb, horizontal=True)
    vs = _hough(hb, horizontal=False)
    H = _cluster(hs, 'intercept')
    V = _cluster(vs, 'intercept')
    if min_support_frac > 0:
        lim = min_support_frac * bw.shape[1]
        H = [d for d in H if d['support'] >= lim]
        V = [d for d in V if d['support'] >= lim]
    return H, V
