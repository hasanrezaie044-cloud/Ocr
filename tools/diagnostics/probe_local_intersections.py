"""Evaluation-only local rule intersection crops, fixed geometric gates.
No production model/preprocessing/extraction edits, no training or OCR crop selection.
"""
import csv
import json
from pathlib import Path
import struct
import cv2
import numpy as np
import multipage_reader_probe as bridge
from probe_matched_geometry import grid, crop_quad, extract, SIZE
import ground_truth as gt
import extract_cells
import onnxruntime as ort
ROOT=Path(__file__).resolve().parents[2]
OUT=ROOT/'.cache/local-intersections'
JITTER=[(0,0),(-2,0),(2,0),(0,-2),(0,2)]


def fit_rule(mask, seed, start, end, horizontal):
    """Fit observed line within +/-6px of a seed, with coverage/residual gates."""
    a,b=seed
    pts=[]
    for t in range(max(0,int(start)),min(mask.shape[1] if horizontal else mask.shape[0],int(end))):
        center=a*t+b;lo=max(0,int(np.floor(center))-6)
        hi=min(mask.shape[0] if horizontal else mask.shape[1],int(np.ceil(center))+7)
        values=mask[lo:hi,t] if horizontal else mask[t,lo:hi]
        offsets=np.flatnonzero(values)
        if not len(offsets):continue
        # Average nearest connected run to avoid selecting one edge of a thick rule.
        groups=np.split(offsets,np.where(np.diff(offsets)>1)[0]+1)
        run=min(groups,key=lambda x:abs(float(x.mean())+lo-center))
        pts.append((t,float(run.mean())+lo))
    if len(pts)<max(12,.65*(end-start)):return None
    xy=np.array(pts,np.float64)
    slope,intercept=np.polyfit(xy[:,0],xy[:,1],1)
    residual=np.abs(xy[:,1]-(slope*xy[:,0]+intercept))
    if np.quantile(residual,.9)>1.5 or abs((slope-a)*(start+end)/2+intercept-b)>6:return None
    return float(slope),float(intercept)


def intersection(horizontal, vertical):
    # y=a*x+b and x=c*y+d; never swap image frames.
    a,b=horizontal;c,d=vertical;den=1-a*c
    if not np.isfinite([a,b,c,d]).all() or abs(den)<1e-6:raise ValueError('Invalid line intersection')
    x=(c*b+d)/den;return [x,a*x+b]


def local_quad(res, band, col_index):
    _,_,top,bottom=band
    left,right=res['bounds'][col_index:col_index+2]
    baseline=crop_quad(top,bottom,left,right)
    mid=(left+right)/2;yt=top[0]*mid+top[1];yb=bottom[0]*mid+bottom[1]
    pitch=yb-yt
    if pitch<8:return baseline,False
    bw=res['bw']
    horizontal=cv2.morphologyEx(bw,cv2.MORPH_OPEN,np.ones((1,max(30,int(.6*(right-left)))) ,np.uint8))
    vertical=cv2.morphologyEx(bw,cv2.MORPH_OPEN,np.ones((max(20,int(1.5*pitch)),1),np.uint8))
    h0=fit_rule(horizontal,top,left,right,True);h1=fit_rule(horizontal,bottom,left,right,True)
    v0=fit_rule(vertical,(0,left),yt-pitch,yb+pitch,False)
    v1=fit_rule(vertical,(0,right),yt-pitch,yb+pitch,False)
    if any(x is None for x in [h0,h1,v0,v1]):return baseline,False
    q=np.float32([intersection(h0,v0),intersection(h0,v1),intersection(h1,v1),intersection(h1,v0)])
    if not cv2.isContourConvex(q) or cv2.contourArea(q)<.65*(right-left)*pitch:return baseline,False
    # Preserve prior diagnostic inset fractions: 2% each side and 5% top/bottom.
    def point(u,v):return (1-v)*((1-u)*q[0]+u*q[1])+v*((1-u)*q[3]+u*q[2])
    inset=np.float32([point(.02,.05),point(.98,.05),point(.98,.95),point(.02,.95)])
    if not np.isfinite(inset).all():return baseline,False
    return inset,True


