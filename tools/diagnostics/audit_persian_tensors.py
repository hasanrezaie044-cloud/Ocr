"""Fixed tensor interpolation sensitivity audit; no parser or deployment candidate."""
import csv
import hashlib
import json
from pathlib import Path
import numpy as np
import onnxruntime as ort
from audit_persian_ctc import log_probs, greedy_spans

ROOT=Path(__file__).resolve().parents[2]
ALPHAS=(0.,.25,.5,.75,1.)
VARIANTS=('box_cv_compatible','gaussian_cv_compatible')


def tensor_metrics(a,b):
    a=np.asarray(a);b=np.asarray(b)
    if a.shape!=(32,128) or b.shape!=a.shape or not np.isfinite(a).all() or not np.isfinite(b).all():
        raise ValueError('finite 32x128 tensors required')
    def describe(x):
        yy,xx=np.nonzero(x>0)
        mass=float(x.sum())
        return dict(mass=mass,bbox_positive=[int(xx.min()),int(yy.min()),int(xx.max()+1),int(yy.max()+1)] if len(xx) else None,
                    centroid_x=float((x*np.arange(128)[None,:]).sum()/mass) if mass else None,
                    centroid_y=float((x*np.arange(32)[:,None]).sum()/mass) if mass else None)
    diff=b-a
    return dict(baseline=describe(a),candidate=describe(b),max_abs_delta=float(np.abs(diff).max()),
                mean_abs_delta=float(np.abs(diff).mean()),l1_relative_to_baseline_mass=float(np.abs(diff).sum()/a.sum()) if a.sum() else None)


def blend(a,b,alpha):
    if not 0<=alpha<=1:raise ValueError('alpha out of range')
    # Deliberately no re-normalization or crop manipulation.
    return (a*np.float32(1-alpha)+b*np.float32(alpha)).astype(np.float32)


def main():
    source=ROOT/'reports/persian-components/kotlin/results.csv'
    rows=list(csv.DictReader(source.open()))
    idx={(r['page'],r['row'],r['column'],r['variant']):r for r in rows}
    cases=[r for r in rows if r['variant']=='runtime'];assert len(cases)==334
    session=ort.InferenceSession(str(ROOT/'app/src/main/assets/models/digits_crnn.onnx'),providers=['CPUExecutionProvider'])
    records=[];details=[]
    for base in cases:
        key=(base['page'],base['row'],base['column'])
        stem='_'.join(key)+('' if key[0] in ('reference','trace') else '_0_0')
        def load(v):
            p=ROOT/f'.cache/kotlin-weighted/reader/{stem}_{v}.f32'
            x=np.frombuffer(p.read_bytes(),dtype='>f4').astype(np.float32)
            assert x.size==4096
            return x.reshape(32,128)
        a=load('runtime')
        for variant in VARIANTS:
            candidate=idx[*key,variant];b=load(variant)
            status=('regression' if base['correct']=='True' else 'improvement') if base['correct']!=candidate['correct'] else ('both_correct' if base['correct']=='True' else 'both_wrong')
            if status=='regression':
                details.append(dict(page=key[0],row=key[1],column=key[2],variant=variant,expected=base['expected'],**tensor_metrics(a,b)))
            for alpha in ALPHAS:
                x=blend(a,b,alpha)
                logits=session.run(None,{session.get_inputs()[0].name:x[None,None]})[0][0]
                raw=''.join(s['label'] for s in greedy_spans(log_probs(logits)) if s['label']!='blank')
                # Endpoint parity with actual Kotlin raw; parser intentionally not reimplemented.
                if alpha in (0.,1.):
                    ref=base if alpha==0 else candidate
                    assert raw==ref['raw'].translate(str.maketrans('۰۱۲۳۴۵۶۷۸۹','0123456789')),(key,variant,alpha,raw,ref)
                records.append(dict(page=key[0],row=key[1],column=key[2],variant=variant,status=status,expected=base['expected'],alpha=alpha,raw=raw,raw_exact=raw==base['expected']))
    out=ROOT/'reports/persian-components/tensor-audit';out.mkdir(exist_ok=True)
    with (out/'interpolation.csv').open('w') as f:
        w=csv.DictWriter(f,fieldnames=list(records[0]));w.writeheader();w.writerows(records)
    (out/'regression-metrics.json').write_text(json.dumps(details,indent=2))
    summary={v:{str(alpha):dict(n=334,raw_exact=sum(r['raw_exact'] for r in records if r['variant']==v and r['alpha']==alpha)) for alpha in ALPHAS} for v in VARIANTS}
    (out/'summary.json').write_text(json.dumps(dict(summary=summary,input_results_sha256=hashlib.sha256(source.read_bytes()).hexdigest(),scope='Fixed convex interpolation of normalized tensors, raw exact only; NOT actual preprocessing, not parser accuracy, not a product candidate. Previously seen Persian crops.'),indent=2))
    print(json.dumps(summary,indent=2))


if __name__=='__main__':main()
