"""Generate TEST-ONLY Android parity fixtures from the fixed inspected research data.
Run at repo root: PYTHONPATH=.cache/date93/deps python tools/date-research/export_android_parity.py
No training, no production assets, no threshold selection. Requires cached fixtures.
"""
import hashlib
import json
from pathlib import Path
import shutil
import struct

import cv2
import numpy as np
from deterministic_otsu import inverse_otsu
from PIL import Image

base = Path('.cache/date93')
parity = Path('google_drive/analysis-1.20.26-92/date-research/learned-host-prototype/kotlin-parity')
output = Path('app/src/androidTest/assets/date-research')
output.mkdir(parents=True, exist_ok=True)
paths = {Path(e['path']) for e in json.loads((base / 'real-glyphs/glyph-candidates.json').read_text())}
paths.update((base / 'target-exported').glob('*/slot*.pgm'))
images = [(str(p), np.asarray(Image.open(p).convert('L'))) for p in sorted(paths)]
regression = json.loads(Path(__file__).with_name('otsu-regression.json').read_text())
regression_image = np.asarray(regression['pixels'], dtype=np.uint8)
assert inverse_otsu(regression_image)[0] == regression['expected_exact_threshold']
images.append(('explicit-otsu-tie-regression', regression_image))
for level in (0, 1, 127, 254, 255):
    images.append((f'uniform-{level}', np.full((25, 37), level, np.uint8)))
for level in range(0, 256, 17):
    image = np.full((16, 16), level, np.uint8)
    image[:, 8:] = 255 - level
    images.append((f'two-level-{level}', image))
params = np.load(base / 'real-glyphs/all39-svm.npz', allow_pickle=False)
hog = cv2.HOGDescriptor((32, 32), (16, 16), (8, 8), (8, 8), 9)
rows = []
with (output / 'parity.drp').open('wb') as f:
    f.write(struct.pack('>3i', 0x44525031, 1, len(images)))
    for name, image in images:
        h, w = image.shape
        f.write(struct.pack('>2i', w, h))
        f.write(image.tobytes())
        _, ink = inverse_otsu(image)
        ys, xs = np.where(ink > 0)
        f.write(struct.pack('>?', bool(len(xs))))
        if len(xs):
            crop = ink[min(ys):max(ys)+1, min(xs):max(xs)+1]
            ch, cw = crop.shape
            scale = 26 / max(ch, cw)
            rh, rw = max(1, round(ch * scale)), max(1, round(cw * scale))
            small = cv2.resize(crop, (rw, rh), interpolation=cv2.INTER_LINEAR)
            frame = np.zeros((32, 32), np.uint8)
            y, x = (32-rh)//2, (32-rw)//2
            frame[y:y+rh, x:x+rw] = small
            feature = hog.compute(frame).ravel()
            distance = ((params['support_vectors'] - feature) ** 2).sum(axis=1)
            margin = float(np.exp(-float(params['gamma']) * distance) @ params['dual_coef'][0] + params['intercept'][0])
            f.write(frame.tobytes())
            f.write(feature.astype('>f4').tobytes())
            f.write(struct.pack('>d', margin))
        rows.append(dict(id='/'.join(Path(name).parts[-2:]), source_sha256=hashlib.sha256(image.tobytes()).hexdigest(), has_ink=bool(len(xs))))
shutil.copyfile(parity / 'research-model.d23s', output / 'research-model.d23s')
manifest = dict(scope='Test-only numerical parity, NOT recognition accuracy; includes closed-set non-digit inputs',
                opencv_version=cv2.__version__, threshold_algorithm='exact rational Otsu, earliest exact tie', real_glyph_count=len(paths), cases=rows,
                files={p.name: hashlib.sha256(p.read_bytes()).hexdigest() for p in sorted(output.glob('*')) if p.name != 'manifest.json'})
(output / 'manifest.json').write_text(json.dumps(manifest, indent=2))
print('Exported', len(rows), 'test cases to', output)
