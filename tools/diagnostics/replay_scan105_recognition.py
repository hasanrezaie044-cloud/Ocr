"""Private scan105 diagnostic, not a universal benchmark or full Android replay.
Uses actual Kotlin crop/CellPreparer and DateSkeleton outline, Python OpenCV
Gaussian15/C10 and ONNX CPU. Original resolution is required, never resampled.
Requires numpy, Pillow, cv2, onnxruntime, JAVA_HOME and KOTLINC.
"""
import argparse
import os
import shutil
import subprocess
from pathlib import Path
import cv2
import numpy as np
from PIL import Image

ROOT=Path(__file__).resolve().parents[2]
SRC=ROOT/'app/src/main/kotlin/ir/atieh/formocr/pipeline'
FIXTURE=Path(__file__).parent/'scan105_probe'


def main():
    ap=argparse.ArgumentParser(description=__doc__)
    ap.add_argument('--source',type=Path,required=True)
    ap.add_argument('--work',type=Path,required=True)
    ap.add_argument('--out',type=Path,required=True)
    args=ap.parse_args()
    args.work.mkdir(parents=True,exist_ok=True);args.out.mkdir(parents=True,exist_ok=True)
    code=args.work/'code';code.mkdir(exist_ok=True)
    for name in ['FormGridDetector','FormTemplate','ImageOps','RowRecovery','Model','PersianText',
                 'CellPreparer','GaussianAdaptiveThreshold','Components','PrintedRuleEvidence','DateSkeleton','Lanczos3']:
        shutil.copyfile(SRC/f'{name}.kt',code/f'{name}.kt')
    layout=(SRC/'layout/LayoutScorer.kt').read_text()
    (code/'LayoutProposal.kt').write_text('package ir.atieh.formocr.pipeline.layout\nimport kotlin.math.max\n'+layout[layout.index('data class LayoutProposal('):layout.index('class LayoutScorer private')])
    for name in ['Main.kt','Stubs.kt']:shutil.copyfile(FIXTURE/name,code/name)
    compiler=Path(os.environ['KOTLINC']).resolve()
    cp=compiler.parent.parent/'lib/kotlinx-coroutines-core-jvm.jar'
    jar=args.work/'probe.jar'
    subprocess.run([str(compiler),*[str(p) for p in code.glob('*.kt')],'-cp',str(cp),'-include-runtime','-d',str(jar)],check=True)
    im=Image.open(args.source).convert('L')
    if im.size!=(1977,2692):raise ValueError('Frozen scan105 geometry only applies to the 1977x2692 original')
    original=args.work/'original.png';binary=args.work/'binary.png';im.save(original)
    Image.fromarray(cv2.adaptiveThreshold(np.asarray(im),255,cv2.ADAPTIVE_THRESH_GAUSSIAN_C,cv2.THRESH_BINARY,15,10)).save(binary)
    tensors=args.work/'tensors';tensors.mkdir(exist_ok=True)
    process=subprocess.run([str(Path(os.environ['JAVA_HOME'])/'bin/java'),'-Xmx1200m','-cp',str(jar)+os.pathsep+str(cp),
                           'ir.atieh.formocr.pipeline.MainKt',str(tensors),str(original),str(binary)],check=True,capture_output=True,text=True)
    (args.out/'outline.log').write_text(process.stdout)
    subprocess.run([os.sys.executable,str(FIXTURE/'score.py'),'--work',str(args.work),'--out',str(args.out)],cwd=ROOT,check=True)


if __name__=='__main__':main()
