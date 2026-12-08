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
| B | `SnapScanner 13-11-2026 14_58_6.jpg` | 32 | — | cropped, no hand-verified ground truth |

**C and D are the same document.** They are counted separately because their
pixels differ, but they are one session, not two. A is the only independent
session in the set.  (141 + 79 + 112 = 332 cells.)

This is the honest framing: **332 cells over three sessions**, of which two are
the same page. Any percentage here is a within-dataset figure.

## Results, per column

| column | cells | exact | per digit |
|---|---:|---:|---:|
| کیلومتر (km) | 104 | 97.1 % | 98.8 % |
| ساعات (hours) | 46 | 100 % | 100 % |
| سری (serial) | 71 | 71.8 % | 87.0 % |
| ردیف (rownum) | 104 | 54.8 % | 64.6 % |
| عوارض بزرگراه (highway) | 7 | 28.6 % | 83.9 % |
| **total** | **332** | **77.4 %** | **87.0 %** |

### Why the weak columns are weak

**ردیف (rownum), 54.8 %.** These are the smallest cells on the sheet — the row
number is written in a box barely wider than the digit. Two things go wrong:

* A thick stroke fills most of the box, and the flatten step
  (`blur − grey`) hollows the *centre* of a stroke wider than about 14 px,
  turning `۲` into something closer to `۳`.
* Two-digit values at 17–38 sit on a 32-frame canvas with almost no room
  left over, so CTC sees roughly one time step per digit.

Because these cells are *counting rows*, an error is also self-evident to the
operator: row 22 reading as `33` is caught by the reviewer's eye, which is why
the UI exposes the row index next to the read value.

**عوارض بزرگراه (highway), 28.6 % exact but 83.9 % per digit.** These amounts are
eight digits, usually `15000000`. CTC collapses repeated characters that have no
blank between them, so a leading `۱` followed by `۵۰۰۰۰۰۰` can lose the `۱` and
read `50000`. Per-digit accuracy stays high; the string is short by one. No
amount of retraining with these four scans fixes this reliably — it needs more
examples of long zero runs than the dataset contains.

### What was tried and did not work

Recorded so nobody repeats it:

* **Fitting the whole cell instead of the ink bbox** — drops exact match from
  77 % to 6 %. A wide number overflows the canvas and loses its last digit.
* **A 192 px canvas** (with and without a fourth pooling stage) — CTC collapses
  onto the blank token. 32×128 is the stable configuration.
* **Paper-level ink (`morphological close − grey`)** — solid strokes instead of
  hollow ones, but 51 % instead of 77 %: the network was trained on the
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
figure is 77.4 %.** The remaining error is concentrated in two columns with
structural causes (see above) and in a dataset far too small to tune against.
Reporting a single number without the per-column table would be misleading, so
both are in the README and here.
