"""Persian-only fixed component ablation of ink background, bbox and resize.
No Latin-page routing, no training, no production changes.
"""
import csv
import json
import os
from pathlib import Path
import shutil
import struct
import subprocess
import cv2
import numpy as np
import onnxruntime as ort
import probe_preprocessing_parity as parity
import multipage_reader_probe as bridge
ROOT=Path(__file__).resolve().parents[2]
OUT=ROOT/'.cache/persian-components'
VARIANTS=['runtime','gaussian_only','box_cv_area','gaussian_cv_area','gaussian_cv_eval_bbox','evaluator_full']


def resize_component(d, evaluator_bbox=False):
    if d.ndim!=2 or d.size==0 or not np.isfinite(d).all() or (d<0).any():
        raise ValueError("Expected a finite nonnegative 2D ink map")
    maxv=d.max()
    if maxv<=1:return np.zeros((32,128),np.float32)
    threshold=np.float32(.28)*maxv
    mask=(d>threshold) if evaluator_bbox else (d>=max(np.float32(8),threshold))
    ys,xs=np.nonzero(mask)
    if len(xs)<(2 if evaluator_bbox else 1):return np.zeros((32,128),np.float32)
    x0,x1,y0,y1=xs.min(),xs.max()+1,ys.min(),ys.max()+1
    bw,bh=x1-x0,y1-y0
    if not evaluator_bbox and bw<2 and bh<2:return np.zeros((32,128),np.float32)
    scale=min(np.float32(100)/bw,np.float32(30)/bh)
    nw=max(1,int(np.float32(bw*scale)+np.float32(.5)))
    nh=max(1,int(np.float32(bh*scale)+np.float32(.5)))
    result=np.zeros((32,128),np.float32)
    result[(32-nh)//2:(32-nh)//2+nh,(128-nw)//2:(128-nw)//2+nw]=cv2.resize(d[y0:y1,x0:x1],(nw,nh),interpolation=cv2.INTER_AREA)
    return result/result.max() if result.max()>0 else result


def main():
    OUT.mkdir(parents=True,exist_ok=True);parity.OUT=OUT;parity.instrument_bridge()
    # Export the actual Kotlin-stripped ink BEFORE resize, separately from input override.
    path=bridge.OUT/'Main.kt';source=path.read_text()
    source=source.replace('val tensor=CellPreparer.toModelInput(gray)', '''val rawInk=ProbeInput.ink ?: CellPreparer.inkMap(gray)
    val stripped=CellPreparer.stripBorderRules(rawInk,gray.w,gray.h)
    java.io.DataOutputStream(java.io.FileOutputStream(stem+".stripped")).use { f -> stripped.forEach { f.writeFloat(it) } }
    val tensor=CellPreparer.toModelInput(gray)''')
    path.write_text(source)
    subprocess.run([os.environ['KOTLINC'],*[str(p) for p in bridge.OUT.glob('*.kt')],'-include-runtime','-d',str(bridge.OUT/'reader.jar')],check=True)
    old=list(csv.DictReader((ROOT/'reports/preprocessing-parity/results.csv').open()))
    controls={(r['page'],r['row'],r['column'],r['variant']):r for r in old}
    fixtures=[]
    for r in old:
        if r['variant']!='runtime':continue
        key=f"{r['page']}_{r['row']}_{r['column']}"+('_0_0' if r['page'] not in ['trace','reference'] else '')
        source=ROOT/f'.cache/preprocessing-parity/reader/{key}_runtime.png'
        assert source.exists(),source
        crop=cv2.imread(str(source),0)
        for variant in VARIANTS:
            stem=bridge.OUT/f'{key}_{variant}';shutil.copyfile(source,str(stem)+'.png')
            if variant.startswith('gaussian'):
                Path(str(stem)+'.ink').write_bytes(parity.gaussian_ink(crop).astype('>f4').tobytes())
            if variant=='evaluator_full':
                tensor=parity.legacy.to_model_input(crop)
                if tensor is None:tensor=np.zeros((32,128),np.float32)
                Path(str(stem)+'.tensor').write_bytes(tensor.astype('>f4').tobytes())
            fixtures.append(dict(stem=str(stem),page=r['page'],row=r['row'],column=r['column'],expected=r['expected'],variant=variant,height=crop.shape[0],width=crop.shape[1]))
    assert len(fixtures)==334*6
    (bridge.OUT/'input.tsv').write_text(''.join(f"{r['stem']}\t{r['column']}\n" for r in fixtures));bridge.run('prepare')
    for r in fixtures:
        if r['variant'] not in ['box_cv_area','gaussian_cv_area','gaussian_cv_eval_bbox']:continue
        d=np.frombuffer(Path(r['stem']+'.stripped').read_bytes(),dtype='>f4').astype(np.float32).reshape(r['height'],r['width'])
        tensor=resize_component(d,evaluator_bbox=r['variant']=='gaussian_cv_eval_bbox')
        Path(r['stem']+'.tensor').write_bytes(tensor.astype('>f4').tobytes())
    bridge.run('prepare')
    model=ROOT/'app/src/main/assets/models/digits_crnn.onnx'
    session=ort.InferenceSession(str(model),providers=['CPUExecutionProvider'])
    for r in fixtures:
        data=Path(r['stem']+'.f32').read_bytes()
        if not data:continue
        tensor=np.frombuffer(data,dtype='>f4').astype(np.float32).reshape(1,1,32,128)
        logits=session.run(None,{session.get_inputs()[0].name:tensor})[0][0].astype('>f4')
        Path(r['stem']+'.logits').write_bytes(struct.pack('>ii',*logits.shape)+logits.tobytes())
    bridge.run('read');predictions={}
    for line in (bridge.OUT/'results.tsv').read_text().splitlines():
        stem,raw,norm,confidence,uncertain,blank=line.split('\t');predictions[stem]=dict(raw=raw,normalized=norm,confidence=confidence,uncertain=uncertain,blank=blank)
    rows=[]
    for r in fixtures:
        v=predictions[r['stem']]
        rows.append({k:v for k,v in r.items() if k not in ['stem','height','width']}|v|dict(correct=v['normalized']==r['expected']))
        if r['variant'] in ['runtime','gaussian_only','evaluator_full']:
            previous=controls[r['page'],r['row'],r['column'],r['variant']]
            assert all(v[k]==previous[k] for k in ['raw','normalized']), (r,v,previous)
            assert abs(float(v['confidence'])-float(previous['confidence']))<1e-5
    idx={(r['page'],r['row'],r['column'],r['variant']):r for r in rows}
    summary={}
    for variant in VARIANTS:
        summary[variant]={}
        for page in ['A','C','D','scan85','reference','trace','ALL']:
            group=[r for r in rows if r['variant']==variant and (page=='ALL' or r['page']==page)]
            improved=regressed=0
            for r in group:
                base=idx[r['page'],r['row'],r['column'],'runtime']
                improved+=not base['correct'] and r['correct'];regressed+=base['correct'] and not r['correct']
            summary[variant][page]=dict(n=len(group),correct=sum(r['correct'] for r in group),improved=improved,regressed=regressed)
    report=ROOT/'reports/persian-components';report.mkdir(exist_ok=True)
    with (report/'results.csv').open('w') as f:
        writer=csv.DictWriter(f,fieldnames=list(rows[0]));writer.writeheader();writer.writerows(rows)
    (report/'summary.json').write_text(json.dumps(dict(summary=summary,scope='334 previously seen Persian diagnostic cells. Same crops/model/parser. Three baseline controls reproduced. No Latin-route results used. No new training or independent Test claims.'),indent=2))
    print(json.dumps({v:summary[v]['ALL'] for v in VARIANTS},indent=2))


if __name__=='__main__':main()
