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

## 1.8.0 — camera geometry, corner finding, table structure

Three changes, each answering a specific line in the device report.

### 1. The analysis frame never matched the capture

Diagnosis (from the log): `ImageAnalysis` 1088×1088, `ImageCapture` 4080×3060.
`hintQuad()` discarded the preview's lock whenever the two aspect ratios
differed by more than 0.02, which on that phone was always — so a preview that
had locked onto the sheet told the capture nothing, and a capture whose own
detection failed fell back to cropping the bright blob.

`CaptureGeometry` now maps the frame quad in two models: a plain scale when the
ratios match, and a **centre crop** when they do not (the capture is wider or
taller by an amount that follows from the two ratios). The mapping is still
validated downstream (`PageLocator.isPlausible` + `CornerRefiner`), so a wrong
guess is rejected rather than used, and the event log records which model
survived.

### 2. "Edge found but four valid corners were not found"

`DocumentDetector` had two contour strategies and a brightness-blob fallback.
When the silhouette does not close — a shadow eats a side, a corner is out of
frame, white paper on white paint — the first two fail and the third throws away
the keystone correction.

New stage 2b fits **four lines** independently (outermost gradient pixel per scan
line, median filter, least squares, residual check) and intersects them. It still
has to pass `edgeSupport`, so a fit through the table's own rules cannot pass as
the sheet. Measured on the synthetic scene drawn in `DocumentLineQuadTest`
(white on white, border drawn with the corners left open): corners within 2.6 %
of the frame diagonal, and it is the page, not a cell.

### 3. Table structure from the pixels

`TableStructureBuilder` asks, segment by segment, whether each rule is actually
printed, and separates the two cases the old grid could not:

| observation | meaning | result |
|---|---|---|
| a whole line is barely printed | faint rule | boundary **kept**, counted in `bridgedRows/Cols`, confidence reported |
| a line is printed except one span | merged cell | the two slots become **one cell** with a span |

Cells are the connected regions of that lattice; each carries the weakest of its
own boundary coverages as a confidence; `readingOrder()` is row-major,
**right to left** for Persian. It is computed and logged on every scan
(`ساختار: … ردیف × … ستون — … خانهٔ ادغامشده`).

**Since 1.10.0 the structure drives extraction:** `CellExtractor.extract` takes
the structure and cuts a merged cell once, over the union of its slots, so one
value is read once instead of two halves twice. The slots a merge covers produce
no cell at all, and the merge's rectangle is what the review overlay draws. A
structure whose dimensions do not match the grid's is ignored rather than trusted
(`MergedCellExtractionTest`: nine slots minus one covered slot = eight cells, the
merged crop is taller/wider than a single slot, no structure means nine cells, a
mismatched structure means nine cells).

## Evaluation, and what it still cannot say

Python (CI job `layout-train`, `python -m pytest tools/layout -q`, 12 tests):

* metrics are checked against hand-computed answers — boundary tolerance, "a cell
  needs all four boundaries", text→cell assignment, RTL order, merged rules;
* the generator is deterministic, produces varying row/column counts, unequal row
  heights and merged cells;
* the projection baseline still finds the table on fresh corpora (floors:
  row F1 ≥ 0.45, column F1 ≥ 0.70, table detection ≥ 0.30, cells ≥ 0.12 — floors
  below the measured 0.52–0.59 / 0.83–0.85 / 0.42–0.43 / 0.24–0.30).

Kotlin: `CaptureGeometryTest` (the 1088↔4080 mapping), `DocumentLineQuadTest`
(white-on-white with open corners, rotated page, dense table not mistaken for the
page, empty frame not cropped), `TableStructureTest` (printed table, one missing
segment → merge, a whole missing line → bridged, RTL order, degenerate grids).

Not measured anywhere yet: a real photographed form. There is no such image in
this environment, so corner accuracy and structure accuracy on real paper remain
unproven, and no model was promoted on the strength of synthetic numbers.

