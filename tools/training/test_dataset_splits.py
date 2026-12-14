"""Deterministic, document-isolated splits and test-only promotion regression tests."""
from pathlib import Path
import json
import sys

sys.path.insert(0, str(Path(__file__).resolve().parent))
import dataset as D
import gate_check
import metrics as M


def rows(documents=20, per_document=5, split='train'):
    return [D.Sample(id=str(d * per_document + i), raw_text=str(1000 + d * per_document + i),
                     canonical='', category='digits', group=f'document-{d}', split=split,
                     image=f'unique-image-{d}-{i}'.encode())
            for d in range(documents) for i in range(per_document)]


def mapping(ds):
    return {row.id: row.split for row in ds.all_rows()}


def test_70_15_15_even_when_manifest_claims_everything_is_training():
    ds = D.build(rows(), target='digits')
    assert [len(ds.train), len(ds.validation), len(ds.test)] == [70, 15, 15]
    assert D.split_counts(ds) == 'Train: 70, Val: 15, Test: 15'
    assert not D.training_problems(ds)


def test_deterministic_across_input_order_and_fixed_seed():
    original = rows()
    assert mapping(D.build(original, seed=20260714)) == mapping(D.build(list(reversed(rows())), seed=20260714))
    assert mapping(D.build(rows(), seed=1)) != mapping(D.build(rows(), seed=2))


def test_no_document_or_sample_crosses_split_boundaries():
    ds = D.build(rows())
    groups = [{s.group for s in side} for side in (ds.train, ds.validation, ds.test)]
    ids = [{s.id for s in side} for side in (ds.train, ds.validation, ds.test)]
    for sides in (groups, ids):
        assert not (sides[0] & sides[1] or sides[0] & sides[2] or sides[1] & sides[2])


def test_weighted_split_targets_samples_not_number_of_documents():
    samples = rows(1, 70) + [D.Sample(id=f'small-{i}', raw_text=str(3000+i), canonical='',
                                   category='digits', group=f'small-{i}', image=f'small-{i}'.encode())
                            for i in range(30)]
    ds = D.build(samples)
    assert [len(ds.train), len(ds.validation), len(ds.test)] == [70, 15, 15]


def test_two_documents_are_refused_without_leaking_samples():
    ds = D.build(rows(2, 20))
    assert len(ds.all_rows()) == 40
    assert not ds.test and not ds.validation
    assert any('three independent documents' in problem and 'Lab' in problem for problem in D.training_problems(ds))


def test_minimum_twenty_usable_samples_is_required_after_filtering():
    ds = D.build(rows(4, 4))
    assert any('dataset too small for a test split' in p for p in D.training_problems(ds))
    assert not D.training_problems(D.build(rows(4, 5)))
    samples = rows(4, 5)
    samples[0].verified = False
    assert any('dataset too small' in p for p in D.training_problems(D.build(samples)))


def test_cli_logs_counts_and_actionable_failure_and_writes_report(tmp_path, capsys, monkeypatch):
    monkeypatch.setattr(D, 'read_dataset', lambda path: ({}, rows(3, 3)))
    report = tmp_path / 'report.json'
    assert D.main(['ignored.zip', '--target', 'digits', '--json', str(report)]) == 1
    output = capsys.readouterr().out
    assert 'Train:' in output and 'Val:' in output and 'Test:' in output
    assert 'dataset too small for a test split - please add more samples via the Lab' in output
    assert json.loads(report.read_text())['problems']


def gate_fixture(tmp_path, test, validation=None):
    (tmp_path / 'model_card.json').write_text(json.dumps({'gate': {'promote': True}}))
    (tmp_path / 'evaluation.json').write_text(json.dumps({'test': test, 'validation': validation, 'baseline': None}))
    return ['--run', str(tmp_path)]


def test_gate_never_substitutes_validation_for_missing_test(tmp_path, capsys):
    args = gate_fixture(tmp_path, None, {'test_samples': 100, 'cer': 0.0})
    assert gate_check.main(args) == 1
    assert 'Test set is empty' in capsys.readouterr().err


def test_gate_recomputes_using_test_not_validation_or_saved_promote_flag(tmp_path):
    args = gate_fixture(tmp_path, {'test_samples': 30, 'cer': 0.9}, {'test_samples': 100, 'cer': 0.0})
    assert gate_check.main(args) == 1


def test_gate_does_not_reduce_minimum_test_count(tmp_path, capsys):
    args = gate_fixture(tmp_path, {'test_samples': 15, 'cer': 0.0})
    assert gate_check.main(args) == 1
    assert '15 < 30' in capsys.readouterr().err
    assert not M.gate({'test_samples': 15, 'cer': 0.0}, None)['promote']


def test_gate_accepts_valid_test_evaluation_independent_of_validation(tmp_path):
    args = gate_fixture(tmp_path, {'test_samples': 30, 'cer': 0.2}, {'test_samples': 100, 'cer': 1.0})
    assert gate_check.main(args) == 0


def test_training_selects_checkpoint_on_validation_then_evaluates_test_only():
    source = (Path(__file__).parent / 'train_text.py').read_text()
    assert 'val = evaluate(model, ds.validation,' in source
    assert 'charset = build_charset([s.canonical for s in train]' in source
    assert source.index('test = evaluate(model, ds.test,') > source.index('load_checkpoint(best_path)')
    assert 'M.gate(test, baseline_card) if test else None' in source
    assert 'test or validation' not in source
