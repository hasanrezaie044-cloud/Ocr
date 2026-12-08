# Measuring and retraining

`tools/training/` is a complete, self-contained mirror of the on-device
pipeline, written in Python. It exists so that the accuracy claims can be
reproduced and so that the model can be retrained without a copy of the app.
CI runs the evaluation half on every push.

## Reproducing the published figures

Nothing beyond four packages is needed:

```bash
pip install numpy opencv-python-headless onnxruntime
python tools/training/evaluate.py \
    --samples samples \
    --model   app/src/main/assets/models/digits_crnn.onnx \
    --out     eval/results.json
```

This prints the per-column table and writes `eval/results.json` with the same
numbers. It deliberately does **not** import `torch`: the evaluation must run in
a bare CI image, and it must measure the shipped ONNX rather than a checkpoint.

## Blank-cell gating (the placeholder dot)

Every numeric cell carries a pre-printed right-aligned placeholder dot, and
feeding it to the digit network reads "۰".  The gatekeeper in
`tools/training/gatekeeper.py` (`hasMeaningfulInk` in `CellPreparer.kt`)
decides whether a cell holds handwritten ink.  Measured on forms A, C and D
(372 numeric cells total; see `python tools/training/gatekeeper.py`):

| variant | blank rejected | filled kept | notes |
|---|---|---|---|
| v1 (committed) | 351/369 (95.1 %) | 322/331 (97.3 %) | dot rule unrestricted; what ships |
| v2 (v1 + edge-sliver skip) | 369/369 (100 %) | 320/331 (96.7 %) | 11 false negatives, mostly `rownum` cells |
| v2' (dot-cx ≥ 0.60 + edge-sliver skip) | 332/369 (90.0 %) | 329/331 (99.4 %) | 2 false negatives (C r32 `rownum`, D r14 `rownum`) |

Decision: **v1 stays the committed operating point.**  The acceptance bar for
the reference forms is "no confident garbage" — a spurious high-confidence
"۰" in an empty cell is worse than a cell the reviewer must glance at.
v1 minimises spurious readings (18) while losing 9 handwritten cells; v2
loses 11 (mostly `rownum`, whose strokes look like fragments), and v2' trades
18 extra spurious readings for 7 fewer losses.  The residual risk of an empty
cell being read as "۰" is mitigated downstream by the CRNN's own confidence:
a dot-only cell rarely reaches it because `hasMeaningfulInk` returns false.

`evaluate.py` (`_strip_border_rules`) stays in force for the CRNN path:
numeric exact match **78.5 % (260/331)**.

## The modules

| file | role |
|---|---|
| `ocrlib.py` | image primitives: background flattening, ink binarisation, deskew |
| `lines2.py` | Hough segments → near-horizontal and near-vertical rules |
| `grid_geometry.py` | rules → the printed template: scale, column window, row lattice |
| `extract_cells.py` | cells at the geometry the app uses, written as PNGs |
| `ground_truth.py` | hand-verified values for forms A, C and D |
| `evaluate.py` | the shipped pipeline, end to end, plus the report |
| `train_final.py` | synthesises digit strings and trains the CRNN |
| `harvest_digits.py`, `inkprep.py`, `verify_columns.py` | helpers used while building the dataset |

`grid_geometry.py` is the reference implementation of `FormGridDetector.kt` and
is kept in step with it by hand; the two agree on all four reference scans (A 38
rows, B 32, C 33, D 33).

## Retraining

```bash
# 1. cut cells at the app's geometry
CELLS_OUT=/tmp/cells2 python tools/training/extract_cells.py

# 2. train: synthetic pretraining, leave-one-form-out, then the deployment model
CELLS=/tmp/cells2 python tools/training/train_final.py
```

It writes `digits_crnn.onnx` next to a `crnn_results.json` with the held-out
figures. Requirements: `torch`, `onnx`, `pillow`, `opencv-python-headless`,
`numpy`, plus the six Noto Arabic faces in `tools/fonts/` (the synthesiser uses
them, so they are vendored rather than downloaded).

### Things that will waste a day if you do not know them

* **Export legacy ONNX.** `external_data=False, dynamo=False`, opset 18, and
  assert that no sibling `.data` file appeared — a split model loads fine
  locally and fails on the device.
* **32 × 128 is load-bearing.** Widening to 192, with or without a fourth
  pooling stage, collapses CTC onto the blank token. Pooling over the *height*
  axis is required: folding height into channels also collapses.
* **Do not draw the printed rules into synthetic training images.** A full-width
  horizontal line through the digits is a shortcut the network happily learns,
  and it then predicts long horizontal runs instead of reading. The real cell
  crop is inset past the rulings anyway.
* **Keep `MARGIN_X` / `PAD_Y` identical** in `evaluate.py`, `train_final.py` and
  `CellPreparer.kt`. The trainer imports them from the evaluator for this reason.
  Getting them wrong costs about ten points and nothing looks broken.
* **Validation honesty.** Leave-one-form-out is the only split that means
  anything here, because C and D are the same page. Training on A and testing on
  D measures the model; training on C and testing on D mostly measures how
  similar two photographs of one sheet are.