## 1.9.0 — correcting the corners, not re-checking all four

### The dead end that produced «لبه پیدا شد ولی چهارگوشه پیدا نشد»

The line stage of 1.8.0 was written after the loop over stage-2 edge candidates,
but the failure it exists for returns *before* that loop: when `quadsOf` finds no
closed contour at all, the function gave up and fell to the bright-blob extent.
So the new stage was unreachable on exactly the photos that needed it. It is now
called from that branch too, and the whole `locate` is a wrapper that attaches
corner confidence:

```
locate() -> detect() -> stages 1, 2, 2b, 3
         -> cornerConfidence(gray, quad)
```

The line stage is also held to a lower support bar (0.45 rather than 0.55): its
four lines are *fitted to* edge pixels, one per side, so the outline is on an
edge by construction, and a border that stops 12 % short of each corner can never
reach 0.55 anyway — a quarter of every side has nothing to measure. All four
sides must still be fitted; the variant that extrapolates a missing side stays
rejected (see the note in `DocumentDetector`).

### Per-corner confidence

`DocumentDetector.cornerConfidence(gray, quad)` scores each corner 0..1 from the
first fifth of its two adjacent edges, against a gradient reference measured on
the frame itself. A corner where both edges have ink is measured; a corner where
neither has any is **extrapolated** — the intersection of two fitted lines. That
is not a defect of the line stage, it is information the user needs:

* `Result.cornerConfidence` is empty when there is no quad, otherwise exactly
  four values (TL TR BR BL) — always four, because the screen indexes by corner;
* `CropScreen` draws amber handles for corners below 0.55 and names the weakest
  one in the hint line («گوشهٔ بالا-راست مطمئن نیست؛ همان را کمی بکشید»), so the
  user moves *one* corner instead of re-checking four;
* dragging now needs the finger to start within 90 px of a handle — moving the
  page by its middle no longer teleports a corner;
* while dragging, a 2.4× loupe with a cross-hair is drawn above the finger: on a
  phone the corner is always underneath the finger that is moving it;
* the auto-detected quad is kept, so a bad drag is one tap on «بازگرداندن کادر
  خودکار» away from undo. Nothing is processed until «تایید پریش».

Tests: `CornerConfidenceTest` — all four borders score every corner well, a
missing bottom border scores the bottom corners low, a detected quad carries four
values in 0..1, and the list is never a length other than 0 or 4.

## 1.10.0 — the structure cuts the cells

`CellExtractor.extract(grid, page, structure)` now honours the measured merges:

* a merged cell is warped over `columnBounds[col] .. columnBounds[col+colSpan]`
  and `rowTops[row] .. rowTops[row+rowSpan]`, with the outer rules' slopes, so the
  crop follows the printed ruling exactly as a single cell does;
* the slots the merge covers produce **no** cell, so the value is read once;
* the merged rectangle is the cell's `CellRect`, which is what the review overlay
  and the export geometry use — the highlight now covers what the value covers;
* `CellExtractor.lastMergedRead` counts them and the scan log says
  «خانه‌های ادغام‌شده: n خانه یک‌جا خوانده شد»;
* a structure measured on a different grid size is ignored, never partially
  applied — dropping slots on a mismatch would delete fields silently.

Not done, and not claimed: a merge whose *boundary* is broken (a rule that fades
in the middle of a printed line) is still resolved by `TableStructureBuilder`
alone; the training UI does not yet let the user correct a merge by hand.

## 1.11.0 — one lattice, and the root cause of the row shift

### What was actually wrong

Three geometries existed and none of them knew about the others:

| where | frame | algorithm |
|---|---|---|
| live camera overlay | preview frame | quad from `DocumentDetector` |
| Table Structure screen | **raw photo, 1600 px, never rectified** | learned scorer proposal |
| OCR pipeline | **rectified page, up to 2400 px** | `FormGridDetector` on the deskewed page |

