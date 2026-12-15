"""Fixed, page-level script-evidence routing diagnostic; never installed in app.
Uses only raw recognizer text/confidence from first three rows to choose a page route.
No labels, filename hints, or per-cell answer/confidence competition in selector.
"""
import csv
import json
import math
from collections import defaultdict
from pathlib import Path
ROOT=Path(__file__).resolve().parents[2]


def script_route(observations):
    latin=persian=0;cells=0
    for row,raw,confidence in observations:
        if row>3 or not math.isfinite(confidence) or confidence<.90:continue
        text=raw.strip()
        if not text or any(c not in '0123456789۰۱۲۳۴۵۶۷۸۹٠١٢٣٤٥٦٧٨٩' for c in text):continue
        cells+=1
        latin+=sum(c in '0123456789' for c in text)
        persian+=sum(c in '۰۱۲۳۴۵۶۷۸۹٠١٢٣٤٥٦٧٨٩' for c in text)
    total=latin+persian
    # Fixed before scoring, not optimized against these pages.
    route='text' if cells>=3 and total>=12 and latin/total>=.95 else 'digits'
    return dict(route=route,evidence_cells=cells,latin_characters=latin,persian_characters=persian,limits='Digit fallback is not proof of Persian script; insufficient evidence stays on existing route')


def main():
    report=ROOT/'reports/preprocessing-parity/fresh'
    rows=list(csv.DictReader((report/'exact-paddle.csv').open()))
    groups=defaultdict(list)
    for r in rows:groups[r['page']].append(r)
    decisions={page:script_route([(int(r['row']),r['kotlin_prep_raw'],float(r['kotlin_prep_confidence'])) for r in group]) for page,group in groups.items()}
    summary={};outputs=[]
    for page,group in groups.items():
        decision=decisions[page];use_text=decision['route']=='text'
        correct=regressed=improved=0
        for r in group:
            original=r['digit_model_correct']=='True'
            selected=(r['kotlin_prep_correct']=='True') if use_text else original
            correct+=selected;improved+=not original and selected;regressed+=original and not selected
            outputs.append(r|dict(route=decision['route'],routed_correct=selected))
        summary[page]=decision|dict(n=len(group),digit_correct=sum(r['digit_model_correct']=='True' for r in group),routed_correct=correct,improved=improved,regressed=regressed)
    with (report/'routing.csv').open('w') as f:
        writer=csv.DictWriter(f,fieldnames=list(outputs[0]));writer.writeheader();writer.writerows(outputs)
    (report/'routing.json').write_text(json.dumps(dict(summary=summary,limits='Previously observed pages. Script is inferred from recognizer output, not a validated image-script classifier. No auto-correction or Android routing deployed. Raw text-model strings have no numeric confidence gate.'),indent=2))
    print(json.dumps(summary,indent=2))


if __name__=='__main__':main()
