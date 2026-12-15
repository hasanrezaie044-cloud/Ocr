"""Offline matched-cell controls for scan85 table homography. No app changes."""
import csv
import json
import os
from pathlib import Path
import struct
import sys
import cv2
import numpy as np
import onnxruntime as ort
import multipage_reader_probe as bridge
ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/'tools/training'))
import grid_geometry as grid
from extract_cells import SIZE
OUT=ROOT/'.cache/matched-geometry'


def crop_quad(sl0, sl1, x0, x1):
    # Exactly the fixed diagnostic crop's 2% X / 10% Y inset convention.
    dx=(x1-x0)*.02;xa,xb=x0+dx,x1-dx
    height=(sl1[0]*xa+sl1[1])-(sl0[0]*xa+sl0[1])
    y0=lambda x: sl0[0]*x+sl0[1]+height*.10*.5
    y1=lambda x: sl1[0]*x+sl1[1]-height*.10*.5
    return np.float32([[xa,y0(xa)],[xb,y0(xa)],[xb,y1(xa)],[xa,y1(xa)]])


def extract(image, quad, size):
    h,w=size
    target=np.float32([[0,0],[w-1,0],[w-1,h-1],[0,h-1]])
    matrix=cv2.getPerspectiveTransform(quad.astype(np.float32),target)
    return cv2.warpPerspective(image,matrix,(w,h),flags=cv2.INTER_CUBIC,borderMode=cv2.BORDER_REPLICATE)


def main():
    OUT.mkdir(parents=True,exist_ok=True)
    provenance=json.loads((ROOT/'reports/table-rectification/scan85.json').read_text())
    matrix=np.array(provenance['homography'],np.float64)
    width,height=provenance['output_size']
    source='/tmp/arena-coding-uploads/scan_85.jpg'
    original=grid.analyze(source)
    warped=grid.analyze(str(ROOT/'.cache/table-warp/table-straight.jpg'))
    assert original['info']['skew']==warped['info']['skew']==0, 'Nonzero deskew needs explicit frame transform'
    a=grid.row_bands(original);b=grid.row_bands(warped)
    assert len(a)==40 and len(b)==41
    # Pre-normalize original once, THEN warp; isolates double resampling with matched cells.
    pre=cv2.warpPerspective(original['gray'],matrix,(width,height),borderValue=255)
    cv2.imwrite(str(OUT/'pre-normalized-warp.png'),pre)
    labels={(int(r['row']),r['column']):r['expected'] for r in csv.DictReader((ROOT/'reports/table-rectification/scan85.csv').open()) if r['variant']=='original'}
    bridge.OUT=OUT/'reader';bridge.compile_bridge()
    fixtures=[];geometry=[]
    for row in range(1,41):
        for col in ['hours','km']:
            ci=original['cols'].index(col)
            q=crop_quad(a[row-1][2],a[row-1][3],*original['bounds'][ci:ci+2])
            mapped=cv2.perspectiveTransform(q[None],matrix)[0]
            ci2=warped['cols'].index(col)
            regrid=crop_quad(b[row][2],b[row][3],*warped['bounds'][ci2:ci2+2])
            geometry.append(dict(row=row,column=col,source_quad=q.tolist(),mapped_quad=mapped.tolist(),redetected_quad=regrid.tolist(),mean_corner_shift_px=float(np.linalg.norm(mapped-regrid,axis=1).mean())))
            for variant,image,quad in [('original',original['gray'],q),('pre_normalized_mapped',pre,mapped),('post_normalized_mapped',warped['gray'],mapped),('post_normalized_regrid',warped['gray'],regrid)]:
                pixels=extract(image,quad,SIZE[col]);stem=bridge.OUT/f'{variant}_{row}_{col}'
                cv2.imwrite(str(stem)+'.png',pixels)
                fixtures.append(dict(stem=str(stem),variant=variant,row=row,column=col,expected=labels[row,col]))
    (bridge.OUT/'input.tsv').write_text(''.join(f"{r['stem']}\t{r['column']}\n" for r in fixtures))
    bridge.run('prepare')
    session=ort.InferenceSession(str(ROOT/'app/src/main/assets/models/digits_crnn.onnx'),providers=['CPUExecutionProvider'])
    for r in fixtures:
        data=Path(r['stem']+'.f32').read_bytes()
        if not data:continue
        tensor=np.frombuffer(data,dtype='>f4').astype(np.float32).reshape(1,1,32,128)
        logits=session.run(None,{session.get_inputs()[0].name:tensor})[0][0].astype('>f4')
        Path(r['stem']+'.logits').write_bytes(struct.pack('>ii',*logits.shape)+logits.tobytes())
    bridge.run('read')
    results={}
    for line in (bridge.OUT/'results.tsv').read_text().splitlines():
        stem,raw,norm,confidence,uncertain,blank=line.split('\t')
        results[stem]=dict(raw=raw,normalized=norm,confidence=confidence,uncertain=uncertain,blank=blank)
    rows=[]
    for r in fixtures:
        v=results[r['stem']]
        rows.append({k:v for k,v in r.items() if k!='stem'}|v|dict(correct=v['normalized']==r['expected']))
    lookup={(r['variant'],r['row'],r['column']):r for r in rows}
    # Exact reproduction of both endpoints guards against changed labels/crop conventions.
    for old in csv.DictReader((ROOT/'reports/table-rectification/scan85.csv').open()):
        variant='original' if old['variant']=='original' else 'post_normalized_regrid'
        actual=lookup[variant,int(old['row']),old['column']]
        assert all(str(actual[k])==old[k] for k in ['raw','normalized','correct']), (old,actual)
    summary={}
    for variant in dict.fromkeys(r['variant'] for r in rows):
        group=[r for r in rows if r['variant']==variant]
        summary[variant]=dict(correct=sum(r['correct'] for r in group),hours=sum(r['correct'] for r in group if r['column']=='hours'),km=sum(r['correct'] for r in group if r['column']=='km'),n=len(group))
    report=ROOT/'reports/table-rectification'
    with (report/'scan85-matched.csv').open('w') as f:
        writer=csv.DictWriter(f,fieldnames=list(rows[0]));writer.writeheader();writer.writerows(rows)
    payload=dict(summary=summary,geometry=geometry,source_sha256=provenance['source_sha256'],limits='Single previously seen page; Python crops/normalization with exact Kotlin numeric decision bridge; no Android page execution; mapped quadrilaterals, not reused raw coordinates')
    (report/'scan85-matched.json').write_text(json.dumps(payload,indent=2))
    print(json.dumps(summary,indent=2))
    for row,col in [(10,'km'),(20,'hours')]:
        print('Target',row,col)
        for variant in summary:print(lookup[variant,row,col])
        print(next(g for g in geometry if g['row']==row and g['column']==col))


if __name__=='__main__':main()
