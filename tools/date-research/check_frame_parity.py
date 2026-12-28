"""Compare portable Kotlin exact-rational threshold/bbox/framing with Python reference.
Native OpenCV Otsu is deliberately NOT the reference (IPP ties can differ).
OpenCV INTER_LINEAR remains Python in BOTH paths: NOT native Android parity.
Run at repo root with PYTHONPATH=.cache/date93/deps after compiling Kotlin tools.
"""
import argparse
import base64
import json
from pathlib import Path
import subprocess

import cv2
import numpy as np
from deterministic_otsu import inverse_otsu
from PIL import Image

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--random-cases', type=int, default=200)
parser.add_argument('--exhaustive-ties', action='store_true')
args = parser.parse_args()
assert 0 <= args.random_cases <= 100000
base = Path('.cache/date93')
output = Path('google_drive/analysis-1.20.26-92/date-research/learned-host-prototype/kotlin-parity')
paths = {Path(e['path']) for e in json.loads((base / 'real-glyphs/glyph-candidates.json').read_text())}
paths.update((base / 'target-exported').glob('*/slot*.pgm'))
images = [(str(p), np.asarray(Image.open(p).convert('L'))) for p in sorted(paths)]
regression = json.loads(Path(__file__).with_name('otsu-regression.json').read_text())
regression_image = np.asarray(regression['pixels'], dtype=np.uint8)
assert inverse_otsu(regression_image)[0] == regression['expected_exact_threshold']
images.append(('explicit-otsu-tie-regression', regression_image))
rng = np.random.default_rng(20261213)
for i in range(args.random_cases):
    images.append((f'seeded-noise-{i}', rng.integers(0, 256, (int(rng.integers(1, 80)), int(rng.integers(1, 80))), dtype=np.uint8)))
for value in (0, 1, 127, 254, 255):
    images.append((f'uniform-{value}', np.full((25, 37), value, dtype=np.uint8)))
# Exhaustive two-level tie cases exercise earliest-threshold handling.
for i in range(0, 256, 1 if args.exhaustive_ties else 17):
    image = np.full((16, 16), i, dtype=np.uint8)
    image[:, 8:] = 255 - i
    images.append((f'two-level-{i}', image))
process = subprocess.Popen([
    str(base / 'deps/jdk4py/java-runtime/bin/java'), '-cp',
    str(base / 'kotlin-parity.jar') + ':' + str(base / 'compiler/package/lib/kotlin-stdlib.jar'),
    'ir.atieh.formocr.research.FrameParityMainKt'
], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
rows = []
try:
    for name, image in images:
        h, w = image.shape
        process.stdin.write(f'IMAGE\t{w}\t{h}\t' + base64.b64encode(image.tobytes()).decode() + '\n')
        process.stdin.flush()
        while True:
            response = process.stdout.readline().strip().split('\t')
            if response[0] == 'FRAME':
                actual = None if response[1] == 'NULL' else np.frombuffer(base64.b64decode(response[1]), np.uint8).reshape(32, 32)
                break
            assert response[0] == 'RESIZE', response
            sw, sh, rw, rh = map(int, response[1:5])
            source = np.frombuffer(base64.b64decode(response[5]), np.uint8).reshape(sh, sw)
            resized = cv2.resize(source, (rw, rh), interpolation=cv2.INTER_LINEAR)
            process.stdin.write(base64.b64encode(resized.tobytes()).decode() + '\n')
            process.stdin.flush()
        _, ink = inverse_otsu(image)
        ys, xs = np.where(ink > 0)
        expected = None
        if len(xs):
            crop = ink[min(ys):max(ys)+1, min(xs):max(xs)+1]
            ch, cw = crop.shape
            scale = 26 / max(ch, cw)
            rh, rw = max(1, round(ch * scale)), max(1, round(cw * scale))
            small = cv2.resize(crop, (rw, rh), interpolation=cv2.INTER_LINEAR)
            expected = np.zeros((32, 32), np.uint8)
            y, x = (32-rh)//2, (32-rw)//2
            expected[y:y+rh, x:x+rw] = small
        same = actual is None and expected is None or actual is not None and expected is not None and np.array_equal(actual, expected)
        assert same, f'Frame mismatch: {name}'
        rows.append(dict(id=name, identical_frame=True))
finally:
    process.stdin.close()
    process.wait(timeout=10)
assert process.returncode == 0
report = dict(scope=__doc__, threshold_algorithm='exact rational Otsu, earliest exact tie', random_cases=args.random_cases, exhaustive_ties=args.exhaustive_ties, opencv_version=cv2.__version__, passed=len(rows), cases=rows)
(output / 'frame-parity.json').write_text(json.dumps(report, indent=2))
print(f'PASS {len(rows)} pixel-exact frames; resize still Python OpenCV; NOT Android execution')
