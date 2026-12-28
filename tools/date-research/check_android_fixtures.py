"""Validate frozen Android test assets on HOST; does not execute Android adapter."""
import hashlib
import io
import json
from pathlib import Path
import struct

import cv2
import numpy as np
from deterministic_otsu import inverse_otsu

root = Path('app/src/androidTest/assets/date-research')
manifest = json.loads((root / 'manifest.json').read_text())
for name, expected in manifest['files'].items():
    assert hashlib.sha256((root / name).read_bytes()).hexdigest() == expected, name


def take(stream, n):
    raw = stream.read(n)
    assert len(raw) == n, 'truncated input'
    return raw


def unpack(stream, fmt):
    return struct.unpack(fmt, take(stream, struct.calcsize(fmt)))


model = io.BytesIO((root / 'research-model.d23s').read_bytes())
magic, version, nsv, dimension, gamma, bias = unpack(model, '>4i2d')
assert (magic, version, dimension) == (0x44323353, 1, 324)
coefficient = np.frombuffer(take(model, nsv * 8), '>f8')
vectors = np.frombuffer(take(model, nsv * dimension * 8), '>f8').reshape(nsv, dimension)
assert not model.read()
hog = cv2.HOGDescriptor((32, 32), (16, 16), (8, 8), (8, 8), 9)
fixture = io.BytesIO((root / 'parity.drp').read_bytes())
magic, version, count = unpack(fixture, '>3i')
assert (magic, version, count) == (0x44525031, 1, 127)
assert len(manifest['cases']) == count
for index in range(count):
    w, h = unpack(fixture, '>2i')
    image = np.frombuffer(take(fixture, w*h), np.uint8).reshape(h, w)
    assert hashlib.sha256(image.tobytes()).hexdigest() == manifest['cases'][index]['source_sha256']
    has_ink, = unpack(fixture, '>?')
    _, ink = inverse_otsu(image)
    ys, xs = np.where(ink > 0)
    assert has_ink == bool(len(xs))
    if not has_ink:
        continue
    frame = np.frombuffer(take(fixture, 1024), np.uint8).reshape(32, 32)
    expected_features = np.frombuffer(take(fixture, 324*4), '>f4')
    expected_margin, = unpack(fixture, '>d')
    crop = ink[min(ys):max(ys)+1, min(xs):max(xs)+1]
    ch, cw = crop.shape
    scale = 26/max(ch, cw)
    rh, rw = max(1, round(ch*scale)), max(1, round(cw*scale))
    resized = cv2.resize(crop, (rw, rh), interpolation=cv2.INTER_LINEAR)
    actual = np.zeros((32, 32), np.uint8)
    y, x = (32-rh)//2, (32-rw)//2
    actual[y:y+rh, x:x+rw] = resized
    assert np.array_equal(frame, actual), ('frame', index)
    feature = hog.compute(actual).ravel()
    assert np.array_equal(feature, expected_features), ('HOG', index)
    margin = float(np.exp(-gamma*((vectors-feature)**2).sum(axis=1)) @ coefficient + bias)
    assert abs(margin-expected_margin) < 1e-10, ('margin', index)
assert not fixture.read(), 'trailing fixture bytes'
print(f'PASS {count} frozen assets, hashes, frames, HOG and margins on Python HOST; NOT Android')
