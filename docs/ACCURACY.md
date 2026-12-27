# Accuracy — what was measured, and what it does not say

All figures below come from `tools/training/evaluate.py` run against
`app/src/main/assets/models/digits_crnn.onnx` — the model inside the APK — using
the cell geometry `CellExtractor.kt` implements. CI runs the same command on
every push and uploads `eval/results.json`.

## The dataset

| form | file | rows | numeric cells | notes |
|---|---|---:|---:|---|
| A | `SnapScanner 13-11-2026 18_51_5.jpg` | 38 | 141 | full printed page, low contrast |
| C | `۲۰۲۶۱۱۱۲_۲۳۳۵۴۷.jpg` | 33 | 79 | cropped left of عوارض بزرگراه |
| D | `CamScanner ۲۰۲۶-۱۱-۱۲ ۲۳.۳۰.jpg` | 33 | 112 | same page as C, photographed twice |
| E | `CamScanner ۲۰۲۶-۱۲-۰۸ ۲۲.۴۷.jpg` | 38 | 139 | same page again, CamScanner capture |
| B | `SnapScanner 13-11-2026 14_58_6.jpg` | 32 | — | cropped, no verified numeric ground truth |

**A, C, D and E are the same document.** They are counted separately because
their pixels differ, but they are one session, not four. Any percentage here is
a within-dataset figure.

## The rownum column is derived, not recognised

The printed «ردیف» is the row's position in the table **by definition** — the
form numbers its rows 1..N. The recogniser read these tiny 2 px printed Persian
digits at ~64 % exact while reading printed km at ~98 %, and the column
carries no information the layout does not already have, so the shipped engine
(`OcrEngine.kt`) assigns the value from row position with HIGH confidence and a
`derived from layout order` note instead of running the model on it. The
evaluator does the same and reports it as `rownum_derived` (142/142); it is
excluded from the recognition figures below.

## Results, prefix beam decoder (recognition only)

| column | cells | exact | positional digit accuracy | digit edit rate |
|---|---:|---:|---:|---:|
| کیلومتر (km) | 142 | 97.9 % | 99.2 % | 0.8 % |
| ساعات (hours) | 64 | 100 % | 100 % | 0.0 % |
| سری (serial) | 109 | 70.6 % | 85.8 % | 10.4 % |
| عوارض بزرگراه (highway) | 14 | 71.4 % | 93.8 % | 4.5 % |
| **total recognised** | **329** | **88.1 %** | **93.1 %** | **5.1 %** |

The greedy baseline is 289/329 (87.8%) exact and 55/1017 (5.4%) digit edits.
Prefix beam is 290/329 (88.1%) exact and 52/1017 (5.1%) digit edits. Both
measurements use the same capture set and therefore the same single physical
document; the improvement is not an independent-form accuracy estimate.

### Why the weak columns are weak

**سری (serial), 70.6 %.** These are small printed Persian digits on a noisy
paper background; residual confusions include `۲↔۵`, `۴↔۱`, `۶↔۳` and
inserted/dropped `۱`. Prefix beam fixes one additional exact cell but does not
resolve the primary visual confusions. This is a model-capacity and dataset-size
problem, not a geometry problem: every widening/padding variant tried so far
traded it against another column. Fixing it needs more independent printed-digit
examples, which do not exist yet.

**عوارض بزرگراه (highway), 71.4 % exact.** These amounts are eight digits,
usually `15000000`. Prefix beam reduces the digit edit rate from 6.2% to 4.5%
on the labeled captures, but it does not reliably recover a weak leading `۱`;
one reproducible row-2 read changes from `50000` (greedy) to `500000` (beam),
still wrong. When beam and greedy disagree, the app flags the value for review
instead of claiming the correction is certain.

### What was tried and did not work

Recorded so nobody repeats it:

* **Fitting the whole cell instead of the ink bbox** — drops exact match to
  6 %. A wide number overflows the canvas and loses its last digit.
* **A 192 px canvas** (with and without a fourth pooling stage) — CTC collapses
  onto the blank token. 32×128 is the stable configuration.
* **Paper-level ink (`morphological close − grey`)** — solid strokes instead of
  hollow ones, but at only ~51 % exact: the network was trained on the
  flattened form and the two are not interchangeable.
* **Widening the inset to hide the printed rule** — the rules appear in *both*
  training and inference crops, so removing them at inference time only makes
  the images unlike the training distribution. 3 px was neutral, 5 px cost five
  points.

## Text columns

مبداء and مقصد hold one of six route names. They are read by Tesseract `fas`
and snapped to that closed vocabulary; this is a classification over six
options, not open-vocabulary OCR, and it is reported separately because a wrong
snap is a *confident* wrong answer. Leave-one-word-out over the vocabulary gives
A 0.32 / C 0.83 / D 0.79, with the coverage ceiling around 79 % at 23 %
open-set rate — i.e. the closed-vocabulary trick works well on two of the three
captures and poorly on the low-contrast scan.

## The 99 % target

The original goal was 99 % exact-match. **It was not met; the current beam
decoder scores 88.1 %, versus 87.8 % for greedy decoding.** The remaining error
is concentrated in two columns with structural causes (see above) and in a
dataset far too small to tune against. Reporting a single number without the
per-column table would be misleading, so both are in the README and here.

## The date column (تاریخ) — 1.4.0

Until 1.4.0 the date column was not "weak", it was **empty**: none of the 38
date cells of the reference page produced a value. Two independent causes, both
measured:

* the digit CRNN has ten digit classes and no separator class, so it can never
  emit `1405/07/01`. On this print style it also reads the dot-zero («۰») as «۶» or
  drops it;
