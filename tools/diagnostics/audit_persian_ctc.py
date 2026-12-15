"""Read cached logits; exact CTC sequence probability, not a new decoder/policy."""
import csv
import json
import math
import struct
from pathlib import Path
import numpy as np

ROOT = Path(__file__).resolve().parents[2]


def log_probs(logits):
    a = np.asarray(logits, dtype=np.float64)
    if a.ndim != 2 or a.shape[1] != 11 or not np.isfinite(a).all():
        raise ValueError('expected finite T x 11 logits')
    a = a - a.max(axis=1, keepdims=True)
    return a - np.log(np.exp(a).sum(axis=1, keepdims=True))


def sequence_logp(lp, text):
    """Sum every valid CTC path for a specified digit sequence (blank=0)."""
    if any(c not in '0123456789' for c in text):
        raise ValueError('ASCII digit sequence required')
    states = [0]
    for c in text:
        states.extend((int(c)+1, 0))
    prev = np.full(len(states), -np.inf)
    prev[0] = 0.
    for frame in lp:
        cur = np.full(len(states), -np.inf)
        for j, label in enumerate(states):
            sources = [prev[j]]
            if j:
                sources.append(prev[j-1])
            if j > 1 and label != 0 and label != states[j-2]:
                sources.append(prev[j-2])
            cur[j] = np.logaddexp.reduce(sources) + frame[label]
        prev = cur
    return float(np.logaddexp(prev[-1], prev[-2])) if text else float(prev[0])


def greedy_spans(lp):
    best = lp.argmax(axis=1)
    spans = []
    for t, label in enumerate(best):
        label = int(label)
        if t and label == int(best[t-1]):
            spans[-1]['end_exclusive'] = t+1
        else:
            spans.append(dict(start=t,end_exclusive=t+1,label='blank' if label==0 else str(label-1),entry_probability=float(np.exp(lp[t,label]))))
    return spans


def main():
    reference = list(csv.DictReader((ROOT/'reports/persian-components/kotlin/results.csv').open()))
    idx = {(r['page'],r['row'],r['column'],r['variant']):r for r in reference}
    changes = list(csv.DictReader((ROOT/'reports/persian-components/regression-audit/disagreements.csv').open()))
    keys = sorted({(r['page'],r['row'],r['column']) for r in changes if r['status']=='regression'})
    records = []
    for page,row,column in keys:
        for variant in ('runtime','box_cv_compatible','gaussian_cv_compatible'):
            ref = idx[page,row,column,variant]
            key = f'{page}_{row}_{column}' + ('' if page in ('trace','reference') else '_0_0')
            path = ROOT/f'.cache/kotlin-weighted/reader/{key}_{variant}.logits'
            data = path.read_bytes(); t,c = struct.unpack('>ii',data[:8])
            a = np.frombuffer(data[8:],dtype='>f4').reshape(t,c)
            lp = log_probs(a); spans = greedy_spans(lp)
            decoded = ''.join(s['label'] for s in spans if s['label']!='blank')
            raw = ref['raw'].translate(str.maketrans('۰۱۲۳۴۵۶۷۸۹','0123456789'))
            assert decoded == raw, (key,variant,decoded,raw)
            expected_logp = sequence_logp(lp,ref['expected'])
            decoded_logp = sequence_logp(lp,decoded)
            records.append(dict(page=page,row=row,column=column,variant=variant,expected=ref['expected'],raw=decoded,
                correct=ref['correct'],frames=t,expected_logp=expected_logp,decoded_logp=decoded_logp,
                log_ratio_expected_to_decoded=expected_logp-decoded_logp,
                greedy_spans=spans))
    out = ROOT/'reports/persian-components/ctc-audit';out.mkdir(exist_ok=True)
    (out/'paths.json').write_text(json.dumps(records,indent=2))
    with (out/'sequences.csv').open('w') as f:
        fields = [k for k in records[0] if k!='greedy_spans']
        writer = csv.DictWriter(f,fieldnames=fields);writer.writeheader()
        writer.writerows({k:r[k] for k in fields} for r in records)
    print(json.dumps([{k:v for k,v in r.items() if k!='greedy_spans'} for r in records],indent=2))


if __name__=='__main__':
    main()
