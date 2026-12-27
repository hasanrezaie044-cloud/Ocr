"""Tests for the training side of the OCR system.

Run with:  cd tools/training && python -m pytest -q

They cover the parts that make the dataset trustworthy — normalisation parity
with the Android collector, duplicate handling, document-level splitting, the
promotion rule — and the parts that make the trainer real: a forward pass, CTC
targets, ONNX export and an end-to-end run on a tiny corpus.

The torch-dependent tests skip themselves when torch is not installed, so the
pure-Python half still runs on a machine without it.
"""
from __future__ import annotations

import io
import json
import math
import os
import subprocess
import sys
import zipfile

import pytest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

import dataset as dsmod       # noqa: E402
import metrics as M           # noqa: E402
import persian_norm as pn     # noqa: E402
import ctc_decoding as CTCD   # noqa: E402


# ------------------------------------------------------------------ fixtures


def make_png_bytes(text: str = "x") -> bytes:
    """A minimal valid PNG, different for different text (so hashes differ)."""
    from PIL import Image, ImageDraw

    img = Image.new("L", (64, 24), 255)
    d = ImageDraw.Draw(img)
    d.text((2, 4), text, fill=0)
    buf = io.BytesIO()
    img.save(buf, format="PNG")
    return buf.getvalue()


def sample(i, text, category="text", group="doc-1", image=None, verified=True, split=None):
    return dsmod.Sample(
        id=str(i), raw_text=text, canonical="", category=category, group=group,
        file=f"samples/train/{i}.png", image=image if image is not None else make_png_bytes(str(i)),
        verified=verified, split=split,
    )


# ------------------------------------------------------------------- policy


def test_normalisation_matches_the_android_fixture():
    cases = pn.load_fixture()
    assert len(cases) >= 10
    for c in cases:
        assert pn.normalize(c["raw"]) == c["expected"], c["why"]


def test_normalisation_is_idempotent():
    for c in pn.load_fixture():
        once = pn.normalize(c["raw"])
        assert pn.normalize(once) == once


def test_check_rules_per_category():
    assert pn.check("۱۴۰۵/۰۷/۱۴", "date")[0]
    assert not pn.check("۱۴۰۵/۱۳/۰۱", "date")[0]
    assert not pn.check("۱۴۰۵/۷/۱۴", "date")[0]
    ok, canonical, _ = pn.check("1405/07/14", "date")
    assert ok and canonical == "۱۴۰۵/۰۷/۱۴"
    assert pn.check("۱۲ab", "digits")[0] is False
    assert pn.check("1205", "digits")[1] == "۱۲۰۵"
    assert not pn.check("---", "text")[0]


# ---------------------------------------------------------------- dataset


def test_unverified_and_imageless_are_rejected():
    rows = [sample(1, "فولاد"), sample(2, "اصفهان", verified=False)]
    rows.append(dsmod.Sample(id="3", raw_text="بهارستان", canonical="", category="text",
                             group="doc-1", file=None, image=None))
    kept, rejected, _ = dsmod.validate(rows)
    assert len(kept) == 1
    assert {r.id for r in rejected} == {"2", "3"}


def test_duplicate_images_and_transcripts_are_dropped():
    img = make_png_bytes("same")
    rows = [
        sample(1, "فولاد", image=img),
        sample(2, "فولاد", image=img),          # same bytes
        sample(3, "اصفهان"),
        sample(4, "اصفهان"),                    # same transcript, same document
        sample(5, "اصفهان", group="doc-2"),     # another document: legitimate
    ]
    kept, _, dups = dsmod.validate(rows)
    assert len(dups) == 2
    assert {s.id for s in kept} == {"1", "3", "5"}


def test_split_never_splits_a_document():
    rows = []
    for doc in range(8):
        for i in range(4):
            rows.append(sample(f"{doc}-{i}", f"واژه{doc}{i}", group=f"doc-{doc}"))
    ds = dsmod.build(rows)
    sides = {}
    for s in ds.all_rows():
        sides.setdefault(s.group, set()).add(s.split)
    assert len(sides) == 8
    assert all(len(v) == 1 for v in sides.values())
    assert ds.test and ds.validation and ds.train


def test_a_leaky_manifest_split_is_recomputed():
    rows = []
    for doc in range(6):
        for i in range(3):
            rows.append(sample(f"{doc}-{i}", f"واژه{doc}{i}", group=f"doc-{doc}",
                               split="test" if i == 0 else "train"))
    ds = dsmod.build(rows)
    assert any("leaked" in w for w in ds.warnings)
    sides = {}
    for s in ds.all_rows():
        sides.setdefault(s.group, set()).add(s.split)
    assert all(len(v) == 1 for v in sides.values())


