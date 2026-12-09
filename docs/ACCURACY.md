# Accuracy — what was measured, and what it does not say

All figures below come from `tools/training/evaluate.py` run against
`app/src/main/assets/models/digits_crnn.onnx` — the model inside the APK — using
the cell geometry `CellExtractor.kt` implements. CI runs the same command on
every push and uploads `eval/results.json`.

## The dataset

| form | file | rows | numeric cells | notes |
|---|---|---:|---:|---|
| A | `SnapScanner 13-11-2026 18_51_5.jpg` | 38 | 141 | full page, pencil, low contrast |
| C | `۲۰۲۶۱۱۱۲_۲۳۳۵۴۷.jpg` | 33 | 79 | cropped left of عوارض بزرگراه |
| D | `CamScanner ۲۰۲۶-۱۱-۱۲ ۲۳.۳۰.jpg` | 33 | 112 | same page as C, photographed twice |
| E | `CamScanner ۲۰۲۶-۱۲-۰۸ ۲۲.۴۷.jpg` | 38 | 139 | same page again, CamScanner capture |
| B | `SnapScanner 13-11-2026 14_58_6.jpg` | 32 | — | cropped, no hand-verified ground truth |

**A, C, D and E are the same document.** They are counted separately because
their pixels differ, but they are one session, not four. Any percentage here is
a within-dataset figure.

## The rownum column is derived, not recognised

The printed «ردیف» is the row's position in the table **by definition** — the
form numbers its rows 1..N. The recogniser read these tiny 2 px printed Persian
digits at ~64 % exact while reading handwritten km at ~98 %, and the column
carries no information the layout does not already have, so the shipped engine
(`OcrEngine.kt`) assigns the value from row position with HIGH confidence and a
`derived from layout order` note instead of running the model on it. The
evaluator does the same and reports it as `rownum_derived` (142/142); it is
excluded from the recognition figures below.

## Results, per column (recognition only)

| column | cells | exact | per digit |
|---|---:|---:|---:|
| کیلومتر (km) | 142 | 97.9 % | 99.2 % |
| ساعات (hours) | 64 | 100 % | 100 % |
| سری (serial) | 109 | 69.7 % | 85.8 % |
| عوارض بزرگراه (highway) | 14 | 71.4 % | 92.0 % |
| **total recognised** | **329** | **87.8 %** | **92.9 %** |

### Why the weak columns are weak

**سری (serial), 69.7 %.** These are small rubber-stamped Persian digits on a
noisy paper background; the residual confusions are `۲↔۵`, `۴↔۱`, `۶↔۳` and
inserted/dropped `۱`. This is a model-capacity and dataset-size problem, not a
geometry problem: every widening/padding variant tried so far traded it against
another column. Fixing it needs more stamped-digit training data, which does not
exist yet.

**عوارض بزرگراه (highway), 71.4 % exact but 92.0 % per digit.** These amounts are
eight digits, usually `15000000`. CTC collapses repeated characters that have no
blank between them, so a leading `۱` followed by `۵۰۰۰۰۰۰` can lose the `۱` and
read `50000`. Per-digit accuracy stays high; the string is short by one. No
amount of retraining with these four scans fixes this reliably — it needs more
examples of long zero runs than the dataset contains.

**عوارض بزرگراه (highway), 28.6 % exact but 83.9 % per digit.** These amounts are
eight digits, usually `15000000`. CTC collapses repeated characters that have no
blank between them, so a leading `۱` followed by `۵۰۰۰۰۰۰` can lose the `۱` and
read `50000`. Per-digit accuracy stays high; the string is short by one. No
amount of retraining with these four scans fixes this reliably — it needs more
examples of long zero runs than the dataset contains.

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
sessions and poorly on the pencil scan.

## The 99 % target

The original goal was 99 % exact-match. **It was not met, and the shipped
recognition figure is 87.8 %.** The remaining error is concentrated in two
columns with structural causes (see above) and in a dataset far too small to
tune against. Reporting a single number without the per-column table would be
misleading, so both are in the README and here.
