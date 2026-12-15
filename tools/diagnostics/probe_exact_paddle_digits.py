"""Offline existing Paddle model with verbatim Kotlin mask/resize/input preparation.
No production routing changes; not full TextReader/CellUpscaler/Android execution.
"""
import csv
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import numpy as np
import onnxruntime as ort
ROOT=Path(__file__).resolve().parents[2]
SRC=ROOT/'app/src/main/kotlin/ir/atieh/formocr/pipeline'
sys.path.insert(0,str(ROOT/'tools/training'))
from evaluate_paddle_text import CHARS, MODEL, reverse_arabic
from probe_existing_text_on_digits import canonical_numeric
OUT=ROOT/'.cache/exact-paddle-digits'


def kotlin_function(source, signature):
    start=source.index(signature);brace=source.index('{',start);depth=1;i=brace+1
    # Used only on the simple brace-balanced production functions listed below.
    while depth:
        if source[i]=='{':depth+=1
        elif source[i]=='}':depth-=1
        i+=1
    return source[start:i]


def compile_probe():
    OUT.mkdir(parents=True,exist_ok=True)
    ops=(SRC/'ImageOps.kt').read_text();paddle=(SRC/'PaddleTextRecognizer.kt').read_text()
    gray=ops[ops.index('class Gray('):ops.index('object ImageOps')]
    functions='\n'.join(kotlin_function(ops,'    fun '+name+'(') for name in ['otsu','cropResize'])
    mask=kotlin_function(paddle,'    internal fun maskBorderRules(')
    reverse=kotlin_function(paddle,'    internal fun reverseArabic(')
    start=paddle.index('            val prepared = maskBorderRules(cell)')
    end=paddle.index('            OnnxTensor.createTensor',start)
    preparation=paddle[start:end]
    source='''package ir.atieh.formocr.pipeline
import kotlin.math.*
'''+gray+'object ImageOps {\n'+functions+'\n}\nobject PaddleProbe {\n'+mask+'\n'+reverse+'''\n fun input(cell:Gray):FloatArray {
'''+preparation+'''return pixels
 }
}
fun main(args:Array<String>) {
 java.io.File(args[0]).forEachLine { stem ->
  val im=javax.imageio.ImageIO.read(java.io.File(stem+".png"))
  val gray=Gray.of(im.width,im.height)
  for(y in 0 until im.height) for(x in 0 until im.width) gray[x,y]=im.raster.getSample(x,y,0)
  val tensor=PaddleProbe.input(gray)
  java.io.DataOutputStream(java.io.FileOutputStream(stem+".paddle-f32")).use { f -> tensor.forEach { f.writeFloat(it) } }
 }
}
'''
    path=OUT/'PaddleProbe.kt';path.write_text(source)
    subprocess.run([os.environ['KOTLINC'],str(path),'-include-runtime','-d',str(OUT/'paddle.jar')],check=True)


def decode(frames):
    previous=-1;parts=[];scores=[]
    assert frames.shape[1]==len(CHARS)
    for frame in frames:
        best=int(np.argmax(frame))
        if best and best!=previous:
            parts.append(CHARS[best]);scores.append(float(frame[best]))
        previous=best
    # Existing helper implements same numeric ASCII-run behavior as Kotlin.
    return reverse_arabic(''.join(parts)),sum(scores)/len(scores) if scores else 0.


def main():
    compile_probe()
    baseline=list(csv.DictReader((ROOT/'reports/preprocessing-parity/fresh/existing-text-model.csv').open()))
    stems=[]
    for r in baseline:
        if r['group']=='fresh_latin':
            stem=ROOT/f".cache/fresh-page-verification/reader/{r['page']}_{r['row']}_{r['column']}_runtime"
        else:
            key=f"{r['page']}_{r['row']}_{r['column']}"+('_0_0' if r['page']=='scan85' else '')
            stem=ROOT/f'.cache/preprocessing-parity/reader/{key}_runtime'
        stems.append(stem)
    (OUT/'input.txt').write_text(''.join(str(p)+'\n' for p in stems))
    subprocess.run([str(Path(os.environ['JAVA_HOME'])/'bin/java'),'-jar',str(OUT/'paddle.jar'),str(OUT/'input.txt')],check=True)
    opts=ort.SessionOptions();opts.intra_op_num_threads=2;opts.inter_op_num_threads=1
    session=ort.InferenceSession(str(MODEL),opts,providers=['CPUExecutionProvider'])
    rows=[]
    for r,stem in zip(baseline,stems):
        tensor=np.frombuffer(Path(str(stem)+'.paddle-f32').read_bytes(),dtype='>f4').astype(np.float32).reshape(1,3,48,320)
        assert np.isfinite(tensor).all() and tensor.min()>=-1 and tensor.max()<=1
        frames=session.run(None,{session.get_inputs()[0].name:tensor})[0][0]
        raw,confidence=decode(frames);normalized=canonical_numeric(raw)
        rows.append(dict(group=r['group'],page=r['page'],row=r['row'],column=r['column'],expected=r['expected'],digit_model_correct=r['digit_model_correct'],smoke_raw=r['text_model_raw'],smoke_correct=r['text_model_correct'],kotlin_prep_raw=raw,kotlin_prep_numeric=normalized,kotlin_prep_confidence=confidence,kotlin_prep_correct=normalized==r['expected']))
    summary={}
    for group in ['fresh_latin','previous_persian']:
        selected=[r for r in rows if r['group']==group]
        summary[group]=dict(n=len(selected),digit_model_correct=sum(r['digit_model_correct']=='True' for r in selected),smoke_correct=sum(r['smoke_correct']=='True' for r in selected),kotlin_prep_correct=sum(r['kotlin_prep_correct'] for r in selected),improved_vs_smoke=sum(r['smoke_correct']=='False' and r['kotlin_prep_correct'] for r in selected),regressed_vs_smoke=sum(r['smoke_correct']=='True' and not r['kotlin_prep_correct'] for r in selected))
    report=ROOT/'reports/preprocessing-parity/fresh'
    with (report/'exact-paddle.csv').open('w') as f:
        writer=csv.DictWriter(f,fieldnames=list(rows[0]));writer.writeheader();writer.writerows(rows)
    hashes={str(p.relative_to(ROOT)):hashlib.sha256(p.read_bytes()).hexdigest() for p in [SRC/'ImageOps.kt',SRC/'PaddleTextRecognizer.kt',MODEL]}
    (report/'exact-paddle.json').write_text(json.dumps(dict(summary=summary,source_hashes=hashes,limits='Verbatim Kotlin core preparation, not bitwise-validated against device. ONNX CPU and Python greedy numeric decode. Raw whole-string metric, no Android NumericReader confidence gates or script routing.'),indent=2))
    print(json.dumps(summary,indent=2))


if __name__=='__main__':main()
