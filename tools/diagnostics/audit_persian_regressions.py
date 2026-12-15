"""Descriptive audit only; no selection thresholds, inference or production changes."""
import csv
import json
import math
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
VARIANTS = ('box_cv_compatible', 'gaussian_cv_compatible')
OFFSETS = ((0, 0), (-2, 0), (2, 0), (0, -2), (0, 2))


def edit_kind(expected, actual):
    """Classify a single insertion/deletion exactly; otherwise avoid guessing."""
    if expected == actual:
        return 'equal'
    if len(actual) == len(expected) + 1 and any(actual[:i] + actual[i+1:] == expected for i in range(len(actual))):
        return 'single_insertion'
    if len(expected) == len(actual) + 1 and any(expected[:i] + expected[i+1:] == actual for i in range(len(expected))):
        return 'single_deletion'
    if len(actual) == len(expected):
        return 'substitution'
    return 'other'


def index_rows(rows):
    index = {}
    for r in rows:
        assert math.isfinite(float(r['confidence']))
        key = (r['page'], r['row'], r['column'], int(r['dx']), int(r['dy']), r['variant'])
        assert key not in index, key
        index[key] = r
    return index


def main():
    rows = list(csv.DictReader((ROOT/'reports/persian-components/kotlin-stress/results.csv').open()))
    idx = index_rows(rows)
    changes, summary = [], {}
    for variant in VARIANTS:
        nominal = [r for r in rows if r['variant'] == variant and r['dx'] == r['dy'] == '0']
        tally = dict(disagreements=0, improvements=0, regressions=0, both_wrong=0,
                     higher_confidence_correct=0, confidence_ties=0,
                     regressions_uncertain=0, regressions_stable_all_offsets=0,
                     regressions_without_offset_controls=0)
        # Counterfactual diagnostic only: choosing by confidence is not a proposed policy.
        max_conf_correct = 0
        for r in nominal:
            key = (r['page'], r['row'], r['column'])
            b = idx[*key, 0, 0, 'runtime']
            winner = r if float(r['confidence']) > float(b['confidence']) else b
            max_conf_correct += winner['normalized'] == r['expected']
            if r['normalized'] == b['normalized']:
                continue
            status = ('regression' if b['correct'] == 'True' else 'improvement') if b['correct'] != r['correct'] else 'both_wrong'
            tally['disagreements'] += 1
            tally[{'regression':'regressions', 'improvement':'improvements', 'both_wrong':'both_wrong'}[status]] += 1
            tally['higher_confidence_correct'] += winner['normalized'] == r['expected']
            tally['confidence_ties'] += r['confidence'] == b['confidence']
            available = [idx[*key, dx, dy, variant] for dx, dy in OFFSETS if (*key, dx, dy, variant) in idx]
            stable = len(available) == 5 and all(a['normalized'] == r['normalized'] for a in available)
            if status == 'regression':
                tally['regressions_uncertain'] += r['uncertain'] == 'true'
                tally['regressions_stable_all_offsets'] += stable
                tally['regressions_without_offset_controls'] += len(available) != 5
            changes.append(dict(page=r['page'], row=r['row'], column=r['column'], variant=variant,
                expected=r['expected'], status=status, baseline_raw=b['raw'], baseline=b['normalized'],
                candidate_raw=r['raw'], candidate=r['normalized'], baseline_confidence=b['confidence'],
                candidate_confidence=r['confidence'], candidate_uncertain=r['uncertain'],
                edit=edit_kind(r['expected'], r['normalized']),
                raw_edit=edit_kind(r['expected'], r['raw'].translate(str.maketrans('۰۱۲۳۴۵۶۷۸۹٠١٢٣٤٥٦٧٨٩','01234567890123456789'))), offsets_tested=len(available),
                candidate_stable_all_five=stable,
                offsets_correct=sum(a['correct']=='True' for a in available),
                offset_predictions=json.dumps([dict(dx=a['dx'],dy=a['dy'],raw=a['raw'],normalized=a['normalized'],confidence=a['confidence']) for a in available],ensure_ascii=False)))
        tally['counterfactual_max_confidence_correct_of_334'] = max_conf_correct
        summary[variant] = tally
    out = ROOT/'reports/persian-components/regression-audit'
    out.mkdir(exist_ok=True)
    with (out/'disagreements.csv').open('w') as f:
        writer = csv.DictWriter(f, fieldnames=list(changes[0])); writer.writeheader(); writer.writerows(changes)
    (out/'summary.json').write_text(json.dumps(summary, indent=2))
    print(json.dumps(summary, indent=2))


if __name__ == '__main__':
    main()
