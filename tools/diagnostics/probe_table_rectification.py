"""Manual table-quad feasibility test on supplied scan_85. Evaluation only.
Uses existing diagnostic grid extraction and real Kotlin numeric decision bridge.
"""
import csv
import argparse
import hashlib
import json
import os
from pathlib import Path
import struct
import sys
import cv2
import numpy as np
import onnxruntime as ort
from multipage_reader_probe import compile_bridge
import multipage_reader_probe as bridge
from exact_preparer_probe import remove_crop_rules
from audit_numeric_trace import recanvas
ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/'tools/training'))
import grid_geometry as grid
from extract_cells import warp_fixed, SIZE
OUT=ROOT/'.cache/table-warp'


def enhance_ink(gray):
    """Fixed diagnostic page transforms. No learned or OCR-based selection."""
    if gray.ndim != 2 or gray.dtype != np.uint8:
        raise ValueError('Expected 2D uint8 grayscale')
    contrast=np.clip((gray.astype(np.float32)-48)*(255/172),0,255).astype(np.uint8)
    blur=cv2.GaussianBlur(contrast,(0,0),1.0)
    sharpened=np.clip(contrast.astype(np.float32)+.6*(contrast.astype(np.float32)-blur),0,255).astype(np.uint8)
    thickened=cv2.erode(contrast,np.ones((3,3),np.uint8))
    return dict(warp_contrast=contrast,warp_contrast_unsharp=sharpened,warp_contrast_thicken=thickened)


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--combined',action='store_true',help='Also evaluate crop line removal and tensor recanvas, separately and together')
    parser.add_argument('--enhance',action='store_true',help='Compare fixed page-space ink/line enhancement after table warp')
    args=parser.parse_args()
    if args.enhance and args.combined: parser.error('Use one experiment family at a time')
    source=Path('/tmp/arena-coding-uploads/scan_85.jpg')
    image=cv2.imread(str(source));h,w=image.shape[:2]
    # Manually chosen TABLE boundary including column-heading row, NOT paper hull.
    # Coordinates on the 1134x1568 chat preview, scaled to actual image frame.
    quad=np.float32([[98,208],[1053,201],[1035,1476],[80,1465]])*np.float32([w/1134,h/1568])
    width=round((np.linalg.norm(quad[1]-quad[0])+np.linalg.norm(quad[2]-quad[3]))/2)
    height=round((np.linalg.norm(quad[3]-quad[0])+np.linalg.norm(quad[2]-quad[1]))/2)
    matrix=cv2.getPerspectiveTransform(quad,np.float32([[30,30],[width+30,30],[width+30,height+30],[30,height+30]]))
    OUT.mkdir(parents=True,exist_ok=True)
    straight=cv2.warpPerspective(image,matrix,(width+60,height+60),borderValue=(255,255,255))
    cv2.imwrite(str(OUT/'table-straight.jpg'),straight)
    framed=image.copy();cv2.polylines(framed,[np.rint(quad).astype(np.int32)],True,(20,170,30),5)
    cv2.imwrite(str(OUT/'table-boundary.jpg'),framed)
    # Human transcription from visible form, NOT scan84/85 OCR predictions.
    hours=[9,0,9,0,0,9,0,9,0,0,9,0,0,9,0,9,0,9,0,9,0,9,0,0,0,9,0,10,10,10,0,0,10,0,10,0,10,8,0,10]
    km=[160,80,160,80,80,160,80,160,80,80,160,80,80,160,80,160,100,160,80,160,80,160,80,80,80,80,80,160,160,160,80,80,160,80,160,80,160,40,80,160]
    assert len(hours)==len(km)==40
    bridge.OUT=OUT/('enhanced-reader' if args.enhance else 'combined-reader' if args.combined else 'reader');bridge.compile_bridge()
    fixtures=[];info={}
    inputs=[('original',source),('table_warp',OUT/'table-straight.jpg')]
    if args.enhance:
        gray=cv2.cvtColor(straight,cv2.COLOR_BGR2GRAY)
        # Fixed, label-independent settings; no prediction-based selection.
        for name,pixels in enhance_ink(gray).items():
            path=OUT/f'{name}.png';cv2.imwrite(str(path),pixels);inputs.append((name,path))
    for variant,path in inputs:
        res=grid.analyze(str(path))
        assert res is not None and res['info']['first_col']==0
        bands=grid.row_bands(res)
        # Original detected data only; warp detects the added column-heading row.
        expected=40 if variant=='original' else 41
        assert len(bands)==expected, 'Unexpected row layout; refuse silent row remapping'
        skip=len(bands)-40
        info[variant]=dict(detected_bands=len(bands),heading_bands_excluded=skip,bounds=res['bounds'],first_data_y=bands[skip][0],last_data_y=bands[-1][1])
        for ri,(_,_,sl0,sl1) in enumerate(bands[skip:],1):
            for col,labels in [('hours',hours),('km',km)]:
                ci=res['cols'].index(col);left,right=res['bounds'][ci:ci+2]
                oh,ow=SIZE[col]
                crop=warp_fixed(res['gray'],sl0,sl1,left,right,oh,ow)
                experiments=[(variant,crop)]
                if args.combined and variant=='table_warp':
                    cleaned,_=remove_crop_rules(crop)
                    experiments += [('warp_clean',cleaned),('warp_recanvas',crop),('warp_clean_recanvas',cleaned)]
                for name,pixels in experiments:
                    stem=bridge.OUT/f'{name}_{ri}_{col}'
                    cv2.imwrite(str(stem)+'.png',pixels)
                    fixtures.append(dict(stem=str(stem),variant=name,row=ri,column=col,expected=str(labels[ri-1])))
    (bridge.OUT/'input.tsv').write_text(''.join(f"{r['stem']}\t{r['column']}\n" for r in fixtures))
    bridge.run('prepare')
    model=ROOT/'app/src/main/assets/models/digits_crnn.onnx'
    session=ort.InferenceSession(str(model),providers=['CPUExecutionProvider'])
    for r in fixtures:
        data=Path(r['stem']+'.f32').read_bytes()
        if not data:continue
        tensor=np.frombuffer(data,dtype='>f4').astype(np.float32).reshape(1,1,32,128)
        if r['variant'].endswith('recanvas'):
            tensor=recanvas(tensor[0,0])[None,None]
        logits=session.run(None,{session.get_inputs()[0].name:tensor})[0][0].astype('>f4')
        Path(r['stem']+'.logits').write_bytes(struct.pack('>ii',*logits.shape)+logits.tobytes())
    bridge.run('read')
    results={}
    for line in (bridge.OUT/'results.tsv').read_text().splitlines():
        stem,raw,norm,confidence,uncertain,blank=line.split('\t')
        results[stem]=dict(raw=raw,normalized=norm,confidence=confidence,uncertain=uncertain,blank=blank)
    rows=[]
    for r in fixtures:
        result=results[r['stem']]
        rows.append({k:v for k,v in r.items() if k!='stem'}|result|dict(correct=result['normalized']==r['expected']))
    summary={}
    variants=list(dict.fromkeys(r['variant'] for r in rows))
    for variant in variants:
        summary[variant]={}
        for col in ['hours','km']:
            a=[r for r in rows if r['variant']=='original' and r['column']==col]
            b=[r for r in rows if r['variant']==variant and r['column']==col]
            assert [(r['row'],r['expected']) for r in a]==[(r['row'],r['expected']) for r in b]
            summary[variant][col]=dict(n=len(a),baseline_correct=sum(r['correct'] for r in a),correct=sum(r['correct'] for r in b),improved=sum(not x['correct'] and y['correct'] for x,y in zip(a,b)),regressed=sum(x['correct'] and not y['correct'] for x,y in zip(a,b)))
    report=ROOT/'reports/table-rectification';report.mkdir(exist_ok=True)
    prefix='scan85-enhance' if args.enhance else 'scan85-combined' if args.combined else 'scan85'
    with (report/f'{prefix}.csv').open('w') as f:
        writer=csv.DictWriter(f,fieldnames=list(rows[0]));writer.writeheader();writer.writerows(rows)
    payload=dict(source_sha256=hashlib.sha256(source.read_bytes()).hexdigest(),source_size=[w,h],table_quad=quad.tolist(),homography=matrix.tolist(),output_size=[width+60,height+60],detection=info,summary=summary,experimental_recanvas='Existing recanvas: bbox at 0.28, 100x30 fit, INTER_AREA, centered on 32x128; external tensor transform before ONNX, not a production CellPreparer change. Kotlin NumericReader blank verdict uses the corresponding original/cleaned crop.',scope='Manual table-quad; independent Python re-extraction; exact Kotlin numeric decisions; no Android page replay or training')
    if not args.combined:
        payload['experimental_recanvas']=None
    if args.enhance:
        payload['enhancement_parameters']=dict(contrast_black=48,contrast_white=220,unsharp_sigma=1.0,unsharp_amount=.6,grayscale_erosion_kernel=[3,3],placement='After table warp, before diagnostic grid detection/normalization/crops')
    (report/f'{prefix}.json').write_text(json.dumps(payload,indent=2))
    print(json.dumps(payload,indent=2))


if __name__=='__main__':main()
