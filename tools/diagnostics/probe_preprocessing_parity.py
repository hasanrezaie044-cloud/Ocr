"""Diagnostic ablations of training/evaluation/runtime preprocessing mismatch.
Only generated cache copies of Kotlin are instrumented; production remains unchanged.
"""
import ast
import argparse
import csv
import hashlib
import json
import os
from pathlib import Path
import shutil
import struct
import subprocess
import sys
import cv2
import numpy as np
import onnxruntime as ort
import multipage_reader_probe as bridge
ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/'tools/training'))
import evaluate as legacy
OUT=ROOT/'.cache/preprocessing-parity'
VARIANTS=['runtime','gaussian_only','gaussian_all','no_rules_only','training_full','evaluator_full']


def gaussian_ink(crop):
    gray=crop.astype(np.float32)
    return np.clip(cv2.GaussianBlur(gray,(0,0),max(3.,crop.shape[1]/14))-gray,0,255)


def training_function():
    # Load only the exact pure function, not trainer imports, torch or training code.
    source=(ROOT/'tools/training/train_final.py').read_text()
    tree=ast.parse(source)
    node=next(n for n in tree.body if isinstance(n,ast.FunctionDef) and n.name=='fit_to_canvas')
    code=ast.get_source_segment(source,node)
    env=dict(np=np,cv2=cv2,H=32,W=128,MARGIN_X=legacy.MARGIN_X,PAD_Y=legacy.PAD_Y)
    exec(compile(code,'train_final.py::fit_to_canvas','exec'),env)
    return env['fit_to_canvas']


def instrument_bridge():
    bridge.OUT=OUT/'reader';bridge.compile_bridge()
    path=bridge.OUT/'CellPreparer.kt';source=path.read_text()
    source=source.replace('fun toModelInput(cell: Gray): FloatArray? {','fun toModelInput(cell: Gray): FloatArray? {\n        ProbeInput.tensor?.let { return it }',1)
    source=source.replace('fun inkMap(cell: Gray): FloatArray {','fun inkMap(cell: Gray): FloatArray {\n        ProbeInput.allInk?.let { return it }',1)
    source=source.replace('val d0 = inkMap(cell)','val d0 = ProbeInput.ink ?: inkMap(cell)',1)
    source=source.replace('val d = stripBorderRules(d0, cell.w, cell.h)','val d = if (ProbeInput.skipRules) d0.copyOf() else stripBorderRules(d0, cell.w, cell.h)',1)
    path.write_text(source)
    main=bridge.OUT/'Main.kt';source=main.read_text()
    source=source.replace('val gray=Gray.of(im.width,im.height)', '''ProbeInput.ink=ProbeInput.load(stem+".ink")
   ProbeInput.allInk=ProbeInput.load(stem+".allink")
   ProbeInput.tensor=ProbeInput.load(stem+".tensor")
   ProbeInput.skipRules=java.io.File(stem+".noborder").exists()
   val gray=Gray.of(im.width,im.height)''')
    main.write_text(source)
    (bridge.OUT/'ProbeInput.kt').write_text('''package ir.atieh.formocr.pipeline
object ProbeInput {
 var ink:FloatArray?=null; var allInk:FloatArray?=null; var tensor:FloatArray?=null; var skipRules=false
 fun load(path:String):FloatArray? {
  val file=java.io.File(path);if(!file.exists()) return null
  java.io.DataInputStream(file.inputStream()).use { f -> return FloatArray((file.length()/4).toInt()) { f.readFloat() } }
 }
}
''')
    subprocess.run([os.environ['KOTLINC'],*[str(p) for p in bridge.OUT.glob('*.kt')],'-include-runtime','-d',str(bridge.OUT/'reader.jar')],check=True)