def test_a_single_document_cannot_make_a_test_set():
    rows = [sample(i, f"واژه{i}") for i in range(5)]
    ds = dsmod.build(rows)
    assert not ds.test and not ds.validation
    assert any("three documents" in w for w in ds.warnings)


def test_target_filter_keeps_models_separate():
    rows = [sample(1, "فولاد", "text"), sample(2, "۱۴۰۵/۰۷/۱۴", "date"), sample(3, "۱۲۳۴", "digits")]
    text_ds = dsmod.build(rows, target="text")
    digits_ds = dsmod.build(rows, target="digits")
    assert [s.category for s in text_ds.all_rows()] == ["text"]
    assert {s.category for s in digits_ds.all_rows()} == {"date", "digits"}


def test_reading_a_zip_export_round_trip(tmp_path):
    img = make_png_bytes("zip")
    rows = [{"id": "1", "file": "samples/train/1.png", "text": "علي", "category": "text",
             "group": "doc-1", "split": "train"}]
    zpath = tmp_path / "ds.zip"
    with zipfile.ZipFile(zpath, "w") as z:
        z.writestr("manifest.json", json.dumps({"schema": 1, "source": "app"}))
        z.writestr("samples.jsonl", "\n".join(json.dumps(r) for r in rows))
        z.writestr("samples/train/1.png", img)
    manifest, samples = dsmod.read_dataset(str(zpath))
    assert manifest["source"] == "app"
    assert len(samples) == 1
    assert samples[0].image == img
    kept, _, _ = dsmod.validate(samples)
    assert kept[0].canonical == "علی"


# ---------------------------------------------------------------- metrics


def test_cer_and_wer_are_micro_averaged():
    pairs = [M.Pair("سلام", "سلام"), M.Pair("کتاب", "کتب")]
    assert M.cer(pairs) == pytest.approx(1 / 8)       # 1 edit over 8 characters
    assert M.wer(pairs) == pytest.approx(1 / 2)       # 1 word over 2 words
    assert M.exact(pairs) == pytest.approx(0.5)


def test_edit_distance_handles_persian_graphemes():
    assert M.edit_distance("۱۴۰۵", "۱۴۰۹") == 1
    assert M.edit_distance("", "اب") == 2
    assert M.edit_distance("می‌رود", "میرود") == 1     # the half-space is a character
    assert M.edit_distance("123", "1234") == 1         # insertions affect the digit error rate


def test_identifier_ground_truth_keeps_leading_zeros():
    assert M.canonical_digit_truth("٠٠٤٣٩", preserve_leading_zeros=True) == "00439"
    assert M.canonical_digit_truth("٠٠٤٣٩") == "439"


def test_prefix_beam_search_can_differ_from_framewise_argmax():
    probabilities = [
        [0.337, 0.328, 0.335],
        [0.154, 0.048, 0.799],
        [0.306, 0.677, 0.017],
        [0.474, 0.032, 0.494],
    ]
    logits = [[math.log(p) for p in frame] for frame in probabilities]

    assert CTCD.greedy_decode(logits) == "101"
    assert CTCD.prefix_beam_decode(logits) == "10"


def test_prefix_beam_search_requires_blank_between_repeated_digits():
    logits = [[8.0, -8.0, -8.0], [-8.0, 8.0, -8.0],
              [8.0, -8.0, -8.0], [-8.0, 8.0, -8.0],
              [8.0, -8.0, -8.0]]

    assert CTCD.prefix_beam_decode(logits) == "00"


def test_evaluate_reports_per_category_and_named_metrics():
    pairs = [
        M.Pair("۱۴۰۵/۰۷/۱۴", "۱۴۰۵/۰۷/۱۴", "date"),
        M.Pair("۱۴۰۵/۰۷/۱۵", "۱۴۰۵/۰۷/۱۲", "date"),
        M.Pair("۱۵۰۰۰۰", "۱۵۰۰۰۰", "amount"),
        M.Pair("فولاد", "فولاد", "text"),
    ]
    out = M.evaluate(pairs)
    assert out["test_samples"] == 4
    assert out["dates_exact"] == pytest.approx(0.5)
    assert out["amounts_exact"] == pytest.approx(1.0)
    assert out["text_exact"] == pytest.approx(1.0)
    assert out["cer"] > 0


# ------------------------------------------------------------------- gate


def test_gate_blocks_models_without_enough_test_data():
    decision = M.gate({"cer": 0.1, "test_samples": 3}, None)
    assert not decision["promote"]
    assert any("test data" in r for r in decision["reasons"])


def test_gate_blocks_an_unusable_cer_even_as_the_first_model():
    decision = M.gate({"cer": 0.95, "test_samples": 100}, None)
    assert not decision["promote"]
    assert any("ceiling" in r for r in decision["reasons"])


