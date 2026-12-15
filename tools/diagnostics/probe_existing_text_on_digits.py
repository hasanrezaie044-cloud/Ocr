"""Raw numeric-string diagnostic for EXISTING Paddle asset; no app routing change.
Uses existing Python Paddle smoke helper, not bitwise-validated Android preprocessing.
"""
import csv
import json
from pathlib import Path
import sys
import onnxruntime as ort
import cv2
ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/'tools/training'))
from evaluate_paddle_text import recognize, MODEL


def canonical_numeric(raw):
    text=raw.strip().translate(str.maketrans('۰۱۲۳۴۵۶۷۸۹٠١٢٣٤٥٦٧٨٩','01234567890123456789'))
    # Do not delete punctuation/letters to manufacture a numeric match.
    return str(int(text)) if text and all('0'<=c<='9' for c in text) else ''


def main():
    opts=ort.SessionOptions();opts.intra_op_num_threads=2;opts.inter_op_num_threads=1
    session=ort.InferenceSession(str(MODEL),opts,providers=['CPUExecutionProvider'])
    fixtures=[]
    for r in csv.DictReader((ROOT/'reports/preprocessing-parity/fresh/results.csv').open()):
        if r['variant']!='runtime' or r['page']=='control_trace':continue
        path=ROOT/f".cache/fresh-page-verification/reader/{r['page']}_{r['row']}_{r['column']}_runtime.png"
        fixtures.append((r,path,'fresh_latin'))
    for r in csv.DictReader((ROOT/'reports/preprocessing-parity/results.csv').open()):
        if r['variant']!='runtime' or r['page'] not in ['scan85','trace']:continue
        key=f"{r['page']}_{r['row']}_{r['column']}"+('_0_0' if r['page']=='scan85' else '')
        path=ROOT/f'.cache/preprocessing-parity/reader/{key}_runtime.png'
        fixtures.append((r,path,'previous_persian'))
    rows=[]
    for r,path,group in fixtures:
        image=cv2.imread(str(path),0);assert image is not None,path
        raw=recognize(session,image);norm=canonical_numeric(raw)
        rows.append(dict(group=group,page=r['page'],row=r['row'],column=r['column'],expected=r['expected'],digit_model_normalized=r['normalized'],digit_model_correct=r['correct'],text_model_raw=raw,text_model_numeric=norm,text_model_correct=norm==r['expected']))
    summary={}
    for group in ['fresh_latin','previous_persian']:
        selected=[r for r in rows if r['group']==group]
        summary[group]=dict(n=len(selected),digit_model_correct=sum(r['digit_model_correct']=='True' for r in selected),text_model_correct=sum(r['text_model_correct'] for r in selected),limits='Raw whole-string exact match only; no confidence gates, no per-cell engine selection. Python Paddle smoke preprocessing, not full Android NumericReader.')
    report=ROOT/'reports/preprocessing-parity/fresh'
    with (report/'existing-text-model.csv').open('w') as f:
        writer=csv.DictWriter(f,fieldnames=list(rows[0]));writer.writeheader();writer.writerows(rows)
    (report/'existing-text-model.json').write_text(json.dumps(summary,indent=2))
    print(json.dumps(summary,indent=2))


if __name__=='__main__':main()