def main():
    global OUT, VARIANTS
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--stress',action='store_true');args=parser.parse_args()
    if args.stress:
        OUT=ROOT/'.cache/preprocessing-parity-stress'
        VARIANTS=['runtime','gaussian_only','evaluator_full']
    OUT.mkdir(parents=True,exist_ok=True);instrument_bridge();fit=training_function()
    fixtures=[];expected_controls={}
    # Reuse EXACT baseline crops, not fresh extraction or changed geometry.
    for r in csv.DictReader((ROOT/'reports/table-rectification/local-lines.csv').open()):
        if r['variant']!='baseline':continue
        if not args.stress and (r['dx']!='0' or r['dy']!='0'):continue
        key=f"{r['page']}_{r['row']}_{r['column']}_{r['dx']}_{r['dy']}"
        src=ROOT/f".cache/local-intersections/reader/{r['page']}_{r['row']}_{r['column']}_baseline_{r['dx']}_{r['dy']}.png"
        fixtures.append(dict(key=key,page=r['page'],row=r['row'],column=r['column'],dx=int(r['dx']),dy=int(r['dy']),expected=r['expected'],src=src))
        expected_controls[key]=r
    # Add explicit zero-mark probes; do not turn missing labels into zero.
    for r in csv.DictReader((ROOT/'reports/numeric-trace-audit/multipage-reader.csv').open()):
        if r['variant']!='original' or r['page'] not in ['reference','trace']:continue
        key=f"{r['page']}_{r['row']}_{r['column']}"
        fixtures.append(dict(key=key,page=r['page'],row=r['row'],column=r['column'],dx=0,dy=0,expected=r['expected'],src=ROOT/f'.cache/multipage-reader/{key}_original.png'))
        expected_controls[key]=r
    assert len(fixtures)==(1562 if args.stress else 334)
    cases=[]
    for f in fixtures:
        crop=cv2.imread(str(f['src']),cv2.IMREAD_GRAYSCALE);assert crop is not None
        for variant in VARIANTS:
            stem=bridge.OUT/f"{f['key']}_{variant}"
            shutil.copyfile(f['src'],str(stem)+'.png')
            if variant in ['gaussian_only','gaussian_all']:
                ink=gaussian_ink(crop)
                Path(str(stem)+('.allink' if variant=='gaussian_all' else '.ink')).write_bytes(ink.astype('>f4').tobytes())
            elif variant=='no_rules_only':Path(str(stem)+'.noborder').touch()
            elif variant in ['training_full','evaluator_full']:
                tensor=fit(crop) if variant=='training_full' else legacy.to_model_input(crop)
                if tensor is None:tensor=np.zeros((32,128),np.float32)
                Path(str(stem)+'.tensor').write_bytes(tensor.astype('>f4').tobytes())
            cases.append({k:v for k,v in f.items() if k!='src'}|dict(stem=str(stem),variant=variant))
    (bridge.OUT/'input.tsv').write_text(''.join(f"{r['stem']}\t{r['column']}\n" for r in cases));bridge.run('prepare')
    model=ROOT/'app/src/main/assets/models/digits_crnn.onnx'
    session=ort.InferenceSession(str(model),providers=['CPUExecutionProvider'])
    for r in cases:
        data=Path(r['stem']+'.f32').read_bytes()
        if not data:continue
        tensor=np.frombuffer(data,dtype='>f4').astype(np.float32).reshape(1,1,32,128)
        logits=session.run(None,{session.get_inputs()[0].name:tensor})[0][0].astype('>f4')
        Path(r['stem']+'.logits').write_bytes(struct.pack('>ii',*logits.shape)+logits.tobytes())
    bridge.run('read');results={}
    for line in (bridge.OUT/'results.tsv').read_text().splitlines():
        stem,raw,norm,conf,uncertain,blank=line.split('\t');results[stem]=dict(raw=raw,normalized=norm,confidence=conf,uncertain=uncertain,blank=blank)
    rows=[]
    for r in cases:
        v=results[r['stem']];rows.append({k:v for k,v in r.items() if k not in ['stem','key']}|v|dict(correct=v['normalized']==r['expected']))
        if r['variant']=='runtime':
            old=expected_controls[r['key']]
            assert all(v[k]==old[k] for k in ['raw','normalized']), (r,v,old)
            assert abs(float(v['confidence'])-float(old['confidence']))<1e-5
    idx={(r['page'],r['row'],r['column'],r['dx'],r['dy'],r['variant']):r for r in rows}
    summary={}
    for variant in VARIANTS:
        summary[variant]={}
        for page in ['A','C','D','scan85','reference','trace','ALL']:
            group=[r for r in rows if r['variant']==variant and (page=='ALL' or r['page']==page)]
            improved=regressed=0
            for r in group:
                base=idx[r['page'],r['row'],r['column'],r['dx'],r['dy'],'runtime']
                improved+=not base['correct'] and r['correct'];regressed+=base['correct'] and not r['correct']
            summary[variant][page]=dict(n=len(group),correct=sum(r['correct'] for r in group),improved=improved,regressed=regressed,explicit_zeros=sum(r['expected']=='0' for r in group),correct_zeros=sum(r['expected']=='0' and r['correct'] for r in group))
    # Always report nominal accuracy separately from correlated stress samples.
    robustness={}
    for variant in VARIANTS:
        nominal=[r for r in rows if r['variant']==variant and r['dx']==r['dy']==0]
        stressed=[r for r in nominal if r['page'] in ['A','C','D','scan85']]
        robust=sum(all(idx[r['page'],r['row'],r['column'],dx,dy,variant]['correct'] for dx,dy in ([(0,0),(-2,0),(2,0),(0,-2),(0,2)] if args.stress else [(0,0)])) for r in stressed)
        robustness[variant]=dict(nominal_n=len(nominal),nominal_correct=sum(r['correct'] for r in nominal),stress_cells=len(stressed),correct_all_offsets=robust)
    report=ROOT/('reports/preprocessing-parity/stress' if args.stress else 'reports/preprocessing-parity');report.mkdir(parents=True,exist_ok=True)
    with (report/'results.csv').open('w') as f:
        writer=csv.DictWriter(f,fieldnames=list(rows[0]));writer.writeheader();writer.writerows(rows)
    hashes={str(p.relative_to(ROOT)):hashlib.sha256(p.read_bytes()).hexdigest() for p in [bridge.SRC/'CellPreparer.kt',ROOT/'tools/training/train_final.py',ROOT/'tools/training/evaluate.py',model]}
    (report/'summary.json').write_text(json.dumps(dict(summary=summary,robustness=robustness,tested_offsets=([(0,0),(-2,0),(2,0),(0,-2),(0,2)] if args.stress else [(0,0)]),source_hashes=hashes,limits='Previously seen diagnostics, not held-out Test. Parser and model unchanged. gaussian_all substitutes inkMap for blank checks too; other variants change recognizer input only. All instrumentation is cache-only. Training function is current source, not proof of bundled ONNX provenance.'),indent=2))
    print(json.dumps(dict(pooled={v:summary[v]['ALL'] for v in VARIANTS},robustness=robustness),indent=2))


if __name__=='__main__':main()