The consequence is the reported one: the structure screen showed 40 rows × 13
columns, the OCR run measured 38 × 11 on a different image, and a value read from
the first data row was highlighted against the second. No index was off by one —
two different lattices were being compared, and the confirmed geometry was saved
as an annotation the engine never read.

### The fix

`pipeline/TableGeometry.kt` is now the single source of truth: page and source
size, the document quad, ordered horizontal and vertical lines, cells with spans,
header rows, confidence, confirmation state and origin. It serialises to plain
text (testable, backup-embeddable) and converts to the `FormGridDetector.Grid` the
existing consumers already understand, so cell cutting, row assembly, overlays and
export all run on the *same* lines.

* `OcrEngine.process(page, alreadyRectified, confirmed)` — a confirmed geometry is
  used verbatim: no second detection, no silent replacement. Its cells come from
  the geometry, and the log says which source was used. Row counts can no longer
  disagree because there is only one lattice.
* `TableGeometryStore` (`filesDir/layout-geometry/*.geo`) persists confirmed
  lattices against a 16×16 page fingerprint, so the same form re-photographed
  finds its geometry (`maxDistance = 0.12`) and a different form does not.
* `TrainingViewModel` now annotates a page **rectified by `ScanPipeline`** — the
  frame OCR cuts cells from — proposes rows with `FormGridDetector` first (the
  model is the fallback, and says so), and on save writes the confirmed lattice to
  the store as well as the annotation.
* `AppState.process` looks the geometry up by fingerprint and hands it to the
  engine.

### Backup

Backup schema 3 adds a `training` block: every sample with its crop bytes
(base64) and all confirmed geometries in the store's text format. Restore writes
the crops back (`SampleStorage.saveBytes`, verbatim bytes), re-inserts the samples
and imports the geometries. Schema 2 files are still readable — the block is
optional.

### Tests

`TableGeometryTest` (18 assertions across 15 tests): text round-trip, store
persistence across instances, backup text export/import, validation (unordered
lines, overlapping cells, spans leaving the table, unusual-but-consistent tables
accepted), grid↔geometry identity, **cell boxes cut from a geometry equal the
geometry's own boxes**, row/column index mapping, RTL reading order, merges,
rescaling, fingerprints.

Not claimed: a real photographed form has still not been through this code — there
is no such image in this environment, so accuracy on real paper remains unproven.

## 1.12.0 — the row shift, fixed at its source

The user's form put its value for row 1 on row 2, and row 4 on row 5. The cause is
not a drawing offset: the grid counts the **printed column-header band** as its
first row, so `Cell.row` was `band + 1` for every band. Because the «ردیف» column
is *derived* from the row index (the printed digits are 2 px tall and read at
~64 %), the shift was exported as fact, and the overlay — which draws the cell's
own rectangle — highlighted the band below the printed row number.

Fix, in `CellExtractor.extract(grid, page, structure, headerRows, dropEmptyBands)`:

* leading header bands are skipped and data rows are numbered from 1
  (`row = band + 1 - headerRows`), so printed row 1 is row 1;
* `headerRows` comes from the confirmed geometry when there is one, otherwise
  from the work-form template (1 band). The engine logs
  «سرردیف: n باند بالای جدول سرستون است»;
* bands below the last inked band are dropped («باند خالی»), because a scan often
  has one or two blank bands under the printed rows and they used to be exported
  as extra empty rows. A blank band *in the middle* is kept: an empty row in a
  form is a real row.

Regression fixture: `app/src/test/resources/forms/form_reference.jpg` — the
user's own scan. `ReferenceFormTest` asserts the form yields 11 columns, that
without a header convention band 0 is row 1 (the old behaviour), and that with
`headerRows = 1` data row 1 starts at `rowTops[1]` (the first printed data row),
that row numbers are contiguous from 1, and that the «ردیف» cell of the first data
row sits in the second band. Measured on the fixture in Python: 41 horizontal
rules (40 bands, the first 230 px tall = the header band) and 13 vertical rules →
11 printed columns after the outer pair.
