"""Render labelled column montages from any form so ground truth can be verified
by eye against the printed/scribed totals (arithmetic cross-check)."""
import os, sys, json
import numpy as np
import cv2
sys.path.insert(0, '/tmp/work')
import grid

BASE = '/home/user/Ocr/samples/'
FORMS = {'A': 'SnapScanner 13-11-2026 18_51_5.jpg',
         'B': 'SnapScanner 13-11-2026 14_58_6.jpg',
         'C': '۲۰۲۶۱۱۱۲_۲۳۳۵۴۷.jpg',
         'D': 'CamScanner ۲۰۲۶-۱۱-۱۲ ۲۳.۳۰.jpg'}
_cache = {}


def get(tag):
    if tag not in _cache:
        _cache[tag] = grid.analyze(BASE + FORMS[tag])
    return _cache[tag]


def montage(tag, cols, rows=None, scale=2.0, out_h=44, pad=26):
    res = get(tag)
    bands = grid.row_bands(res)
    b = res['bounds']; cs = res['cols']
    if rows is None:
        rows = list(range(1, len(bands) + 1))
    order = [cs.index(c) for c in cols]
    tiles = []
    for r in rows:
        if r < 1 or r > len(bands):
            continue
        y0, y1, sl0, sl1 = bands[r - 1]
        parts = []
        for ci in order:
            if ci + 1 >= len(b):
                continue
            c = grid.cell_crop(res['gray'], sl0, b[ci], sl1, b[ci + 1], out_h=out_h)
            w = min(420, max(50, int(c.shape[1] * scale)))
            parts.append(cv2.resize(c, (w, out_h), interpolation=cv2.INTER_LANCZOS4))
        hh = out_h
        row = np.hstack(parts)
        lab = np.full((hh, pad, 3), 255, np.uint8)
        cv2.putText(lab, str(r), (1, hh - 12), cv2.FONT_HERSHEY_SIMPLEX, 0.6, (0, 0, 0), 1)
        tiles.append(np.hstack([lab, cv2.cvtColor(row, cv2.COLOR_GRAY2BGR)]))
    W = max(t.shape[1] for t in tiles)
    tiles = [cv2.copyMakeBorder(t, 0, 0, 0, W - t.shape[1], cv2.BORDER_CONSTANT,
                                value=(255, 255, 255)) for t in tiles]
    return np.vstack(tiles)


def two_up(tag, cols, **kw):
    """Split long columns into two side-by-side halves to keep images readable."""
    res = get(tag)
    n = len(grid.row_bands(res))
    half = (n + 1) // 2
    top = montage(tag, cols, rows=list(range(1, half + 1)), **kw)
    bot = montage(tag, cols, rows=list(range(half + 1, n + 1)), **kw)
    H = max(top.shape[0], bot.shape[0])
    top = cv2.copyMakeBorder(top, 0, H - top.shape[0], 0, 0, cv2.BORDER_CONSTANT, value=(255, 255, 255))
    bot = cv2.copyMakeBorder(bot, 0, H - bot.shape[0], 0, 12, cv2.BORDER_CONSTANT, value=(255, 255, 255))
    return np.hstack([top, bot])


if __name__ == '__main__':
    tag = sys.argv[1]
    cols = sys.argv[2].split(',')
    out = sys.argv[3]
    img = two_up(tag, cols)
    cv2.imwrite(out, img)
    print('wrote', out, img.shape)
