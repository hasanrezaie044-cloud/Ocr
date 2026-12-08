# Architecture — from a photograph to a spreadsheet row

The pipeline is deliberately boring: each stage has one job, its output is a
plain data class, and every stage can be (and is) exercised on its own.

```
Camera / share intent
        │
        ▼
   ImageLoader ──────────────► Gray (one-channel, upright, 8-bit)
        │
        ▼
   FormGridDetector ─────────► Grid   (column bounds, row tops, slopes, scale)
        │
        ▼
   CellExtractor ────────────► Cell[] (one Gray per cell, deskewed by the row rule)
        │
        ├──────────────► DigitRecognizer  (CRNN + CTC, ONNX)  → numeric columns
        └──────────────► TextEngine       (Tesseract fas)     → مبداء / مقصد
        │
        ▼
   FieldParser ──────────────► FieldValue (raw, normalised, confidence, flags)
        │
        ▼
   Room (FormDatabase) ──────► review UI ──► Exporter (XLSX / CSV / PDF)
```

## 1. Finding the grid

The sheet is a *fixed printed form*, and that is the fact the whole detector is
built on. Two consequences:

* **The page scale needs no search.** Every printed row is the same height, so
  the measured row pitch determines the scale:
  `scale = WIDTH_PER_PITCH × pitch / TOTAL_UNITS`, with `WIDTH_PER_PITCH = 31.6`
  measured from the two scans whose table spans the whole page.
* **The column boundaries are known**, in physical units
  (`COLUMN_UNITS = [104, 164, 185, 205, 164, 101, 100, 342, 262, 221, 81]`).
  Detection only has to work out *where the template sits on the page* and
  *which columns are on it at all*, which is a one-dimensional search plus a
  small discrete guess — not a general table-parsing problem.

Scans in the reference set are cropped to different degrees: the full page (D,
A) and windows starting at عوارض بزرگراه (C) or کیلومتر (B). `firstVisibleColumn`
records where the window starts, and everything downstream indexes from it.

### Two details that were bugs, and are worth keeping

**Rows are a lattice, not a stack.** Detected horizontal rules include
handwriting underlines, stamp edges and half-visible lines. Form C has a
spurious rule 40 px into an 89 px row; a "longest run of equal gaps" scan stops
there and silently drops the last four rows. The detector walks the rules as a
lattice of constant pitch and discards points that split a row.

**The table is not always flush with the paper.** Form A carries margin to the
left of the سری column, so anchoring the template on the first detected rule
parks it in the margin. The offset is recovered by voting: each
(observed rule, template boundary) pairing implies an origin, and the true table
produces a strong cluster while handwriting votes for nothing.

## 2. Cutting the cells

Each cell is warped with the *row's own slope*, so a slightly tilted page does
not clip the tops of digits, and with a small inset (`INSET_X = 0.02`,
`INSET_Y = 0.10`) so the printed rule is not part of the cell.

That inset is not cosmetic. The rules are 4–5 px thick, and a cell that includes
one teaches the recogniser that "a long horizontal dark run" is part of a digit.

## 3. Reading the digits

`CellPreparer` turns a cell into the 32×128 canvas the network was trained on:

1. flatten the paper — `ink = GaussianBlur(cell, σ = w/14) − cell`, so shading
   and the paper's own tone vanish;
2. take the **ink bounding box**, not the cell rectangle;
3. scale that box to fit inside `(W − 2·14) × (H − 2)`, centre it, normalise to
   a maximum of 1.

Step 2 matters: the cells are much wider than the numbers written in them, so
scaling by the cell would shrink a two-digit value to a few pixels. Step 3's
margins are fixed rather than proportional so a one-digit and a four-digit cell
are presented at the same stroke weight — and they must match training exactly.
The constants live in one place (`tools/training/evaluate.py`) and the trainer
imports them, because a silent mismatch here costs about ten points of exact
match without breaking anything visibly.

The model is a small CRNN: `Conv32×2 → Pool → Conv64 → Pool → Conv128×2 →
mean over height → BiLSTM(96)×2 → Linear(192, 11)`, CTC with blank = 0 and
classes 1–10 for ۰–۹. Pooling over the *height* axis is what lets CTC align one
time step to one digit; folding height into channels instead makes the sequence
model drown in redundant features and collapse onto the blank token.

## 4. Confidence, and not guessing

Every field carries the posterior of its weakest character, and the UI bands it:

| band | threshold | meaning |
|---|---|---|
| HIGH | ≥ 0.80 | accept |
| MEDIUM | ≥ 0.55 | review if it matters |
| LOW | < 0.55 | review |

A numeric read is **rejected** below 0.40 and flagged below 0.72; a cell whose
ink fraction is under 0.004 is treated as blank rather than read. The rule
throughout is that an unreadable value is surfaced as uncertain, never repaired
into something plausible. `FieldValue.raw` is never overwritten — a human
correction goes into a separate `correctedText` with a timestamp, so the export
can say which values a person touched.

## 5. Offline guarantee

The manifest has no `INTERNET` permission, there is no HTTP client in the
dependency graph, and CI unpacks the built APK and fails the build if the
permission ever appears. The models ship inside `assets/` and are copied to
`filesDir` on first run.
