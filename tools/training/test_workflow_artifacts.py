"""Regression tests for the training -> evaluate -> publish artifact contract."""
from pathlib import Path
import os
import subprocess
import sys

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent))
import verify_onnx

ROOT = Path(__file__).resolve().parents[2]
TRAIN = ROOT / '.github/workflows/ocr-train.yml'
PUBLISH = ROOT / '.github/workflows/ocr-model-publish.yml'
RUNS = '${{ github.workspace }}/artifacts/runs/'


def step(text, name):
    """Read a named step without an additional YAML dependency in the fast job."""
    rest = text.split(f'      - name: {name}\n', 1)[1]
    return rest.split('\n      - ', 1)[0].split('\n  evaluate:', 1)[0]


def test_model_upload_has_single_root_and_separate_diagnostics():
    text = TRAIN.read_text()
    upload = step(text, 'Upload trained run')
    assert f'path: {RUNS}' in upload
    assert 'if-no-files-found: error' in upload
    assert 'runner.temp' not in upload
    assert 'if: always()' not in upload  # a failed training run is diagnostics only
    assert 'name: training-diagnostics' in step(text, 'Upload training diagnostics')
    assert '--out "$GITHUB_WORKSPACE/artifacts/runs/${TARGET}"' in step(text, 'Train')
    assert 'needs: [validate, train]' in text


@pytest.mark.parametrize('workflow', [TRAIN, PUBLISH])
def test_consumers_download_to_the_same_root(workflow):
    text = workflow.read_text()
    assert f'name: training-run\n          path: {RUNS}' in text
    assert text.index('name: Ensure ONNX model exists') < text.index('python tools/training/verify_onnx.py')
    assert 'RUN="$GITHUB_WORKSPACE/artifacts/runs/${TARGET}"' in text


@pytest.mark.parametrize('workflow,name', [
    (TRAIN, 'Verify model was created'),
    (TRAIN, 'Ensure ONNX model exists'),
    (PUBLISH, 'Ensure ONNX model exists'),
])
@pytest.mark.parametrize('target', ['digits', 'text'])
def test_guards_fail_on_missing_or_incomplete_artifact_and_accept_complete(tmp_path, workflow, name, target):
    code = step(workflow.read_text(), name).split('        run: |\n', 1)[1]
    code = '\n'.join(line[10:] for line in code.splitlines() if line.startswith('          '))
    env = dict(os.environ, GITHUB_WORKSPACE=str(tmp_path), TARGET=target)
    def run():
        return subprocess.run(['bash', '-c', code], env=env, text=True, capture_output=True)
    assert run().returncode != 0
    folder = tmp_path / 'artifacts/runs' / target
    folder.mkdir(parents=True)
    (folder / 'model.onnx').write_bytes(b'onnx')
    assert run().returncode != 0  # model alone is not enough: charset and card travel with it
    (folder / 'charset.txt').write_text('<blank>\n1\n2\n')
    (folder / 'model_card.json').write_text('{}')
    assert run().returncode == 0


def test_missing_model_still_writes_actionable_report_in_new_directory(tmp_path):
    report = tmp_path / 'not-created-yet/verify.json'
    assert verify_onnx.main(['--model', str(tmp_path / 'model.onnx'), '--report', str(report)]) == 1
    assert 'model file is missing' in report.read_text()
    assert 'upload/download' in report.read_text()


def test_missing_charset_is_reported_before_loading_runtime(tmp_path):
    model = tmp_path / 'model.onnx'
    model.write_bytes(b'not-a-real-graph')
    result = verify_onnx.verify(str(model), str(tmp_path / 'charset.txt'))
    assert not result['ok']
    assert 'charset file is missing' in result['problems'][0]
