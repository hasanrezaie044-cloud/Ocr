"""Fixed geometry-only consensus candidate and horizontal jitter stress test.
Diagnostic only; never selects crops by labels, OCR confidence or predictions.
"""
import csv
import json
from pathlib import Path
import struct
import cv2
import numpy as np
import onnxruntime as ort
import multipage_reader_probe as bridge
from probe_matched_geometry import extract, grid, SIZE
ROOT=Path(__file__).resolve().parents[2]
OUT=ROOT/'.cache/stable-geometry'


def consensus_quad(mapped, redetected):
    """Equal geometric weighting, fixed before recognition. Preserve all 4 corners."""
    a=np.asarray(mapped,dtype=np.float32)
    b=np.asarray(redetected,dtype=np.float32)
    if a.shape!=(4,2) or b.shape!=(4,2) or not np.isfinite(a).all() or not np.isfinite(b).all():
        raise ValueError('Expected two finite 4x2 quads in the same frame')
    q=(a+b)*np.float32(.5)
    if not cv2.isContourConvex(q) or abs(cv2.contourArea(q))<4:
        raise ValueError('Degenerate or nonconvex quad')
    return q


def main():
    OUT.mkdir(parents=True,exist_ok=True)
    geometry=json.loads((ROOT/'reports/table-rectification/scan85-matched.json').read_text())
    labels={(int(r['row']),r['column']):r['expected'] for r in csv.DictReader((ROOT/'reports/table-rectification/scan85.csv').open()) if r['variant']=='original'}
    res=grid.analyze(str(ROOT/'.cache/table-warp/table-straight.jpg'))
    assert res['info']['skew']==0
    bridge.OUT=OUT/'reader';bridge.compile_bridge()
    fixtures=[]
    for cell in geometry['geometry']:
        row,col=cell['row'],cell['column']
        mapped=np.float32(cell['mapped_quad']);redetected=np.float32(cell['redetected_quad'])
        candidate=consensus_quad(mapped,redetected)
        for variant,quad in [('mapped',mapped),('redetected',redetected),('consensus',candidate)]:
            for dx in [-2,0,2]:
                q=quad+np.float32([dx,0])
                crop=extract(res['gray'],q,SIZE[col])
                stem=bridge.OUT/f'{variant}_{row}_{col}_{dx}'
                cv2.imwrite(str(stem)+'.png',crop)
                fixtures.append(dict(stem=str(stem),variant=variant,row=row,column=col,dx=dx,expected=labels[row,col]))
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
    lookup={(r['variant'],r['row'],r['column'],r['dx']):r for r in rows}
    # Guard both controls against changed extraction/reader behavior.
    for old in csv.DictReader((ROOT/'reports/table-rectification/scan85-matched.csv').open()):
        variant={'post_normalized_mapped':'mapped','post_normalized_regrid':'redetected'}.get(old['variant'])
        if variant is None:continue
        actual=lookup[variant,int(old['row']),old['column'],0]
        assert all(str(actual[k])==old[k] for k in ['raw','normalized','correct'])
    summary={}
    for variant in ['mapped','redetected','consensus']:
        group=[r for r in rows if r['variant']==variant]
        nominal=[r for r in group if r['dx']==0]
        stable=robust=improved=regressed=0
        for r in nominal:
            triplet=[lookup[variant,r['row'],r['column'],dx] for dx in [-2,0,2]]
            stable+=len(set(x['normalized'] for x in triplet))==1
            robust+=all(x['correct'] for x in triplet)
            base=lookup['redetected',r['row'],r['column'],0]
            improved+=not base['correct'] and r['correct']
            regressed+=base['correct'] and not r['correct']
        summary[variant]=dict(n=80,nominal_correct=sum(r['correct'] for r in nominal),hours_correct=sum(r['correct'] for r in nominal if r['column']=='hours'),km_correct=sum(r['correct'] for r in nominal if r['column']=='km'),correct_by_dx={str(dx):sum(r['correct'] for r in group if r['dx']==dx) for dx in [-2,0,2]},same_normalized_all_three=stable,correct_all_three=robust,improved_vs_redetected=improved,regressed_vs_redetected=regressed)
    report=ROOT/'reports/table-rectification'
    with (report/'scan85-stability.csv').open('w') as f:
        writer=csv.DictWriter(f,fieldnames=list(rows[0]));writer.writeheader();writer.writerows(rows)
    (report/'scan85-stability.json').write_text(json.dumps(dict(summary=summary,method='Fixed 50/50 corner mean of mapped and redetected quads, same warped frame. No OCR based crop selection. Horizontal jitter -2,0,+2 px. No new tensor scaling or production changes.',source_sha256=geometry['source_sha256']),indent=2))
    print(json.dumps(summary,indent=2))
    for row,col in [(10,'km'),(20,'hours')]:
        print(row,col,[(v,[lookup[v,row,col,dx]['normalized'] for dx in [-2,0,2]]) for v in summary])


if __name__=='__main__':main()
