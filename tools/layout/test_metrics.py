"""Regression tests for the layout metrics themselves.

Every number the layout trainer reports is computed here, so an error in these
functions is an error in every conclusion drawn from them — including the CI gate
that refuses to ship a model that did not beat the baseline.  These tests use
hand-computed answers rather than recorded output.

Run: `python -m pytest tools/layout -q`
"""
from __future__ import annotations

import metrics as M


def test_perfect_boundaries_score_one():
    gt = [0.0, 0.1, 0.2, 0.3]
    s = M.boundary_scores([gt], [gt], 0.005)
    assert s["precision"] == 1.0 and s["recall"] == 1.0 and s["f1"] == 1.0
    assert s["true"] == 4


def test_a_boundary_off_by_more_than_tolerance_counts_as_two_errors():
    s = M.boundary_scores([[0.0, 0.1, 0.2]], [[0.0, 0.1, 0.5]], 0.005)
    assert s["tp"] == 2 and s["fp"] == 1 and s["fn"] == 1
    assert s["precision"] == 2 / 3


def test_a_cell_needs_all_four_boundaries():
    rows = [0.0, 0.25, 0.5, 0.75, 1.0]
    cols = [0.0, 0.5, 1.0]
    # Four rows, two columns: eight cells, each needing its four boundaries.
    assert M.cell_accuracy(rows, cols, rows, cols, 0.005) == (8, 8)
    # One row boundary wrong by 3 % invalidates the two rows it bounds.
    bad = list(rows)
    bad[2] = 0.53
    good, total = M.cell_accuracy(bad, cols, rows, cols, 0.005)
    assert total == 8 and good == 4


def test_text_to_cell_scores_content_in_the_right_place():
    rows = [0.0, 0.5, 1.0]
    cols = [0.0, 0.5, 1.0]
    boxes = [(0.25, 0.25), (0.75, 0.25), (0.25, 0.75)]
    # correct assignment: (row, col) for each box
    perfect = M.text_to_cell_accuracy([(0, 0), (0, 1), (1, 0)], boxes, rows, cols, 0.005)
    assert perfect["correct"] == 3 and perfect["accuracy"] == 1.0
    # one row off: the characters are fine, the value is in the wrong field
    shifted = M.text_to_cell_accuracy([(1, 0), (1, 1), (0, 0)], boxes, rows, cols, 0.005)
    assert shifted["correct"] == 0 and shifted["accuracy"] == 0.0


def test_text_outside_the_table_is_not_counted_as_correct():
    rows = [0.0, 1.0]
    cols = [0.0, 1.0]
    r = M.text_to_cell_accuracy([(0, 0)], [(1.4, 0.5)], rows, cols, 0.005)
    assert r["correct"] == 0 and r["assigned"] == 1


def test_reading_order_is_right_to_left():
    order = M.rtl_order(2, 3)
    assert order[0] == (0, 2)
    assert order[1] == (0, 1)
    assert order[3] == (1, 2)
    assert len(order) == 6


def test_a_merged_rule_reads_as_a_missed_boundary():
    """A grid that invents the boundary a merged cell removed is a false positive."""
    rows = [0.0, 0.2, 0.4, 0.6]
    truth = {"rows": [0.0, 0.2, 0.4, 0.6], "cols": [0.0, 0.5, 1.0],
             "merged": [{"kind": "row", "at": 0.4}]}
    pred = {"rows": rows, "cols": [0.0, 0.5, 1.0]}
    report = M.evaluate([pred], [truth], 0.005)
    # The predicted boundary at 0.4 is where the truth has a merge, so it is a
    # false positive for the merge metric even though it matches a row boundary.
    assert report["merged_precision"] == 0.0
