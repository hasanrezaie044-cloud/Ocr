"""Frozen-candidate verification on previously unprobed supplied source pages.
Manual transcription/column seeds + image-only horizontal rules; no template forcing.
"""
import argparse
import csv
import hashlib
import json
from pathlib import Path
import struct
import shutil
import cv2
import numpy as np
import onnxruntime as ort
import probe_preprocessing_parity as parity
import multipage_reader_probe as bridge
import lines2
from probe_matched_geometry import extract
from extract_cells import SIZE
ROOT=Path(__file__).resolve().parents[2]
OUT=ROOT/'.cache/fresh-page-verification'
VARIANTS=['runtime','gaussian_only','evaluator_full']


def main():
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--prepare-only',action='store_true');args=parser.parse_args()
    labels_path=ROOT/'reports/preprocessing-parity/fresh-labels.json'
    labels=json.loads(labels_path.read_text());OUT.mkdir(parents=True,exist_ok=True)
    reader=OUT/'reader';reader.mkdir(exist_ok=True)
    fixtures=[];manifest=[]
    for page in labels['pages']:
        path=Path('/tmp/arena-coding-uploads')/page['file']
        source=cv2.imread(str(path),cv2.IMREAD_GRAYSCALE);assert source is not None
        w=labels['preview_width'];gray=cv2.resize(source,(w,round(source.shape[0]*w/source.shape[1])),interpolation=cv2.INTER_AREA)
        binary=cv2.threshold(gray,0,255,cv2.THRESH_BINARY_INV+cv2.THRESH_OTSU)[1]
        horizontal,_=lines2.find_lines(binary)
        chosen=[]
        for seed in page['row_seeds_at_x650']:
            line=min(horizontal,key=lambda x:abs(x['slope']*650+x['intercept']-seed))
            assert abs(line['slope']*650+line['intercept']-seed)<15, (page['id'],seed)
            chosen.append(line)
        assert all(chosen[i+1]['intercept']>chosen[i]['intercept']+20 for i in range(10))
        manifest.append(dict(page=page['id'],source_group=page['source_group'],file=path.name,sha256=hashlib.sha256(path.read_bytes()).hexdigest(),source_size=list(source.shape[::-1]),horizontal_rules=chosen))
        for row in range(1,11):
            top,bottom=chosen[row-1:row+1]
            for col,(left,right) in page['columns'].items():
                # Same diagnostic inset fractions; slopes honored at both sides.
                xa=left+.02*(right-left);xb=right-.02*(right-left)
                def y(line,x):return line['slope']*x+line['intercept']
                def point(x,v):return [x,(1-v)*y(top,x)+v*y(bottom,x)]
                quad=np.float32([point(xa,.05),point(xb,.05),point(xb,.95),point(xa,.95)])
                crop=extract(gray,quad,SIZE[col])
                for variant in VARIANTS:
                    stem=reader/f"{page['id']}_{row}_{col}_{variant}"
                    cv2.imwrite(str(stem)+'.png',crop)
                    if variant=='gaussian_only':Path(str(stem)+'.ink').write_bytes(parity.gaussian_ink(crop).astype('>f4').tobytes())
                    if variant=='evaluator_full':
                        tensor=parity.legacy.to_model_input(crop)
                        if tensor is None:tensor=np.zeros((32,128),np.float32)
                        Path(str(stem)+'.tensor').write_bytes(tensor.astype('>f4').tobytes())
                    fixtures.append(dict(stem=str(stem),page=page['id'],row=row,column=col,expected=str(page[col][row-1]),variant=variant))
    controls={}
    for r in csv.DictReader((ROOT/'reports/numeric-trace-audit/multipage-reader.csv').open()):
        if r['page']!='trace' or r['variant']!='original':continue
        stem=reader/f"control_{r['row']}_{r['column']}"
        shutil.copyfile(ROOT/f".cache/multipage-reader/trace_{r['row']}_{r['column']}_original.png",str(stem)+'.png')
        fixtures.append(dict(stem=str(stem),page='control_trace',row=int(r['row']),column=r['column'],expected=r['expected'],variant='runtime'))
        controls[str(stem)]=r
    (OUT/'manifest.json').write_text(json.dumps(manifest,indent=2,ensure_ascii=False))
    if args.prepare_only:
        print('Prepared 120 fixed crops without inference');return
    parity.OUT=OUT;parity.instrument_bridge()
    (reader/'input.tsv').write_text(''.join(f"{r['stem']}\t{r['column']}\n" for r in fixtures));bridge.run('prepare')
    model=ROOT/'app/src/main/assets/models/digits_crnn.onnx'
    session=ort.InferenceSession(str(model),providers=['CPUExecutionProvider'])
    for r in fixtures:
        data=Path(r['stem']+'.f32').read_bytes()
        if not data:continue
        tensor=np.frombuffer(data,dtype='>f4').astype(np.float32).reshape(1,1,32,128)
        logits=session.run(None,{session.get_inputs()[0].name:tensor})[0][0].astype('>f4')
        Path(r['stem']+'.logits').write_bytes(struct.pack('>ii',*logits.shape)+logits.tobytes())
    bridge.run('read');results={}
    for line in (reader/'results.tsv').read_text().splitlines():
        stem,raw,norm,confidence,uncertain,blank=line.split('\t');results[stem]=dict(raw=raw,normalized=norm,confidence=confidence,uncertain=uncertain,blank=blank)
    for stem,old in controls.items():
        assert all(results[stem][k]==old[k] for k in ['raw','normalized']), (stem,results[stem],old)
        assert abs(float(results[stem]['confidence'])-float(old['confidence']))<1e-5
    rows=[]
    for r in fixtures:
        v=results[r['stem']];rows.append({k:v for k,v in r.items() if k!='stem'}|v|dict(correct=v['normalized']==r['expected']))
    idx={(r['page'],r['row'],r['column'],r['variant']):r for r in rows}
    summary={}
    for variant in VARIANTS:
        summary[variant]={}
        for tag in [p['id'] for p in labels['pages']]+['ALL']:
            group=[r for r in rows if r['variant']==variant and r['page']!='control_trace' and (tag=='ALL' or r['page']==tag)]
            improved=regressed=0
            for r in group:
                base=idx[r['page'],r['row'],r['column'],'runtime'];improved+=not base['correct'] and r['correct'];regressed+=base['correct'] and not r['correct']
            summary[variant][tag]=dict(n=len(group),correct=sum(r['correct'] for r in group),improved=improved,regressed=regressed,explicit_zeros=sum(r['expected']=='0' for r in group),correct_zeros=sum(r['expected']=='0' and r['correct'] for r in group))
    report=ROOT/'reports/preprocessing-parity/fresh';report.mkdir(exist_ok=True)
    with (report/'results.csv').open('w') as f:
        writer=csv.DictWriter(f,fieldnames=list(rows[0]));writer.writeheader();writer.writerows(rows)
    (report/'summary.json').write_text(json.dumps(dict(summary=summary,positive_controls_matched=len(controls),manifest=manifest,label_sha256=hashlib.sha256(labels_path.read_bytes()).hexdigest(),model_sha256=hashlib.sha256(model.read_bytes()).hexdigest(),limits='Three newly probed source pages, printed Latin digits and ten-column layout. Single-agent labels frozen before inference. No claim about unknown ONNX training provenance or official Test independence. Manual columns, raw grayscale crops, image-only horizontal detection; not Android extraction.'),indent=2,ensure_ascii=False))
    print(json.dumps(summary,indent=2))


if __name__=='__main__':main()
