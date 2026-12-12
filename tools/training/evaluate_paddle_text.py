#!/usr/bin/env python3
"""Offline Paddle text smoke evaluation on annotated reference crops.

This uses the Python geometry mirror, not Android; it does not measure on-device
behavior and the four scans are photographs of the same physical page.
"""
import json
import re
import unicodedata
from pathlib import Path

import cv2
import numpy as np
import onnxruntime as ort

import evaluate
import ground_truth as gt

ROOT = Path(__file__).resolve().parents[2]
CHARS = [""] + json.loads((ROOT / "app/src/main/assets/models/paddle_arabic_ppocrv5_chars.json").read_text()) + [" "]
MODEL = ROOT / "app/src/main/assets/models/paddle_arabic_ppocrv5.onnx"
SAMPLES = {
    "A": ("SnapScanner 13-11-2026 18_51_5.jpg", gt.A_ROWS),
    "C": ("۲۰۲۶۱۱۱۲_۲۳۳۵۴۷.jpg", gt.C_ROWS),
    "D": ("CamScanner ۲۰۲۶-۱۱-۱۲ ۲۳.۳۰.jpg", gt.D_ROWS),
    "E": ("CamScanner ۲۰۲۶-۱۲-۰۸ ۲۲.۴۷.jpg", gt.A_ROWS),
}


def reverse_arabic(text):
    parts = re.findall(r"[a-zA-Z0-9 :*./%+\-]+|[^a-zA-Z0-9 :*./%+\-]", text)
    return "".join(reversed(parts)).strip()


def recognize(session, crop):
    h, w = crop.shape
    width = min(320, max(1, int(np.ceil(48 * w / h))))
    image = cv2.resize(crop, (width, 48), interpolation=cv2.INTER_LINEAR)
    x = np.zeros((1, 3, 48, 320), np.float32)
    x[:, :, :, :width] = image.astype(np.float32)[None, None, :, :] / 127.5 - 1
    result = session.run(None, {session.get_inputs()[0].name: x})[0][0]
    assert result.shape[1] == len(CHARS)
    prev, out = -1, []
    for index in result.argmax(axis=1):
        if index and index != prev:
            out.append(CHARS[index])
        prev = index
    return reverse_arabic("".join(out))


def normalize(text):
    # Match PersianText.normalize: no NFKC compatibility folding.
    text = unicodedata.normalize('NFC', text)
    text = text.translate(str.maketrans({"ي": "ی", "ى": "ی", "ك": "ک", "ة": "ه", "ـ": ""}))
    return " ".join(text.split())


def main():
    opts = ort.SessionOptions()
    opts.intra_op_num_threads = 2
    session = ort.InferenceSession(str(MODEL), opts, providers=["CPUExecutionProvider"])
    total = correct = nonempty = 0
    for tag, (filename, rows) in SAMPLES.items():
        cells = evaluate.extract_cells(str(ROOT / "samples" / filename))
        if cells is None:
            print(f"{tag}: grid not detected")
            continue
        n = ok = read = 0
        for row, col, crop in cells:
            if col not in ("origin", "dest") or row > len(rows):
                continue
            expected = rows[row - 1].get(col)
            if not expected:
                continue
            actual = recognize(session, crop)
            n += 1
            read += bool(actual)
            ok += normalize(actual) == normalize(expected)
        total += n
        correct += ok
        nonempty += read
        print(f"{tag}: exact {ok}/{n}; nonempty {read}/{n}", flush=True)
    print(f"total: exact {correct}/{total}; nonempty {nonempty}/{total} (same physical form; not Android)")


if __name__ == "__main__":
    main()
