"""Evaluation only. Compile verbatim production CellPreparer input functions on JVM.
Needs JAVA_HOME and KOTLINC env vars, Pillow/OpenCV/NumPy/ONNX Runtime.
Uses minimal Gray/dimension shims, not an Android engine or extraction replay.
"""
import csv
import hashlib
import io
import json
import os
from pathlib import Path
import struct
import subprocess
import zipfile
import cv2
import numpy as np
from PIL import Image
import onnxruntime as ort
from audit_scan_cells import decode

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT/'.cache/exact-preparer'


def remove_crop_rules(crop):
    # Fixed geometry-only rule: long dark runs in narrow outer edge bands.
    # All decisions are on ORIGINAL pixels, no label/prediction selection.
    h,w = crop.shape
    ink = crop < 128
    mask = np.zeros_like(ink)
    for axis in (0,1):
        a = ink if axis == 0 else ink.T
        m = mask if axis == 0 else mask.T
        n,length = a.shape
        for y in range(n):
            if not (y < .16*n or y > .84*n):
                continue
            start = 0
            while start < length:
                if not a[y,start]:
                    start += 1
                    continue
                end = start
                while end < length and a[y,end]:
                    end += 1
                if end-start >= (.60 if axis == 0 else .72)*length:
                    m[y,start:end] = True
                start = end
    out = crop.copy()
    out[mask] = 255
    return out, int(mask.sum())


def build():
    OUT.mkdir(parents=True,exist_ok=True)
    source = (ROOT/'app/src/main/kotlin/ir/atieh/formocr/pipeline/CellPreparer.kt').read_text()
    # All functions from toModelInput through stripBorderRules copied VERBATIM.
    prefix = source[:source.index('    /**\n     * Rule stripper for the blank-cell verdict.')]
    shim = '''
class Gray(val w: Int, val h: Int, val data: ByteArray)
object DigitRecognizer { const val INPUT_H=32; const val INPUT_W=128 }
fun main(args: Array<String>) {
    val input=java.io.DataInputStream(java.io.FileInputStream(args[0]))
    val output=java.io.DataOutputStream(java.io.FileOutputStream(args[1]))
    input.use { stream -> output.use { dest ->
        repeat(stream.readInt()) {
            val w=stream.readInt(); val h=stream.readInt()
            val pixels=ByteArray(w*h); stream.readFully(pixels)
            val tensor=CellPreparer.toModelInput(Gray(w,h,pixels))
            dest.writeInt(tensor?.size ?: 0)
            tensor?.forEach { dest.writeFloat(it) }
        }
    } }
}
'''
    path=OUT/'Probe.kt';path.write_text(prefix+'}\n'+shim)
    subprocess.run([os.environ['KOTLINC'],str(path),'-include-runtime','-d',str(OUT/'probe.jar')],check=True)
    return hashlib.sha256(source.encode()).hexdigest()


def main():
    source_hash=build()
    fixtures=[]
    archive=ROOT/'google_drive/FormOCR_numeric_trace (1).zip'
    with zipfile.ZipFile(archive) as z:
        for i in range(1,17):
            m=json.loads(z.read(f'cell_{i}.json'))
            fixtures.append((f'trace_{i}', np.array(Image.open(io.BytesIO(z.read(f'cell_{i}_prepared_crop.png'))).convert('L')),z.read(f'cell_{i}_tensor.f32be'),m['raw_model']))
    for path in sorted((ROOT/'.cache/cell-audit').glob('r*_crop.png')):
        fixtures.append((path.stem,np.array(Image.open(path).convert('L')),None,''))
    assert len(fixtures)==28, 'Expected 16 actual Android crops and 12 earlier independent reference crops'
    with (OUT/'input.bin').open('wb') as f:
        f.write(struct.pack('>i',len(fixtures)*2))
        for name,crop,_,_ in fixtures:
            cleaned,_=remove_crop_rules(crop)
            for image in (crop,cleaned):
                f.write(struct.pack('>ii',image.shape[1],image.shape[0]));f.write(image.tobytes())
    subprocess.run([str(Path(os.environ['JAVA_HOME'])/'bin/java'),'-jar',str(OUT/'probe.jar'),str(OUT/'input.bin'),str(OUT/'output.bin')],check=True)
    model=ROOT/'app/src/main/assets/models/digits_crnn.onnx'
    session=ort.InferenceSession(str(model),providers=['CPUExecutionProvider'])
    def predict(data):
        if not data:return ''
        tensor=np.frombuffer(data,dtype='>f4').astype(np.float32).reshape(1,1,32,128)
        return decode(session.run(None,{session.get_inputs()[0].name:tensor})[0][0])
    rows=[]
    with (OUT/'output.bin').open('rb') as f:
        for name,crop,recorded,raw in fixtures:
            a=f.read(4*struct.unpack('>i',f.read(4))[0]);b=f.read(4*struct.unpack('>i',f.read(4))[0])
            if recorded is not None:
                assert a==recorded, f'Bitwise Android mismatch: {name}'
            cleaned,n=remove_crop_rules(crop)
            cv2.imwrite(str(OUT/f'{name}_cleaned.png'),cleaned)
            rows.append(dict(fixture=name,removed_pixels=n,original=predict(a),crop_rules_removed=predict(b),android_bitwise_match='yes' if recorded is not None else 'no Android tensor available'))
    report=ROOT/'reports/numeric-trace-audit/pre-tensor.csv'
    with report.open('w') as f:
        writer=csv.DictWriter(f,fieldnames=list(rows[0]));writer.writeheader();writer.writerows(rows)
    print('Production CellPreparer SHA256:',source_hash)
    print(*rows,sep='\n')


if __name__=='__main__':main()
