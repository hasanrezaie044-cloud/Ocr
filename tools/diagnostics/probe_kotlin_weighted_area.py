"""Offline weighted-area Kotlin parity/recognition test for Persian cells only."""
import argparse
import csv
import hashlib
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
VARIANTS=['runtime','box_weighted','gaussian_weighted','box_cv_compatible','gaussian_cv_compatible']


def compile_probe(out):
    parity.OUT=out;parity.instrument_bridge()
    helper=ROOT/'tools/diagnostics/kotlin/WeightedInkArea.kt'
    shutil.copyfile(helper,bridge.OUT/'WeightedInkArea.kt')
    path=bridge.OUT/'CellPreparer.kt';source=path.read_text()
    start=source.index('        for (ty in 0 until nh) {')
    end=source.index('        // normalise',start)
    original=source[start:end]
    source=source[:start]+'''        if (WeightedInkArea.enabled) {
            val resized = WeightedInkArea.resize(d, cell.w, x0, y0, bw, bh, nw, nh)
            for (ty in 0 until nh) for (tx in 0 until nw) out[(oy + ty) * OUT_W + ox + tx] = resized[ty * nw + tx]
        } else {
'''+original+'        }\n'+source[end:]
    path.write_text(source)
    path=bridge.OUT/'Main.kt';source=path.read_text().replace('fun main(args:Array<String>) {','fun main(args:Array<String>) {\n WeightedInkArea.selfTest()')
    source=source.replace('val gray=Gray.of(im.width,im.height)','WeightedInkArea.enabled=java.io.File(stem+".weighted").exists()\n   WeightedInkArea.opencvCompatible=java.io.File(stem+".cvcompat").exists()\n   val gray=Gray.of(im.width,im.height)')
    path.write_text(source)
    subprocess.run([os.environ['KOTLINC'],*[str(p) for p in bridge.OUT.glob('*.kt')],'-include-runtime','-d',str(bridge.OUT/'reader.jar')],check=True)


