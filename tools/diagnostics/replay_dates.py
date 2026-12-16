"""Replay actual Kotlin DateSkeleton with bundled ONNX and host Tesseract 5.
Requires Pillow, numpy, onnxruntime, tesserocr, JAVA_HOME and KOTLINC.
This is NOT Android JNI, not the complete OCR pipeline, and not a held-out test.
Inputs and transcripts remain private in --work/--out. No image resizing.
Example: --source /private/scan.jpg --work .cache/dates --out google_drive/dates
Use --revision <commit> to replay the unchanged Kotlin implementation at a commit.
"""
import argparse,json,os,subprocess
from pathlib import Path
from PIL import Image
ROOT=Path(__file__).resolve().parents[2]
SRC=Path('app/src/main/kotlin/ir/atieh/formocr/pipeline')
FIXTURE=Path(__file__).parent/'date_probe'
def main():
 p=argparse.ArgumentParser(description=__doc__)
 p.add_argument('--source',type=Path,action='append',required=True)
 p.add_argument('--work',type=Path,required=True);p.add_argument('--out',type=Path,required=True)
 p.add_argument('--revision');args=p.parse_args()
 code=args.work/'code';code.mkdir(parents=True,exist_ok=True);args.out.mkdir(parents=True,exist_ok=True)
 def source(path):
  return subprocess.check_output(['git','show',f'{args.revision}:{path}'],cwd=ROOT,text=True) if args.revision else (ROOT/path).read_text()
 for name in ['FormGridDetector','FormTemplate','ImageOps','RowRecovery','Model','PersianText','CellPreparer','GaussianAdaptiveThreshold','Components','PrintedRuleEvidence','DateSkeleton','Lanczos3','WholeCellDateFallback']:
  (code/f'{name}.kt').write_text(source(SRC/f'{name}.kt'))
 layout=source(SRC/'layout/LayoutScorer.kt')
 (code/'LayoutProposal.kt').write_text('package ir.atieh.formocr.pipeline.layout\nimport kotlin.math.max\n'+layout[layout.index('data class LayoutProposal('):layout.index('class LayoutScorer private')])
 for name in ['Main.kt','Stubs.kt']:(code/name).write_text((FIXTURE/name).read_text())
 compiler=Path(os.environ['KOTLINC']).resolve();cp=compiler.parent.parent/'lib/kotlinx-coroutines-core-jvm.jar'
 jar=(args.work/'probe.jar').resolve()
 subprocess.run([str(compiler),*[str(f.resolve()) for f in code.glob('*.kt')],'-cp',str(cp),'-include-runtime','-d',str(jar)],check=True)
 images=[];mapping={}
 for i,src in enumerate(args.source):
  out=args.work/f'source{i}.png';im=Image.open(src).convert('L');im.save(out)
  images.append(str(out.resolve()));mapping[out.name]={'source':str(src),'size':im.size}
 (args.out/'inputs.json').write_text(json.dumps(mapping,ensure_ascii=False,indent=2))
 env=os.environ|{'PROBE_PYTHON':os.sys.executable}
 with (args.out/'dates.log').open('w') as log:
  subprocess.run([str(Path(os.environ['JAVA_HOME'])/'bin/java'),'-Dfile.encoding=UTF-8','-Xmx1400m','-cp',str(jar)+os.pathsep+str(cp),'ir.atieh.formocr.pipeline.MainKt',*images],env=env,cwd=ROOT,stdout=log,check=True)
if __name__=='__main__':main()
