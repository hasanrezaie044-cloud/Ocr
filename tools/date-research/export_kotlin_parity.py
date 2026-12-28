"""Export research-only D23S numeric model and HOG/SVM parity vectors.
Run at repository root with PYTHONPATH=.cache/date93/deps.
Not a trainer or Android deployment. Inputs originate in inspected research data.
"""
import hashlib
import json
from pathlib import Path
import struct
import sys

import numpy as np

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / '.cache/date93/deps'))
source = ROOT / '.cache/date93/real-glyphs/train_binary_probe.py'
# Reuse the exact original, fixed feature function, without running training.
namespace = {}
exec(source.read_text().split('train=[e for e in entries')[0], namespace)
features = namespace['features']
base = ROOT / '.cache/date93/real-glyphs'
params = np.load(base / 'all39-svm.npz', allow_pickle=False)
assert params['classes'].tolist() == [2, 3]
vectors = params['support_vectors']
coefficients = params['dual_coef'][0]
gamma, bias = float(params['gamma']), float(params['intercept'][0])
assert vectors.shape == (len(coefficients), 324)
out = ROOT / 'google_drive/analysis-1.20.26-92/date-research/learned-host-prototype/kotlin-parity'
out.mkdir(exist_ok=True)
with (out / 'research-model.d23s').open('wb') as f:
    f.write(struct.pack('>4i2d', 0x44323353, 1, len(vectors), 324, gamma, bias))
    f.write(coefficients.astype('>f8').tobytes())
    f.write(vectors.astype('>f8').tobytes())
paths = {Path(e['path']) for e in json.loads((base / 'glyph-candidates.json').read_text())}
paths.update((ROOT / '.cache/date93/target-exported').glob('*/slot*.pgm'))
rows = []
with (out / 'parity-vectors.tsv').open('w') as f:
    for path in sorted(paths):
        feature = features(path)
        margin = float(np.exp(-gamma * ((vectors - feature) ** 2).sum(axis=1)) @ coefficients + bias)
        name = '/'.join(path.parts[-2:])
        f.write(name + '\t' + repr(margin) + '\t' + ','.join(map(str, feature.tolist())) + '\n')
        rows.append(dict(id=name, input_sha256=hashlib.sha256(path.read_bytes()).hexdigest()))
(out / 'manifest.json').write_text(json.dumps(dict(
    scope='Inference parity on identical Python/OpenCV features, NOT image/preprocessing parity',
    feature_count=324, support_vector_count=len(vectors),
    model_sha256=hashlib.sha256((out / 'research-model.d23s').read_bytes()).hexdigest(),
    vectors=rows), indent=2))
print(out, len(rows), 'feature vectors')