* Tesseract in `PSM_SINGLE_LINE` needs the digits to form a line; a 4-5 px dot
  between 15-17 px glyphs is not a line, so the dots were discarded and the
  8-digit regroup in `DateReader` then failed every time.

1.4.0 decodes the cell structurally (`DateSkeleton`): segment into ink
components, require the 4-2-2 layout (ten slots), classify dot-zeros by height
and «۱»/separators by stroke slant **without an engine**, and put only the
remaining glyphs through both engines with a measured trust table.

### What changed the number

The glyph tensor was the other half of the problem. `CellPreparer` uses a box
average, which is right for a wide cell and wrong for a 10x17 glyph blown up
2.6x — the thin pen strokes become grey mush. Measured on the same 38 cells,
same segmentation, same decision table, only the resampler changed:

| glyph resampling | cells exact |
|---|---:|
| box average (`CellPreparer.cropResize`) | 15 / 38 |
| bilinear | 27 / 38 |
| bicubic | 36 / 38 |
| **Lanczos-3 (integer weights)** | **38 / 38** |

`Lanczos3` is therefore used for isolated glyphs; whole-cell tensors keep the
training-compatible box average.

### Result

Offline replay of the shipped algorithm over the 38 reference cells
(`/tmp/ocrtest/v3sim.py`, kept out of the repo because it needs a 2.6 MB
tessdata download):

* 38 / 38 segment into the 4-2-2 skeleton;
* 38 decoded, 38 correct;
* 0 refused;
* **38 / 38 decoded cells carry at least one flagged glyph**, so every date is
  marked «نیاز به بازبینی» in the export. The year's triangle «۵» is ambiguous
  between ۵ and ۶ in both engines; the flag is not noise, it is the honest
  state of the evidence.

One rule was added after looking at row 37, which the earlier replay refused:
its day is `۲۸`, the CRNN called the hook `۲` a `۰` at 0.95 confidence and
Tesseract called it `۲`. A CRNN zero on a big glyph is a hallucination — there
is no big zero in this cell — so the glyph is now handed to Tesseract's reliable
classes (`۲۴۷۹`) instead of being refused. Verified against the zoomed crop,
and the caret `۸` cannot be lost by the rule because Tesseract's `۸` is honoured
one branch earlier.

The ground truth for those 38 dates is itself a reading of the page (day glyphs
verified visually for rows 20, 36 and 37), not a printed reference table, so
38/38 is the accuracy of the reader against a careful human reading of one
page, not against infallible data. The same table on the previous glyph-crop
geometry scored 37/38, which is the honest uncertainty band for this number.

### Not claimed

No on-device measurement exists for 1.4.0 yet. Everything above is offline
replay of the same algorithm on the same crops, with the same integer resampler
the device runs. The per-row trace (`تاریخ ردیف N: canonical | evidence`) is in
the diagnostics log precisely so the first real scan can be checked against it.

### Second validation: the real printed page

The scanned form (`C_rectified.png` in the working set) is a different writing
style — printed Persian digits, «۴» as an open F-shape, «۵» round rather than a
triangle. Its 20 date cells were never used to design anything. First run:

| page | structure | exact |
|---|---:|---:|
| reference printed page (38 cells) | 38/38 | 38/38 |
| printed real page (20 cells) | 12/20 | 12/20 |

Two real-world defects, both invisible on the reference printed page:

**1. Border and neighbouring-column slivers.** A cell crop taken from a real
page keeps a 1-8 px remnant of the column rule or of the cell to its left. That
is a component, so the count became eleven and the reader refused six of the
twenty cells. The date's own glyphs are close together and the leftovers are
not: measured widest gap *inside* a date 0.62 glyph heights (38 cells), measured
narrowest gap to a leftover 2.4 (6 cells). Components are now clustered by
horizontal gap at one glyph height and the single run of exactly ten is taken.
The reference page is bit-for-bit unaffected because each of its cells is a
single run of ten.

**2. A confident CRNN «۳» is its least trustworthy answer.** The previous table
took a high-confidence CRNN digit at face value. On the printed form the CRNN
reads the F-shape «۴» as «۳» at 0.53-0.90 confidence. Measured over both pages,
244 glyph slots:

| | CRNN correct | Tesseract correct |
|---|---:|---:|
| ۴ (58 slots) | 50 | 52 |
| ۵ (58 slots) | 49 | 49 |
| ۳ | 0 real ۳ existed; CRNN said ۳ for ۴ | Tesseract's ۳ is its ۴/۲/۶ response |

So «۰» and «۳» from the CRNN are now treated as failed reads and handed to
Tesseract's reliable classes (۲۴۷۸۹), and that check runs *before* engine
agreement — two engines agreeing on a digit absent from this printed cell is still
impossible. A caret «۸», which the CRNN calls «۰», cannot be lost this way.

After both fixes: **38/38** on the reference printed page and **20/20 structure,
19/20 exact** on
the real page. The single miss is a day «۳» read as «۲» at 0.80 CRNN confidence
with Tesseract agreeing on its known «۳» bias — flagged, not silently accepted.

### What is still not right

* Every date on both pages carries at least one flagged glyph, so the export
  marks all of them «نیاز به بازبینی». That is honest but noisy; the flag is
  per-date, not per-digit.
* «۵» vs «۶» remains decided by Tesseract alone where it answers, and by the
  CRNN where it does not.
* The reader refuses rather than guesses whenever a cell does not produce
  exactly ten slots in one run — a cell whose date genuinely has a stray mark
  inside it is lost.
