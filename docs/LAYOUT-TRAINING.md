# Layout training: rows, columns and cells

This document describes the table-structure part of the training system added in
1.7.0. It answers one question — *where* is the text — and deliberately says
nothing about *what* the text says. Text recognition (PaddleOCR for Persian,
Tesseract for the fallback, the CRNN for digits) is unchanged. The user's own
reports showed the words, digits and dates were read correctly and the structure
around them was wrong; retraining the reader would have been work on the wrong
file.

## What was wrong

The failure was never a misread character. It was geometric:

* a table whose rules are broken, faint or absent produced too few horizontal
  rules and the document was refused, or produced rows merged across two printed
  ones;
* a photographed page that was not cut out of the frame let the desk edge act as
  a column rule (`docs/CAMERA-AND-DETECTION.md` has the round-6 diagnosis);
* the column count of the same page differed between camera and gallery because
  two different working widths were in use (fixed in 1.6.1);
* text regions were associated with cells through the geometric grid only, so a
  grid that was one row off misassigned every cell below it.

## What was added

| piece | file | what it does |
|---|---|---|
| synthetic corpus | `tools/layout/tablegen.py` | draws Persian-sized form pages with exact row/column/merge ground truth, 8–46 rows × 3–14 columns, broken and faint rules, shadow gradients, blur, empty cells, and a small scale/offset wobble |
| features | `tools/layout/features.py`, `LayoutFeatures.kt` | eight numbers per candidate position from a *local* ink mask (darker than the paper by more than 8 levels; paper = box blur of radius 1/24 of the short side) |
| model | `tools/layout/model.py` | 8 → 24 → 24 → 1 MLP, 841 parameters per axis, trained with Adam in plain numpy |
| export | `model.py: export_dual_onnx` | one ONNX graph, input `features[1,8]`, output `scores[1,2]` (column head, row head), 7.6 KB, 1 682 parameters |
| metrics | `tools/layout/metrics.py` | boundary precision/recall/F1 at 0.5 % tolerance, four-boundary cell accuracy, table detection at 60 % share, merged-cell precision, projection baseline |
| trainer | `tools/layout/train_layout.py` | document-level 70/15/15 split, threshold swept on validation only, three strategies compared, artifacts + report |
| device scorer | `LayoutScorer.kt` | runs the graph, blends with measured coverage, peak-picks with a 0.4 % minimum gap, forces the page-edge boundaries |
| detector hook | `FormGridDetector.kt` | `detect(gray, assist)`; measured rules stay authoritative, a proposal only fills a gap, and `layoutAssisted` records that it happened |
| annotation model | `LayoutAnnotator.kt` | boundaries, merged cells, text→cell assignment, drag-with-snap, undo/redo, JSON round-trip |
| annotation store | `LayoutAnnotationStore.kt` | one file per verified *document*, with the page pixels |
| editor | `ui/LayoutEditorScreen.kt` | pick a photo → proposal drawn over it → drag a whole row/column boundary → merge/split → verify |

## Measured result

Corpus: 300 synthetic pages, split by page (never by cell) 210 / 45 / 45.
Thresholds swept on validation only; test pages never touched the model or the
threshold. Artifacts: `tools/layout/artifacts/`.

| metric (test, 45 pages) | projection baseline | learned scorer | Δ |
|---|---|---|---|
| row boundary F1 | 0.582 | **0.591** | +0.009 |
| column boundary F1 | 0.844 | **0.865** | +0.021 |
| cell accuracy (all four boundaries) | 0.293 | **0.300** | +0.007 |
| table detection | 0.400 | **0.422** | +0.022 |

Two earlier attempts are recorded here because they are the reason the shipped
design looks the way it does:

1. **Logistic regression over the same features scored *worse* than the
   projection** (0.465 row F1 against 0.562) — the evidence is an interaction
   ("dark **and** continuous **and** contrasted with neighbours") that a linear
   model cannot express. It was replaced with the 24-unit MLP.
2. **The network alone still lost on boundaries** (0.477 / 0.368) because it
   diluted a signal that was already strong: a rule with 0.87 coverage needs no
   network. The shipped scorer blends the two, `0.5 · model + 0.5 · min(1,
   coverage/0.55)`, and only the blend wins on every axis. The strategy is chosen
   on validation by the trainer, not by hand.

`layout_card.json` therefore carries both the model's numbers and the geometry's
numbers on the same pages (`baseline_layout_*`), which is what the app's
promotion gate compares. A card without a measured baseline cannot be promoted
at all (`PromotionGate.decideLayout`).

## What this does **not** prove

* The corpus is synthetic. These numbers show the scorer learns boundary
  evidence and beats plain projections on held-out pages of the same generator.
  They are **not** a measurement on photographed forms, and no claim is made that
  they transfer unchanged.
* Cell accuracy of 0.30 is low in absolute terms because a cell is only correct
  when all four of its boundaries are, at 0.5 % tolerance, on a 38-row page where
  one misplaced rule ruins 11 cells. The relative comparison is meaningful; the
  absolute number is not a promise.
* Nothing was promoted to production. No layout model is bundled in the APK; the
  app uses geometry unless the user imports and promotes a model that beats the
  baseline on verified real documents.
* Feature parity between Kotlin and Python was checked by porting the Kotlin
  algorithm to Python and comparing on 10 generated pages: masks differ on
  0.16 % of pixels (bilinear resize vs box sampling), features agree within 0.033
  except at positions with fewer than four ink pixels, where fragmentation flips
  between 0 and 1. Those positions have coverage < 0.01, so the blended score is
  anchored near zero and they cannot be selected as boundaries.

## Running it

```bash
python tools/layout/tablegen.py --out /tmp/corpus --documents 300 --seed 20261210
python tools/layout/train_layout.py --corpus /tmp/corpus --out /tmp/run --epochs 120
```

Takes about 90 seconds on a laptop, no GPU, no PyTorch. CI runs the same two
commands in the `layout-train` job and **fails if the learned scorer does not beat
the baseline on all four metrics** — a finished training run is not a result.

## Annotation, on the phone

The flow never asks for 38 × 11 taps:

1. pick a photo of a full form;
2. the app proposes boundaries (layout model → geometric detector → blank grid, in
   that order, and it says which);
3. drag a row or column line — the whole line moves, and it snaps to a measured
   rule within 0.8 % of the page;
4. tap two neighbouring cells to merge them; split restores the singles;
5. verify and save. The record is one *document* with its pixels and its merged
   cells.

Counts shown in the training centre are documents, verified cells and merged
cells. Predictions are stored only as `seeded_from` provenance on a document the
user confirmed, never as labels on their own.
