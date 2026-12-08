"""Extract cells at a FIXED size per column, so rows of a column are comparable
pixel-for-pixel -- required for static-layer (pre-printed) subtraction."""
import os, sys, json
import numpy as np
import cv2
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import grid_geometry as grid
import ground_truth as gt

BASE = '/home/user/Ocr/samples/'
OUT = os.environ.get('CELLS_OUT', '/tmp/work2/cells2')
FORMS = {'A': ('SnapScanner 13-11-2026 18_51_5.jpg', gt.A_ROWS),
         'C': ('۲۰۲۶۱۱۱۲_۲۳۳۵۴۷.jpg', gt.C_ROWS),
         'D': ('CamScanner ۲۰۲۶-۱۱-۱۲ ۲۳.۳۰.jpg', gt.D_ROWS)}
# fixed normalised cell size (h, w) per column family
SIZE = {'serial': (56, 120), 'toll': (56, 150), 'food': (56, 170), 'hotel': (56, 180),
        'highway': (56, 200), 'hours': (56, 130), 'km': (56, 130), 'rownum': (56, 90),
        'dest': (56, 300), 'origin': (56, 240), 'date': (56, 275)}


def warp_fixed(gray, sl0, sl1, x0, x1, out_h, out_w, inset_x=0.02, inset_y=0.10):
    """Warp the cell rectangle, insetting slightly so the printed rules are
    excluded from the usable area but any ink touching them is preserved."""
    dx = (x1 - x0) * inset_x
    xa, xb = x0 + dx, x1 - dx
    hgt = (sl1[0] * xa + sl1[1]) - (sl0[0] * xa + sl0[1])
    ya0 = sl0[0] * xa + sl0[1] + hgt * inset_y * 0.5
    ya1 = sl1[0] * xa + sl1[1] - hgt * inset_y * 0.5
    poly = np.array([[xa, ya0], [xb, ya0], [xb, ya1], [xa, ya1]], np.float32)
    dst = np.array([[0, 0], [out_w - 1, 0], [out_w - 1, out_h - 1], [0, out_h - 1]], np.float32)
    M = cv2.getPerspectiveTransform(poly, dst)
    return cv2.warpPerspective(gray, M, (out_w, out_h), flags=cv2.INTER_CUBIC,
                               borderMode=cv2.BORDER_REPLICATE)


def main():
    os.makedirs(OUT, exist_ok=True)
    man = {}
    for tag, (fn, rows) in FORMS.items():
        res = grid.analyze(BASE + fn)
        bands = grid.row_bands(res)
        b = res['bounds']
        cols = res['cols']
        first = res['info']['first_col']
        visible = cols[first:]
        d = os.path.join(OUT, tag)
        os.makedirs(d, exist_ok=True)
        n = 0
        for ri in range(len(bands)):
            y0, y1, sl0, sl1 = bands[ri]
            for ci, col in enumerate(visible):
                k = first + ci
                if k + 1 >= len(b):
                    continue
                x0, x1 = b[k], b[k + 1]
                if x1 - x0 < 8:
                    continue
                oh, ow = SIZE.get(col, (56, 160))
                c = warp_fixed(res['gray'], sl0, sl1, x0, x1, oh, ow)
                cv2.imwrite(os.path.join(d, 'r%02d_%s.png' % (ri + 1, col)), c)
                n += 1
        man[tag] = {'file': fn, 'visible': visible, 'first_col': first,
                    'n_bands': len(bands), 'sizes': {c: SIZE.get(c) for c in visible}}
        print(tag, len(bands), 'bands', n, 'cells', visible)
    json.dump(man, open(os.path.join(OUT, 'manifest.json'), 'w'), ensure_ascii=False, indent=1)


if __name__ == '__main__':
    main()
