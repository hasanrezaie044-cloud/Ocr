#!/usr/bin/env python3
"""Evaluation-only probe; NOT an Android pipeline replay or training dataset.
Locates ruling lines on one clean reference for manually checked first-three-row
labels, then runs the bundled digit model on diagnostic crops. Saves every crop
and tensor so a model result cannot be confused with an Android extraction result.
Requires Pillow, numpy, opencv-python-headless, onnxruntime.
"""
import argparse
import csv
import hashlib
import json
import sys
from pathlib import Path

import cv2
import numpy as np
from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'tools/training'))
import evaluate as legacy


def kotlin_input(cell):
    """Mirror CellPreparer's integer box blur and integer area bins (not cv2 resize)."""
    h, w = cell.shape
    r = max(3, int(max(3., w / 14.) * 2 + .5))
    tmp = np.empty((h, w), np.int64)
    for y in range(h):
        sums = np.r_[0, np.cumsum(cell[y], dtype=np.int64)]
        for x in range(w):
            lo, hi = max(0, x-r), min(w-1, x+r)
            tmp[y, x] = (sums[hi+1]-sums[lo]) // (hi-lo+1)
    bg = np.empty((h, w), np.int64)
    for x in range(w):
        sums = np.r_[0, np.cumsum(tmp[:, x])]
        for y in range(h):
            lo, hi = max(0, y-r), min(h-1, y+r)
            bg[y, x] = (sums[hi+1]-sums[lo]) // (hi-lo+1)
    d = np.maximum(bg-cell.astype(np.int64), 0).astype(np.float32)
    if d.max() <= 1:
        return None
    d = legacy._strip_border_rules(d)
    if d.max() <= 1:
        return None
    ys, xs = np.nonzero(d >= max(8., .28 * float(d.max())))
    if not len(xs):
        return None
    x0, x1, y0, y1 = xs.min(), xs.max(), ys.min(), ys.max()
    bw, bh = x1-x0+1, y1-y0+1
    if bw < 2 and bh < 2:
        return None
    scale = min(100 / bw, 30 / bh)
    nw, nh = max(1, int(bw*scale+.5)), max(1, int(bh*scale+.5))
    out = np.zeros((32, 128), np.float32)
    for ty in range(nh):
        sy0 = ty*bh//nh
        sy1 = max(sy0+1, (ty+1)*bh//nh)
        for tx in range(nw):
            sx0 = tx*bw//nw
            sx1 = max(sx0+1, (tx+1)*bw//nw)
            out[(32-nh)//2+ty, (128-nw)//2+tx] = d[y0+sy0:y0+sy1, x0+sx0:x0+sx1].mean()
    return out / out.max() if out.max() else None


def decode(logits):
    previous, text = -1, ''
    for index in logits.argmax(-1):
        if index and index != previous:
            text += str(index-1)
        previous = index
    return text


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('sources', type=Path)
    p.add_argument('--out', type=Path, default=ROOT / '.cache/cell-audit')
    args = p.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    names = ['CamScanner ۲۰۲۶-۱۲-۱۴ ۱۹.۴۸.jpg', 'FormOCR_1797265487508.jpg']
    names += [f'CamScanner ۲۰۲۶-۱۲-۱۴ ۲۲.{t}.jpg' for t in ['۱۴','۱۵','۱۶','۱۷','۱۸','۱۹','۲۱','۲۲','۲۲ (1)']]
    # The duplicate suffix is outside the time in the supplied filename.
    names[-1] = 'CamScanner ۲۰۲۶-۱۲-۱۴ ۲۲.۲۲ (1).jpg'
    for stamp, record in [('22-35-11',56), ('22-36-44',57), ('22-39-20',58)]:
        names += [f'scan_2026-12-14_{stamp}_{record}_{mode}.jpg' for mode in ['bw','original']]
    inventory = []
    for name in names:
        source = args.sources / name
        with Image.open(source) as image:
            inventory.append(dict(file=name, width=image.width, height=image.height,
                sha256=hashlib.sha256(source.read_bytes()).hexdigest(), usage='evaluation_only',
                independent_page='unverified; variants must not be split across train/test'))
    (args.out/'inventory.json').write_text(json.dumps(inventory, ensure_ascii=False, indent=2))
    import onnxruntime as ort
    session = ort.InferenceSession(str(ROOT/'app/src/main/assets/models/digits_crnn.onnx'), providers=['CPUExecutionProvider'])
    image = np.array(Image.open(args.sources/names[0]).convert('L'))
    small = cv2.resize(image, (1100, round(image.shape[0]*1100/image.shape[1])))
    mask = cv2.threshold(small,0,255,cv2.THRESH_BINARY_INV+cv2.THRESH_OTSU)[1]
    rules = cv2.morphologyEx(mask,cv2.MORPH_OPEN,np.ones((1,150),np.uint8))
    ids = np.where((rules>0).sum(1)>400)[0]
    groups = np.split(ids, np.where(np.diff(ids)>1)[0]+1)
    lines = [float(g.mean()) for g in groups if len(g)]
    if len(lines) != 43:
        raise RuntimeError('Fixture ruling layout changed; refuse to invent labels/crops')
    # Manually checked from the supplied page, not predictions/pseudo-labels.
    columns = [('serial',45.5,97.5,['292','292','1956']),
               ('toll',97.5,180.5,['0','0','0']),
               ('hours',460.5,512.5,['0','0','10']),
               ('km',512.5,564.5,['80','80','160'])]
    results=[]
    for row in range(3):
        for col,left,right,labels in columns:
            sx, sy = image.shape[1]/1100, image.shape[0]/small.shape[0]
            # Independent diagnostic crop, not claimed to be CellExtractor's rectangle.
            rect = [round(left*sx)+2, round(lines[row+2]*sy)+2,
                    round(right*sx)-2, round(lines[row+3]*sy)-2]
            x0,y0,x1,y1=rect
            crop=image[y0:y1,x0:x1]
            stem=f'r{row+1}_{col}'
            cv2.imwrite(str(args.out/f'{stem}_crop.png'),crop)
            for method, prepare in [('kotlin_mirror',kotlin_input),('legacy_evaluator',legacy.to_model_input)]:
                tensor=prepare(crop)
                text=''
                if tensor is not None:
                    cv2.imwrite(str(args.out/f'{stem}_{method}.png'),(tensor*255).astype('uint8'))
                    text=decode(session.run(None,{'input':tensor[None,None]})[0][0])
                results.append(dict(row=row+1,column=col,expected=labels[row],method=method,
                    raw=text,correct=text==labels[row],rect=json.dumps(rect)))
    with (args.out/'results.csv').open('w') as f:
        writer=csv.DictWriter(f,fieldnames=list(results[0]));writer.writeheader();writer.writerows(results)
    for method in ['kotlin_mirror','legacy_evaluator']:
        subset=[r for r in results if r['method']==method]
        print(method, sum(r['correct'] for r in subset), '/', len(subset))
    print('Diagnostic only: no Android grid/date/text/parser replay; 17 files inventoried, 1 page/12 numeric cells tested.')

if __name__ == '__main__':
    main()
