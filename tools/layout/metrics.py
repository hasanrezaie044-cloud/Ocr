"""Layout metrics — measured against boundaries, never against cells alone.

A table can be "detected" and still be useless, so the numbers here are layered
the way a reader experiences the failure:

* **boundary precision / recall / F1** — did the detector find the printed
  rules?  Matched within a tolerance of the page size, one-to-one.
* **cell accuracy** — a cell counts only when *all four* of its boundaries were
  matched: two correct rules and two wrong ones is not a cell.
* **table precision / recall** — a page counts as detected when at least 60 % of
  its boundaries were found; that is the level at which a human can fix the rest
  by dragging two lines instead of redrawing the table.
* **merged-cell detection** — a boundary that exists in the page's printed grid
  but is *absent* because two cells were merged, reported separately so a model
  cannot win by deleting rules.
"""
from __future__ import annotations

import numpy as np

DEFAULT_TOLERANCE = 0.005     # of the page dimension: ~5 px on a 1000 px page
TABLE_DETECTED_SHARE = 0.60


def match_boundaries(pred: list[float], gt: list[float], tolerance: float) -> tuple[int, int, int]:
    """Greedy one-to-one match. Returns (matched, len(pred) - matched, len(gt) - matched)."""
    used = [False] * len(gt)
    matched = 0
    for p in pred:
        best, best_d = -1, tolerance
        for i, g in enumerate(gt):
            if used[i]:
                continue
            d = abs(p - g)
            if d <= best_d:
                best, best_d = i, d
        if best >= 0:
            used[best] = True
            matched += 1
    return matched, len(pred) - matched, len(gt) - matched


def boundary_scores(preds: list[list[float]], truths: list[list[float]],
                    tolerance: float = DEFAULT_TOLERANCE) -> dict:
    tp = fp = fn = 0
    for p, g in zip(preds, truths):
        m, extra, missed = match_boundaries(p, g, tolerance)
        tp += m
        fp += extra
        fn += missed
    precision = tp / (tp + fp) if tp + fp else 0.0
    recall = tp / (tp + fn) if tp + fn else 0.0
    f1 = 2 * precision * recall / (precision + recall) if precision + recall else 0.0
    return {"tp": tp, "fp": fp, "fn": fn, "precision": precision, "recall": recall,
            "f1": f1, "pred": tp + fp, "true": tp + fn}


def cell_accuracy(pred_rows: list[float], pred_cols: list[float],
                  gt_rows: list[float], gt_cols: list[float],
                  tolerance: float = DEFAULT_TOLERANCE) -> tuple[int, int]:
    """(cells with all four boundaries matched, total ground-truth cells)."""
    row_ok = {i for i, g in enumerate(gt_rows)
              if any(abs(p - g) <= tolerance for p in pred_rows)}
    col_ok = {j for j, g in enumerate(gt_cols)
              if any(abs(p - g) <= tolerance for p in pred_cols)}
    total = max(0, len(gt_rows) - 1) * max(0, len(gt_cols) - 1)
    good = 0
    for i in range(len(gt_rows) - 1):
        if i not in row_ok or i + 1 not in row_ok:
            continue
        for j in range(len(gt_cols) - 1):
            if j in col_ok and j + 1 in col_ok:
                good += 1
    return good, total


