"""Fixed four-band reciprocal tensor intervention; diagnostic, not preprocessing."""
import csv
import hashlib
import json
from pathlib import Path
import numpy as np
import onnxruntime as ort
from audit_persian_ctc import log_probs, greedy_spans

ROOT=Path(__file__).resolve().parents[2]
BANDS=((0,32),(32,64),(64,96),(96,128))
VARIANTS=('box_cv_compatible','gaussian_cv_compatible')


def patch(host,donor,start,end):
    if host.shape!=(32,128) or donor.shape!=host.shape or not 0<=start<end<=128:
        raise ValueError('32x128 tensors and valid half-open band required')
    if not np.isfinite(host).all() or not np.isfinite(donor).all():
        raise ValueError('finite tensors required')
    result=host.copy();result[:,start:end]=donor[:,start:end]
    return result


def main():
    source=ROOT/'reports/persian-components/kotlin/results.csv'
    rows=list(csv.DictReader(source.open()))
    idx={(r['page'],r['row'],r['column'],r['variant']):r for r in rows}
    session=ort.InferenceSession(str(ROOT/'app/src/main/assets/models/digits_crnn.onnx'),providers=['CPUExecutionProvider'])
    records=[]
    for base in [r for r in rows if r['variant']=='runtime']:
        key=(base['page'],base['row'],base['column'])
        stem='_'.join(key)+('' if key[0] in ('trace','reference') else '_0_0')
        def load(v):
            return np.frombuffer((ROOT/f'.cache/kotlin-weighted/reader/{stem}_{v}.f32').read_bytes(),dtype='>f4').astype(np.float32).reshape(32,128)
        a=load('runtime')
        for variant in VARIANTS:
            b=load(variant);candidate=idx[*key,variant]
            status=('regression' if base['correct']=='True' else 'improvement') if base['correct']!=candidate['correct'] else ('both_correct' if base['correct']=='True' else 'both_wrong')
            for start,end in BANDS:
                for direction,host,donor in [('candidate_band_in_baseline',a,b),('baseline_band_in_candidate',b,a)]:
                    x=patch(host,donor,start,end)
                    logits=session.run(None,{session.get_inputs()[0].name:x[None,None]})[0][0]
                    raw=''.join(s['label'] for s in greedy_spans(log_probs(logits)) if s['label']!='blank')
                    ref=base if direction=='candidate_band_in_baseline' else candidate
                    host_raw=ref['raw'].translate(str.maketrans('۰۱۲۳۴۵۶۷۸۹','0123456789'))
                    delta=float(np.abs(host[:,start:end]-donor[:,start:end]).sum())
                    if delta==0:assert raw==host_raw
                    records.append(dict(page=key[0],row=key[1],column=key[2],variant=variant,status=status,
                        expected=base['expected'],start=start,end=end,direction=direction,raw=raw,
                        host_raw=host_raw,changed=raw!=host_raw,raw_exact=raw==base['expected'],band_l1_delta=delta))
    assert len(records)==334*2*4*2
    summary=[]
    for variant in VARIANTS:
        for start,end in BANDS:
            for direction in ('candidate_band_in_baseline','baseline_band_in_candidate'):
                group=[r for r in records if (r['variant'],r['start'],r['direction'])==(variant,start,direction)]
                summary.append(dict(variant=variant,start=start,end=end,direction=direction,n=len(group),
                    raw_exact=sum(r['raw_exact'] for r in group),changed=sum(r['changed'] for r in group),
                    raw_improvements=sum(r['raw_exact'] and r['host_raw']!=r['expected'] for r in group),
                    raw_regressions=sum(not r['raw_exact'] and r['host_raw']==r['expected'] for r in group)))
    out=ROOT/'reports/persian-components/region-audit';out.mkdir(exist_ok=True)
    for name,data in [('interventions.csv',records),('summary.csv',summary),('regressions.csv',[r for r in records if r['status']=='regression'])]:
        with (out/name).open('w') as f:
            w=csv.DictWriter(f,fieldnames=list(data[0]));w.writeheader();w.writerows(data)
    (out/'provenance.json').write_text(json.dumps(dict(n=len(records),bands=BANDS,input_results_sha256=hashlib.sha256(source.read_bytes()).hexdigest(),scope='Previously seen Persian cells. Reciprocal tensor patches, no renormalization; raw exact, no parser. Synthetic seams and model receptive field preclude pixel-level causal conclusions. Not a deployment candidate.'),indent=2))
    print(json.dumps(summary,indent=2))


if __name__=='__main__':main()
