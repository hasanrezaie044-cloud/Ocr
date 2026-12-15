"""Replay real Kotlin grid detection on scan86 export and fixed reference controls.
Native OpenCV retries, page locating, deskew and OCR are NOT replayed here.
Median pitch variant is cache-only, not a production patch.
"""
import hashlib,json,os,shutil,subprocess
from pathlib import Path
import cv2
ROOT=Path(__file__).resolve().parents[2]
SRC=ROOT/'app/src/main/kotlin/ir/atieh/formocr/pipeline'
OUT=ROOT/'.cache/scan86-replay'
REPORT=ROOT/'reports/scan86-grid'


def compile_probe(mode):
    out=OUT/mode;out.mkdir(parents=True,exist_ok=True)
    for name in ['FormGridDetector','FormTemplate','ImageOps','RowRecovery','Model','PersianText','CellPreparer','GaussianAdaptiveThreshold','Components']:
        shutil.copyfile(SRC/f'{name}.kt',out/f'{name}.kt')
    if mode=='median_diagnostic':
        p=out/'FormGridDetector.kt';s=p.read_text()
        old='val scale = FormTemplate.WIDTH_PER_PITCH * pitch / FormTemplate.TOTAL_UNITS'
        assert s.count(old)==1
        s=s.replace(old,'val fitGaps = mergedTops.zipWithNext { a,b -> b-a }.sorted()\n        val fitPitch = fitGaps[fitGaps.size/2].toDouble()\n        val scale = FormTemplate.WIDTH_PER_PITCH * fitPitch / FormTemplate.TOTAL_UNITS')
        p.write_text(s)
    text=(SRC/'layout/LayoutScorer.kt').read_text()
    (out/'LayoutProposal.kt').write_text('package ir.atieh.formocr.pipeline.layout\nimport kotlin.math.max\n'+text[text.index('data class LayoutProposal('):text.index('class LayoutScorer private')])
    (out/'Stubs.kt').write_text('''package ir.atieh.formocr.pipeline
object AppLog { fun add(s:String,t:Throwable?=null) { println(s) } }
object DigitRecognizer { const val INPUT_H=32;const val INPUT_W=128 }
object OpenCvGridThresholds { fun each(page:Gray,consume:(String,Gray)->Unit) {} }
''')
    (out/'Main.kt').write_text('''package ir.atieh.formocr.pipeline
fun main(args:Array<String>) { for(path in args) {
 val im=javax.imageio.ImageIO.read(java.io.File(path));val g=Gray.of(im.width,im.height)
 for(y in 0 until g.h) for(x in 0 until g.w) g[x,y]=im.raster.getSample(x,y,0)
 val grid=FormGridDetector().detect(g)
 println("RESULT|$path|${g.w}|${g.h}|${grid?.rows}|${grid?.columns?.size}|${grid?.templateMatched}|${grid?.columnBounds?.joinToString()}|${grid?.rowTops?.joinToString()}")
} }
''')
    with (out/'compile.log').open('w') as log:
        subprocess.run([os.environ['KOTLINC'],*[str(p) for p in out.glob('*.kt')],'-include-runtime','-d',str(out/'probe.jar')],check=True,stdout=log,stderr=log)
    return out/'probe.jar'


def main():
    OUT.mkdir(exist_ok=True);REPORT.mkdir(parents=True,exist_ok=True)
    src=Path('/tmp/arena-coding-uploads/scan_2026-12-15_18-56-30_86_bw.jpg')
    sources=[src]+sorted(p for p in (ROOT/'samples').glob('*.jpg') if p.name.startswith(('CamScanner','SnapScanner')))
    assert len(sources)==5
    fixtures=[];manifest=[]
    for i,p in enumerate(sources):
        image=cv2.imread(str(p),0);h,w=image.shape
        if w>1600:image=cv2.resize(image,(1600,round(h*1600/w)),interpolation=cv2.INTER_AREA)
        path=OUT/f'page{i}.png';cv2.imwrite(str(path),image);fixtures.append(path)
        manifest.append(dict(key=f'page{i}',source=p.name,sha256=hashlib.sha256(p.read_bytes()).hexdigest(),original_size=[w,h],replay_size=[image.shape[1],image.shape[0]]))
    results=[]
    for mode in ['runtime','median_diagnostic']:
        jar=compile_probe(mode)
        output=subprocess.run([str(Path(os.environ['JAVA_HOME'])/'bin/java'),'-Xmx1200m','-jar',str(jar),*map(str,fixtures)],check=True,capture_output=True,text=True).stdout
        (OUT/f'{mode}.log').write_text(output)
        for line in output.splitlines():
            if not line.startswith('RESULT|'):continue
            _,path,w,h,rows,cols,matched,xs,ys=line.split('|')
            result=dict(mode=mode,key=Path(path).stem,width=int(w),height=int(h),rows=None if rows=='null' else int(rows),columns=None if cols=='null' else int(cols),template_matched=matched=='true',column_bounds=[] if xs=='null' else [int(x) for x in xs.split(',')],row_tops=[] if ys=='null' else [int(y) for y in ys.split(',')])
            results.append(result)
            if result['key']=='page0':
                image=cv2.cvtColor(cv2.imread(path,0),cv2.COLOR_GRAY2BGR)
                for x in result['column_bounds']:cv2.line(image,(x,0),(x,image.shape[0]-1),(0,0,255),1)
                for y in result['row_tops']:cv2.line(image,(0,y),(image.shape[1]-1,y),(0,150,0),1)
                cv2.imwrite(str(REPORT/f'{mode}-overlay.jpg'),image)
    (REPORT/'replay.json').write_text(json.dumps(dict(manifest=manifest,results=results,detector_sha256=hashlib.sha256((SRC/'FormGridDetector.kt').read_bytes()).hexdigest(),scope='Real Kotlin detect only; no native retries, layout assistance, camera, border padding, extraction or OCR. Median mode cache only. Export is not exact captured OCR input.'),indent=2))
    print(json.dumps(results,indent=2))
if __name__=='__main__':main()
