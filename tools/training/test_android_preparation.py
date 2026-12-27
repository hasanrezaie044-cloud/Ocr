"""Shared fixtures exported by actual Kotlin CellPreparer, no model required."""
import base64,hashlib
from pathlib import Path
import numpy as np
import pytest
from android_preparation import to_model_input,PROFILE

FIXTURE=Path(__file__).resolve().parents[2]/'app/src/test/resources/android_preparation_cases.tsv'

def test_shared_android_tensors():
    assert PROFILE=='android_box_v1'
    for line in FIXTURE.read_text().splitlines():
        name,w,h,data,expected=line.split('\t')
        source=np.frombuffer(base64.b64decode(data),np.uint8).reshape(int(h),int(w)).copy()
        before=source.copy();tensor=to_model_input(source)
        actual='null' if tensor is None else hashlib.sha256(tensor.astype('>f4').tobytes()).hexdigest()
        assert actual==expected,name
        assert np.array_equal(source,before),name
        if tensor is not None:
            assert tensor.shape==(32,128)
            assert tensor.dtype==np.float32
            assert np.isfinite(tensor).all()
            assert tensor.min()>=0 and tensor.max()<=1

def test_reject_non_grayscale_or_non_byte():
    for x in [np.zeros((3,4,3),np.uint8),np.zeros((3,4),np.float32),np.zeros((0,4),np.uint8)]:
        with pytest.raises(ValueError):to_model_input(x)