def main():
    OUT.mkdir(parents=True,exist_ok=True);bridge.OUT=OUT/'reader';bridge.compile_bridge()
    pages=[]
    for tag,(filename,labels) in extract_cells.FORMS.items():
        pages.append((tag,ROOT/'samples'/filename,labels,0))
    previous=list(csv.DictReader((ROOT/'reports/table-rectification/scan85.csv').open()))
    labels85=[{} for _ in range(40)]
    for r in previous:
        if r['variant']=='table_warp':labels85[int(r['row'])-1][r['column']]=int(r['expected'])
    pages.append(('scan85',ROOT/'.cache/table-warp/table-straight.jpg',labels85,1))
    fixtures=[];geometry=[];page_info=[]
    for tag,path,labels,skip in pages:
        res=grid.analyze(str(path));assert res is not None
        bands=grid.row_bands(res);assert len(bands)==len(labels)+skip
        page_info.append(dict(page=tag,file=path.name,role='Previously seen diagnostic reference, not held-out Test'))
        for row,g in enumerate(labels,1):
            band=bands[row-1+skip]
            for ci,col in enumerate(res['cols']):
                if col not in ['serial','toll','food','hotel','highway','hours','km'] or g.get(col) is None:continue
                if ci+1>=len(res['bounds']):continue
                # The existing grid bounds retain logical column indices, even for cropped pages.
                first=res['info']['first_col']
                if ci<first:continue
                index=ci
                if index+1>=len(res['bounds']):continue
                base=crop_quad(band[2],band[3],*res['bounds'][index:index+2])
                candidate,accepted=local_quad(res,band,index)
                geometry.append(dict(page=tag,row=row,column=col,local_accepted=accepted,base=base.tolist(),candidate=candidate.tolist()))
                for variant,q in [('baseline',base),('local',candidate)]:
                    for dx,dy in JITTER:
                        crop=extract(res['gray'],q+np.float32([dx,dy]),SIZE[col]);stem=bridge.OUT/f'{tag}_{row}_{col}_{variant}_{dx}_{dy}'
                        cv2.imwrite(str(stem)+'.png',crop)
                        fixtures.append(dict(stem=str(stem),page=tag,row=row,column=col,variant=variant,dx=dx,dy=dy,expected=str(int(g[col])),local_accepted=accepted))
    (bridge.OUT/'input.tsv').write_text(''.join(f"{r['stem']}\t{r['column']}\n" for r in fixtures));bridge.run('prepare')
    model=ROOT/'app/src/main/assets/models/digits_crnn.onnx'
    session=ort.InferenceSession(str(model),providers=['CPUExecutionProvider'])
    for r in fixtures:
        data=Path(r['stem']+'.f32').read_bytes()
        if not data:continue
        t=np.frombuffer(data,dtype='>f4').astype(np.float32).reshape(1,1,32,128)
        logits=session.run(None,{session.get_inputs()[0].name:t})[0][0].astype('>f4')
        Path(r['stem']+'.logits').write_bytes(struct.pack('>ii',*logits.shape)+logits.tobytes())
    bridge.run('read');results={}
    for line in (bridge.OUT/'results.tsv').read_text().splitlines():
        stem,raw,norm,confidence,uncertain,blank=line.split('\t');results[stem]=dict(raw=raw,normalized=norm,confidence=confidence,uncertain=uncertain,blank=blank)
    rows=[]
    for r in fixtures:
        v=results[r['stem']];rows.append({k:v for k,v in r.items() if k!='stem'}|v|dict(correct=v['normalized']==r['expected']))
    lookup={(r['page'],r['row'],r['column'],r['variant'],r['dx'],r['dy']):r for r in rows}
    # Nominal baseline must exactly reproduce earlier per-page controls.
    for filename in ['multipage-reader.csv','../table-rectification/scan85.csv']:
        path=ROOT/'reports/numeric-trace-audit'/filename
        for old in csv.DictReader(path.open()):
            if old.get('variant') not in ['original','table_warp']:continue
            tag=old.get('page','scan85')
            if tag not in ['A','C','D','scan85']:continue
            if tag=='scan85' and old['variant']!='table_warp':continue
            actual=lookup[tag,int(old['row']),old['column'],'baseline',0,0]
            assert all(str(actual[k])==old[k] for k in ['raw','normalized','correct']), (old,actual)
    summary={}
    for tag,_,_,_ in pages:
        nominal=[r for r in rows if r['page']==tag and r['variant']=='baseline' and r['dx']==r['dy']==0]
        local=[lookup[tag,r['row'],r['column'],'local',0,0] for r in nominal]
        robust={}
        for variant in ['baseline','local']:
            robust[variant]=sum(all(lookup[tag,r['row'],r['column'],variant,dx,dy]['correct'] for dx,dy in JITTER) for r in nominal)
        summary[tag]=dict(cells=len(nominal),accepted=sum(r['local_accepted'] for r in nominal),baseline_correct=sum(r['correct'] for r in nominal),local_correct=sum(r['correct'] for r in local),improved=sum(not a['correct'] and b['correct'] for a,b in zip(nominal,local)),regressed=sum(a['correct'] and not b['correct'] for a,b in zip(nominal,local)),correct_all_five=robust)
    report=ROOT/'reports/table-rectification'
    with (report/'local-lines.csv').open('w') as f:
        writer=csv.DictWriter(f,fieldnames=list(rows[0]));writer.writeheader();writer.writerows(rows)
    (report/'local-lines.json').write_text(json.dumps(dict(summary=summary,pages=page_info,geometry=geometry),indent=2))
    print(json.dumps(summary,indent=2))


if __name__=='__main__':main()