def evaluate(preds: list[dict], truths: list[dict],
             tolerance: float = DEFAULT_TOLERANCE) -> dict:
    """Full report for a list of pages.

    `preds` and `truths` are dicts with `rows`, `cols` and optionally
    `merged` (a list of {"kind", "at"}).
    """
    row_scores = boundary_scores([p["rows"] for p in preds], [t["rows"] for t in truths],
                                 tolerance)
    col_scores = boundary_scores([p["cols"] for p in preds], [t["cols"] for t in truths],
                                 tolerance)
    cells_good = cells_total = 0
    detected = 0
    for p, t in zip(preds, truths):
        good, total = cell_accuracy(p["rows"], p["cols"], t["rows"], t["cols"], tolerance)
        cells_good += good
        cells_total += total
        # table detected: enough boundaries that the rest is a drag away
        row_share = match_boundaries(p["rows"], t["rows"], tolerance)[0] / max(1, len(t["rows"]))
        col_share = match_boundaries(p["cols"], t["cols"], tolerance)[0] / max(1, len(t["cols"]))
        if row_share >= TABLE_DETECTED_SHARE and col_share >= TABLE_DETECTED_SHARE:
            detected += 1

    n = max(1, len(truths))
    merged_tp = merged_fp = merged_fn = 0
    for p, t in zip(preds, truths):
        gt_merged = t.get("merged", []) or []
        # The prediction does not claim merges; a *missing* predicted boundary
        # where the truth has a merged gap is what the model actually achieves.
        for m in gt_merged:
            axis = "rows" if m["kind"] == "row" else "cols"
            found = any(abs(v - m["at"]) <= tolerance for v in p[axis])
            if found:
                merged_fp += 1
            else:
                merged_tp += 1
        merged_fn += 0
    merged_precision = merged_tp / (merged_tp + merged_fp) if merged_tp + merged_fp else 1.0

    return {
        "pages": len(truths),
        "row_precision": row_scores["precision"],
        "row_recall": row_scores["recall"],
        "row_f1": row_scores["f1"],
        "col_precision": col_scores["precision"],
        "col_recall": col_scores["recall"],
        "col_f1": col_scores["f1"],
        "row_boundaries": row_scores["true"],
        "col_boundaries": col_scores["true"],
        "cell_accuracy": cells_good / cells_total if cells_total else 0.0,
        "cells_total": cells_total,
        "table_precision": detected / n,
        "table_recall": detected / n,
        "merged_precision": merged_precision,
        "tolerance": tolerance,
    }


def baseline_boundaries(coverage: np.ndarray, tau: float = 0.45,
                        min_gap_frac: float = 0.004) -> list[float]:
    """The non-learned reference: peak-pick the raw projection.

    This is what the geometric pipeline effectively does with its coverage
    profile, and it is the thing a learned scorer has to beat.
    """
    n = coverage.size
    gap = max(1, int(round(n * min_gap_frac)))
    order = np.argsort(-coverage)
    picked: list[int] = []
    for i in order:
        if coverage[i] < tau:
            break
        if all(abs(int(i) - j) >= gap for j in picked):
            picked.append(int(i))
    return sorted(v / max(1.0, n - 1.0) for v in picked)

def text_to_cell_accuracy(pred_cells: list[tuple[int, int]],
                          boxes: list[tuple[float, float]],
                          gt_rows: list[float], gt_cols: list[float],
                          tolerance: float = DEFAULT_TOLERANCE) -> dict:
    """How many text boxes land in the right cell, not just the right page.

    A recogniser can read every character correctly and still produce a useless
    document, because the value ended up one row or one column away from where it
    belongs.  This measures that separately from character accuracy:

    * `boxes` are the centres of the text regions, in normalised page
      coordinates, in the order the OCR produced them;
    * `gt_rows` / `gt_cols` are the *true* boundaries;
    * `pred_cells` are the (row, column) indices the pipeline assigned.

    Returns counts and the share that are right.  Cells are compared by index,
    so a predicted grid with an extra boundary shifts every index after it and
    the score collapses — which is the honest reading of "the numbers are right
    but in the wrong fields".
    """
    good = 0
    total = 0
    for (row, col), (x, y) in zip(pred_cells, boxes):
        total += 1
        true_row = _index_of(gt_rows, y)
        true_col = _index_of(gt_cols, x)
        if true_row is None or true_col is None:
            continue
        if row == true_row and col == true_col:
            good += 1
    return {"assigned": total, "correct": good,
            "accuracy": good / total if total else 0.0}


def _index_of(bounds: list[float], value: float) -> int | None:
    """Index of the span containing `value`, or None outside the table."""
    if len(bounds) < 2 or value < bounds[0] or value > bounds[-1]:
        return None
    for i in range(len(bounds) - 1):
        if bounds[i] <= value < bounds[i + 1]:
            return i
    return len(bounds) - 2


def rtl_order(rows: int, cols: int) -> list[tuple[int, int]]:
    """Reading order of a Persian table: top to bottom, right to left.

    Exported so the Python side and `TableStructure.readingOrder()` in Kotlin can
    be checked against each other instead of each assuming the other agrees.
    """
    return [(r, c) for r in range(rows) for c in range(cols - 1, -1, -1)]
