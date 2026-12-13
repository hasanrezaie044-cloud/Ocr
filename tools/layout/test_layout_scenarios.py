"""End-to-end regression over generated form pages.

These tests run the *whole* geometry chain the trainer uses — render a page,
threshold it locally, project the ink, pick boundary peaks — and check that the
result still describes the table.  They are the Python half of a two-part
regression suite; the Kotlin half (`DocumentLineQuadTest`, `TableStructureTest`)
covers the parts that live on the phone.

What they catch: a change to the generator, the mask or the peak picker that
quietly makes every page look like a table of the wrong shape.  What they cannot
catch: anything about a real photograph, because there is no photograph here.
That limit is deliberate and is stated in `docs/LAYOUT-TRAINING.md`.
"""
from __future__ import annotations

import json
import subprocess
import sys
from pathlib import Path

import numpy as np
import pytest
from PIL import Image

import features as F
import metrics as M

HERE = Path(__file__).parent


def generate(tmp_path: Path, documents: int, seed: int) -> dict:
    out = tmp_path / f"corpus-{seed}-{documents}"
    subprocess.run(
        [sys.executable, str(HERE / "tablegen.py"), "--out", str(out),
         "--documents", str(documents), "--seed", str(seed)],
        check=True, capture_output=True, text=True,
    )
    return json.loads((out / "manifest.json").read_text(encoding="utf-8")), out


def decode(page_path: Path) -> dict:
    gray = np.asarray(Image.open(page_path).convert("L"), dtype=np.float32)
    mask = F.ink_mask(gray)
    colf, rowf = F.page_features(mask)
    # The projection baseline: no model, only measured ink.  If this stops
    # working, every comparison against a trained model becomes meaningless.
    return {
        "rows": M.baseline_boundaries(rowf[:, 0], tau=0.45),
        "cols": M.baseline_boundaries(colf[:, 0], tau=0.45),
    }


def report(manifest: dict, root: Path) -> dict:
    preds = [decode(root / d["image"]) for d in manifest["documents"]]
    truths = [{"rows": d["rows"], "cols": d["cols"], "merged": d.get("merged", [])}
              for d in manifest["documents"]]
    return M.evaluate(preds, truths, 0.005)


@pytest.fixture(scope="module")
def small_corpus(tmp_path_factory):
    tmp = tmp_path_factory.mktemp("scenarios")
    manifest, root = generate(tmp, 14, 20261211)
    return manifest, root


def test_the_generator_is_deterministic(tmp_path):
    """Same seed, same pages: otherwise no measurement here is reproducible."""
    a, _ = generate(tmp_path, 3, 4242)
    b, _ = generate(tmp_path, 3, 4242)
    assert [d["rows"] for d in a["documents"]] == [d["rows"] for d in b["documents"]]
    assert [d["cols"] for d in a["documents"]] == [d["cols"] for d in b["documents"]]


def test_baseline_geometry_still_finds_the_table(small_corpus):
    manifest, root = small_corpus
    r = report(manifest, root)
    # Floors, not targets: the projection baseline alone, i.e. the non-neural
    # pipeline the learned scorer has to beat.  Measured on this corpus:
    # row F1 0.55-0.59, column F1 0.83-0.85, cells 0.24-0.30, table detection
    # 0.42-0.43.  The floors sit below those values so that a real regression
    # fails while normal seed-to-seed variation does not.
    assert r["table_precision"] >= 0.30, r
    assert r["row_f1"] >= 0.45, r
    assert r["col_f1"] >= 0.70, r
    # Cells need all four boundaries, so this is the lowest number of the four.
    assert r["cell_accuracy"] >= 0.12, r


def test_pages_have_different_shapes(small_corpus):
    """The corpus must not collapse to one table size, or the tests above lie."""
    manifest, _ = small_corpus
    row_counts = {len(d["rows"]) - 1 for d in manifest["documents"]}
    col_counts = {len(d["cols"]) - 1 for d in manifest["documents"]}
    assert len(row_counts) >= 3, row_counts
    assert len(col_counts) >= 3, col_counts
    # And the row heights inside a page are not all equal.
    for d in manifest["documents"][:4]:
        heights = np.diff(d["rows"])
        assert heights.std() > 0.0005, d["image"]


def test_merged_cells_are_generated_and_counted(small_corpus):
    manifest, _ = small_corpus
    merged = [m for d in manifest["documents"] for m in d.get("merged", [])]
    assert merged, "the corpus must contain merged cells to be a layout test"
    kinds = {m["kind"] for m in merged}
    assert kinds <= {"row", "col"}


def test_reading_order_matches_the_kotlin_side():
    """The Kotlin and Python orderings must agree, so this pins the Python one."""
    order = M.rtl_order(3, 4)
    assert order[:4] == [(0, 3), (0, 2), (0, 1), (0, 0)]
    assert order[4] == (1, 3)
    assert len(order) == 12
