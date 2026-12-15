"""Offline-only ablation of recorded Android tensors; never modifies app assets.
Usage: python tools/diagnostics/audit_numeric_trace.py TRACE.zip OUTPUT.csv
Fixed geometric component rule is diagnostic, not a proposed production filter.
"""
import csv
import hashlib
import io
import json
from pathlib import Path
import sys
import zipfile
import cv2
import numpy as np
import onnxruntime as ort
from audit_scan_cells import decode

ROOT = Path(__file__).resolve().parents[2]


def remove_rules(tensor):
    """Erase isolated elongated components, without labels or model feedback."""
    out = tensor.copy()
    count, labels, stats, _ = cv2.connectedComponentsWithStats((tensor > .15).astype('uint8'), 8)
    removed = 0
    for label in range(1, count):
        x, y, w, h, area = stats[label]
        if (h >= 16 and w <= 3) or (w >= 20 and h <= 3):
            mask = (labels == label).astype('uint8')
            mask = cv2.dilate(mask, np.ones((3, 3), np.uint8)) > 0
            out[mask] = 0
            removed += 1
    return out, removed


def recanvas(tensor):
    ys, xs = np.nonzero(tensor >= .28)
    if not len(xs):
        return tensor
    x0, x1, y0, y1 = xs.min(), xs.max()+1, ys.min(), ys.max()+1
    bw, bh = x1-x0, y1-y0
    scale = min(100/bw, 30/bh)
    nw, nh = max(1, int(bw*scale+.5)), max(1, int(bh*scale+.5))
    out = np.zeros((32, 128), np.float32)
    # Deliberately labeled tensor-space ablation, not Android preprocessing replay.
    out[(32-nh)//2:(32-nh)//2+nh, (128-nw)//2:(128-nw)//2+nw] = cv2.resize(tensor[y0:y1,x0:x1], (nw,nh), interpolation=cv2.INTER_AREA)
    return out


def main():
    model = ROOT/'app/src/main/assets/models/digits_crnn.onnx'
    session = ort.InferenceSession(str(model), providers=['CPUExecutionProvider'])
    def predict(t):
        return decode(session.run(None, {session.get_inputs()[0].name: t[None,None].astype(np.float32)})[0][0])
    rows = []
    with zipfile.ZipFile(sys.argv[1]) as z:
        metadata = json.loads(z.read('session.json'))
        assert hashlib.sha256(model.read_bytes()).hexdigest() == metadata['model_sha256']
        for i in range(1,17):
            m = json.loads(z.read(f'cell_{i}.json'))
            t = np.frombuffer(z.read(f'cell_{i}_tensor.f32be'),dtype='>f4').astype(np.float32).reshape(32,128)
            assert np.isfinite(t).all() and t.min() >= 0 and t.max() <= 1
            original = ''.join(str('۰۱۲۳۴۵۶۷۸۹'.index(c)) if c in '۰۱۲۳۴۵۶۷۸۹' else c for c in m['raw_model'])
            cleaned, n = remove_rules(t)
            rows.append(dict(cell=i,row=m['row'],column=m['column'],android_raw=original,replay=predict(t),removed_components=n,erase_only=predict(cleaned),erase_recanvas=predict(recanvas(cleaned)),reader_normalized=m['reader_normalized']))
    with open(sys.argv[2],'w') as f:
        writer=csv.DictWriter(f,fieldnames=list(rows[0]));writer.writeheader();writer.writerows(rows)
    print(json.dumps(metadata,indent=2));print(*rows,sep='\n')


if __name__ == '__main__':
    main()