def test_gate_promotes_the_first_usable_model_with_a_note():
    decision = M.gate({"cer": 0.2, "test_samples": 100}, None)
    assert decision["promote"]
    assert decision["notes"]


def test_gate_requires_a_real_cer_gain():
    base = {"cer": 0.20, "test_samples": 100}
    assert M.gate({"cer": 0.19, "test_samples": 100}, base)["promote"]
    assert not M.gate({"cer": 0.198, "test_samples": 100}, base)["promote"]
    assert not M.gate({"cer": 0.25, "test_samples": 100}, base)["promote"]


def test_gate_blocks_a_text_model_that_breaks_dates():
    base = {"cer": 0.20, "test_samples": 100, "dates_exact": 0.9}
    candidate = {"cer": 0.10, "test_samples": 100, "dates_exact": 0.7}
    decision = M.gate(candidate, base)
    assert not decision["promote"]
    assert any("dates_exact" in r for r in decision["reasons"])


# ------------------------------------------------------------ the trainer


try:
    import torch
except ImportError:          # the fast CI job does not install torch
    torch = None

needs_torch = pytest.mark.skipif(torch is None, reason="torch is not installed")


@pytest.mark.slow
@needs_torch
def test_model_forward_shape_and_ctc_targets():
    from text_model import TARGET_SHAPES, TextCRNN, build_charset, decode, encode

    h, w = TARGET_SHAPES["digits"]
    model = TextCRNN(n_classes=11, width=w, height=h)
    x = torch.zeros(2, 1, h, w)
    logits = model(x)
    assert logits.shape[0] == 2
    assert logits.shape[2] == 11
    assert logits.shape[1] >= 8
    charset = build_charset(["۱۴۰۵"], "digits")
    ids = encode("۱۴۰۵", charset)
    assert ids and all(0 <= i < len(charset) for i in ids)
    assert decode(logits[0], charset) == "" or isinstance(decode(logits[0], charset), str)


@pytest.mark.slow
@needs_torch
def test_onnx_export_has_the_interface_the_app_loads(tmp_path):
    from text_model import TextCRNN, export_onnx

    model = TextCRNN(n_classes=11, width=128, height=32)
    path = tmp_path / "m.onnx"
    export_onnx(model, str(path))
    assert path.exists() and path.stat().st_size > 1000

    import onnx

    graph = onnx.load(str(path))
    input_shape = [d.dim_value for d in graph.graph.input[0].type.tensor_type.shape.dim]
    assert input_shape[1] == 1
    assert input_shape[2] == 32
    assert input_shape[3] == 128


@pytest.mark.slow
@needs_torch
def test_end_to_end_training_writes_a_model(tmp_path):
    """One epoch on a tiny synthetic corpus: the whole path, for real."""
    corpus = tmp_path / "corpus"
    subprocess.run(
        [sys.executable, os.path.join(HERE, "synth_lines.py"), "--out", str(corpus),
         "--docs", "5", "--lines-per-doc", "10", "--fonts", os.path.join(HERE, "..", "fonts")],
        check=True,
    )
    out = tmp_path / "run"
    code = subprocess.run(
        [sys.executable, os.path.join(HERE, "train_text.py"), "--dataset", str(corpus),
         "--target", "digits", "--out", str(out), "--epochs", "1", "--batch", "8",
         "--min-train", "5"],
        capture_output=True, text=True,
    )
    assert code.returncode == 0, code.stdout + code.stderr
    for name in ("best.pt", "model.onnx", "charset.txt", "model_card.json", "evaluation.json"):
        assert (out / name).exists(), name
    card = json.loads((out / "model_card.json").read_text(encoding="utf-8"))
    assert card["metrics"]["test_samples"] >= 1
    assert "cer" in card["metrics"]


@pytest.mark.slow
@needs_torch
def test_training_refuses_a_dataset_that_is_too_small(tmp_path):
    corpus = tmp_path / "corpus"
    subprocess.run(
        [sys.executable, os.path.join(HERE, "synth_lines.py"), "--out", str(corpus),
         "--docs", "2", "--lines-per-doc", "4", "--fonts", os.path.join(HERE, "..", "fonts")],
        check=True,
    )
    out = tmp_path / "run"
    code = subprocess.run(
        [sys.executable, os.path.join(HERE, "train_text.py"), "--dataset", str(corpus),
         "--target", "text", "--out", str(out), "--epochs", "1", "--min-train", "500"],
        capture_output=True, text=True,
    )
    assert code.returncode == 2
    assert (out / "REFUSED.txt").exists()
    assert not (out / "model_card.json").exists(), "a refused run must not write a card"
