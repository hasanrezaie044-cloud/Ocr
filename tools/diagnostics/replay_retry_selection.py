"""Fixed-JPEG geometry comparison, not a full Android/camera or OCR replay.
Uses Python OpenCV to recreate native threshold masks and real Kotlin detector.
Requires JAVA_HOME, KOTLINC, cv2. Generated images/JARs remain in .cache.
"""
import json, os, shutil, subprocess, sys
from pathlib import Path
import cv2

ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(Path(__file__).resolve().parent))
import replay_scan86_grid as helper
OUT=ROOT/'.cache/retry-selection'
REPORT=ROOT/'reports/scan96-97-fix'


def masks(path):
    gray=cv2.imread(str(path),0)
    if gray is None: raise ValueError(path)
    folder=OUT/path.stem
    folder.mkdir(parents=True,exist_ok=True)
    cv2.imwrite(str(folder/'page.png'),gray)
    for i,c in enumerate([10,15,5,None]):
        if c is None: _,mask=cv2.threshold(gray,0,255,cv2.THRESH_BINARY_INV|cv2.THRESH_OTSU)
        else: mask=cv2.adaptiveThreshold(gray,255,cv2.ADAPTIVE_THRESH_GAUSSIAN_C,cv2.THRESH_BINARY_INV,15,c)
        cleaned=cv2.bitwise_or(cv2.morphologyEx(mask,cv2.MORPH_OPEN,cv2.getStructuringElement(cv2.MORPH_RECT,(50,1))),
                              cv2.morphologyEx(mask,cv2.MORPH_OPEN,cv2.getStructuringElement(cv2.MORPH_RECT,(1,20))))
        cv2.imwrite(str(folder/f'mask{i}.png'),cleaned)
    # Otsu mask remains the base for the final Hough pass, as on Android.
    import numpy as np
    edges=cv2.Canny(gray,50,150)
    lines=cv2.HoughLinesP(edges,1,np.pi/1800,40,minLineLength=gray.shape[1]*.30,maxLineGap=gray.shape[1]*.03)
    ys=[]
    if lines is not None:
        for x1,y1,x2,y2 in sorted(lines.reshape(-1,4),key=lambda l:(int(l[1])+int(l[3]))/2):
            if abs(int(y2)-int(y1))>abs(int(x2)-int(x1))*.025: continue
            y=int((int(y1)+int(y2))/2)
            if any(abs(y-a)<=5 for a in ys): continue
            ys.append(y)
            cv2.line(mask,(int(x1),int(y1)),(int(x2),int(y2)),255,2)
    cv2.imwrite(str(folder/'mask4.png'),mask)
    return folder/'page.png'


def compile_mode(mode):
    helper.OUT=OUT/'kotlin'
    original=subprocess.run
    def intercepted(args,**kwargs):
        if str(args[0])==os.environ['KOTLINC']:
            target=helper.OUT/mode
            if mode=='before':
                (target/'FormGridDetector.kt').write_bytes(original(['git','show','2182f36:app/src/main/kotlin/ir/atieh/formocr/pipeline/FormGridDetector.kt'],check=True,capture_output=True).stdout)
            shutil.copyfile(helper.SRC/'PrintedRuleEvidence.kt',target/'PrintedRuleEvidence.kt')
            (target/'Cancellation.kt').write_text('package kotlinx.coroutines\ntypealias CancellationException = java.util.concurrent.CancellationException\n')
            (target/'Stubs.kt').write_text('''package ir.atieh.formocr.pipeline
object AppLog { fun add(s:String,t:Throwable?=null) { println(s) } }
object DigitRecognizer { const val INPUT_H=32; const val INPUT_W=128 }
fun readGray(path:String):Gray {
 val im=javax.imageio.ImageIO.read(java.io.File(path)); val g=Gray.of(im.width,im.height)
 for(y in 0 until g.h) for(x in 0 until g.w) g[x,y]=im.raster.getSample(x,y,0)
 return g
}
object OpenCvGridThresholds {
 var folder=""
 fun each(page:Gray,consume:(String,Gray)->Unit) {
  for(i in 0..4) consume("recreated-$i",readGray("$folder/mask$i.png"))
 }
}
''')
            recover='FormGridDetector.recoverLastDataRow(grid,0'+(',g)' if mode=='after' else ')')
            (target/'Main.kt').write_text('''package ir.atieh.formocr.pipeline
fun main(args:Array<String>) { for(path in args) {
 val g=readGray(path);OpenCvGridThresholds.folder=java.io.File(path).parent
 val grid=FormGridDetector().detectForRecognition(g)
 val repaired=if(grid!=null) RECOVER else null
 println("RESULT|$path|${grid?.rows}|${grid?.ruleHits}|${grid?.templateMatched}|${repaired?.rows}|${grid?.columnBounds?.joinToString()}|${grid?.rowTops?.joinToString()}")
} }
'''.replace('RECOVER',recover))
            args=[args[0],*map(str,target.glob('*.kt')),'-include-runtime','-d',str(target/'probe.jar')]
        return original(args,**kwargs)
    subprocess.run=intercepted
    try: return helper.compile_probe(mode)
    finally: subprocess.run=original


def main():
    REPORT.mkdir(parents=True,exist_ok=True)
    paths=[Path(p) for p in sys.argv[1:]] or [Path('/tmp/arena-coding-uploads')/f'scan_{n}.jpg' for n in (96,97)]
    inputs=[masks(path) for path in paths]
    results=[]
    for mode in ('before','after'):
        jar=compile_mode(mode)
        output=subprocess.run([str(Path(os.environ['JAVA_HOME'])/'bin/java'),'-Xmx1200m','-jar',str(jar),*map(str,inputs)],capture_output=True,text=True,check=True).stdout
        (REPORT/f'{mode}.log').write_text(output)
        for line in output.splitlines():
            if line.startswith('RESULT|'):
                _,path,rows,hits,matched,recovered,xs,ys=line.split('|')
                results.append(dict(mode=mode,input=Path(path).parent.name,rows=rows,rule_hits=hits,matched=matched,after_last_row_recovery=recovered,column_bounds=xs,row_tops=ys))
    (REPORT/'comparison.json').write_text(json.dumps(results,indent=2)+'\n')
    print(json.dumps(results,indent=2))

if __name__=='__main__': main()