def main():
    global VARIANTS
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--stress',action='store_true');args=parser.parse_args()
    if args.stress: VARIANTS=['runtime','box_cv_compatible','gaussian_cv_compatible']
    out=ROOT/('.cache/kotlin-weighted-stress' if args.stress else '.cache/kotlin-weighted')
    out.mkdir(parents=True,exist_ok=True);compile_probe(out)
    fixtures=[];old_controls={}
    for r in csv.DictReader((ROOT/'reports/table-rectification/local-lines.csv').open()):
        if r['variant']!='baseline':continue
        if not args.stress and (r['dx']!='0' or r['dy']!='0'):continue
        key=f"{r['page']}_{r['row']}_{r['column']}_{r['dx']}_{r['dy']}"
        src=ROOT/f".cache/local-intersections/reader/{r['page']}_{r['row']}_{r['column']}_baseline_{r['dx']}_{r['dy']}.png"
        fixtures.append(dict(key=key,page=r['page'],row=r['row'],column=r['column'],dx=int(r['dx']),dy=int(r['dy']),expected=r['expected'],src=src));old_controls[key]=r
    for r in csv.DictReader((ROOT/'reports/numeric-trace-audit/multipage-reader.csv').open()):
        if r['variant']!='original' or r['page'] not in ['trace','reference']:continue
        key=f"{r['page']}_{r['row']}_{r['column']}"
        src=ROOT/f'.cache/multipage-reader/{key}_original.png'
        fixtures.append(dict(key=key,page=r['page'],row=r['row'],column=r['column'],dx=0,dy=0,expected=r['expected'],src=src));old_controls[key]=r
    assert len(fixtures)==(1562 if args.stress else 334)
    cases=[]
    for f in fixtures:
        crop=cv2.imread(str(f['src']),0);assert crop is not None
        for variant in VARIANTS:
            stem=bridge.OUT/f"{f['key']}_{variant}";shutil.copyfile(f['src'],str(stem)+'.png')
            if variant!='runtime':Path(str(stem)+'.weighted').touch()
            if 'cv_compatible' in variant:Path(str(stem)+'.cvcompat').touch()
            if variant.startswith('gaussian'):Path(str(stem)+'.ink').write_bytes(parity.gaussian_ink(crop).astype('>f4').tobytes())
            cases.append({k:v for k,v in f.items() if k!='src'}|dict(stem=str(stem),variant=variant))
    (bridge.OUT/'input.tsv').write_text(''.join(f"{r['stem']}\t{r['column']}\n" for r in cases));bridge.run('prepare')
    deltas=[]
    reference_decisions={(r['page'],r['row'],r['column'],r['variant']):r for r in csv.DictReader((ROOT/'reports/persian-components/results.csv').open())}
    if not args.stress:
        for r in cases:
            if r['variant']=='runtime':continue
            ref_variant='box_cv_area' if r['variant'].startswith('box') else 'gaussian_cv_area'
            reference=ROOT/f".cache/persian-components/reader/{r['key']}_{ref_variant}.f32"
            a=np.frombuffer(Path(r['stem']+'.f32').read_bytes(),dtype='>f4').astype(np.float32)
            b=np.frombuffer(reference.read_bytes(),dtype='>f4').astype(np.float32)
            assert a.shape==b.shape
            diff=np.abs(a-b)
            deltas.append(dict(page=r['page'],row=r['row'],column=r['column'],variant=r['variant'],max_abs_error=float(diff.max()) if len(diff) else 0.,mean_abs_error=float(diff.mean()) if len(diff) else 0.,bitwise_equal=bool(np.array_equal(a,b))))
    for delta in deltas:
        if 'cv_compatible' in delta['variant']:assert delta['max_abs_error']<=1e-6, delta
    model=ROOT/'app/src/main/assets/models/digits_crnn.onnx'
    session=ort.InferenceSession(str(model),providers=['CPUExecutionProvider'])
    for r in cases:
        data=Path(r['stem']+'.f32').read_bytes()
        if not data:continue
        tensor=np.frombuffer(data,dtype='>f4').astype(np.float32).reshape(1,1,32,128)
        logits=session.run(None,{session.get_inputs()[0].name:tensor})[0][0].astype('>f4')
        Path(r['stem']+'.logits').write_bytes(struct.pack('>ii',*logits.shape)+logits.tobytes())
    bridge.run('read');predictions={}
    for line in (bridge.OUT/'results.tsv').read_text().splitlines():
        stem,raw,norm,confidence,uncertain,blank=line.split('\t');predictions[stem]=dict(raw=raw,normalized=norm,confidence=confidence,uncertain=uncertain,blank=blank)
    rows=[]
    for r in cases:
        v=predictions[r['stem']];rows.append({k:v for k,v in r.items() if k not in ['stem','key']}|v|dict(correct=v['normalized']==r['expected']))
        if not args.stress and 'cv_compatible' in r['variant']:
            ref_variant='box_cv_area' if r['variant'].startswith('box') else 'gaussian_cv_area'
            previous=reference_decisions[r['page'],r['row'],r['column'],ref_variant]
            assert all(v[k]==previous[k] for k in ['raw','normalized'])
        if r['variant']=='runtime':
            previous=old_controls[r['key']]
            assert all(v[k]==previous[k] for k in ['raw','normalized'])
            assert abs(float(v['confidence'])-float(previous['confidence']))<1e-5
    idx={(r['page'],r['row'],r['column'],r['dx'],r['dy'],r['variant']):r for r in rows}
    offsets=[(0,0),(-2,0),(2,0),(0,-2),(0,2)] if args.stress else [(0,0)]
    summary={}
    for variant in VARIANTS:
        group=[r for r in rows if r['variant']==variant and r['dx']==r['dy']==0]
        improved=regressed=0
        for r in group:
            base=idx[r['page'],r['row'],r['column'],0,0,'runtime'];improved+=not base['correct'] and r['correct'];regressed+=base['correct'] and not r['correct']
        stressed=[r for r in group if r['page'] not in ['reference','trace']]
        summary[variant]=dict(n=len(group),nominal_correct=sum(r['correct'] for r in group),improved=improved,regressed=regressed,stress_cells=len(stressed),correct_all_tested_offsets=sum(all(idx[r['page'],r['row'],r['column'],dx,dy,variant]['correct'] for dx,dy in offsets) for r in stressed))
    report=ROOT/('reports/persian-components/kotlin-stress' if args.stress else 'reports/persian-components/kotlin');report.mkdir(parents=True,exist_ok=True)
    with (report/'results.csv').open('w') as f:
        writer=csv.DictWriter(f,fieldnames=list(rows[0]));writer.writeheader();writer.writerows(rows)
    if deltas:
        with (report/'tensor-errors.csv').open('w') as f:
            writer=csv.DictWriter(f,fieldnames=list(deltas[0]));writer.writeheader();writer.writerows(deltas)
    parity_by_variant={v:dict(compared=sum(d['variant']==v for d in deltas),max_abs_error=max((d['max_abs_error'] for d in deltas if d['variant']==v),default=None)) for v in VARIANTS if v!='runtime'}
    provenance=dict(parity_by_variant=parity_by_variant,summary=summary,tested_offsets=offsets,parity=dict(compared=len(deltas),max_abs_error=max((r['max_abs_error'] for r in deltas),default=None),bitwise_equal=sum(r['bitwise_equal'] for r in deltas)),helper_sha256=hashlib.sha256((ROOT/'tools/diagnostics/kotlin/WeightedInkArea.kt').read_bytes()).hexdigest(),limits='Offline JVM candidate, not Android source set. Gaussian map remains OpenCV Python; weighted resize is Kotlin. Same previously-seen Persian crops, no held-out Test or release gate bypass.')
    (report/'summary.json').write_text(json.dumps(provenance,indent=2));print(json.dumps(provenance,indent=2))


if __name__=='__main__':main()
