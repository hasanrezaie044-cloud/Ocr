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
   DocumentDetector ─────────► Quad?  (the sheet, in photograph coordinates)
        │
        ▼
   Perspective.rectify ──────► upright page, outer border kept, 1 % margin
        │
        ▼
   Deskew.autoRotate ────────► page square to the sensor (|skew| < 12 deg)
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

## 0.0 Three stages, in this order, and why the order is load-bearing

The specification asks for document detection, table detection and cell
extraction to be three separate stages.  They are, and each one is a different
*measurement*, not a different tuning:

| stage | question | method | failure mode it prevents |
|---|---|---|---|
| 1 document | where is the sheet? | bright region on a darker background, **or** a closed step edge gated by a brightness step | the desk entering the grid detector |
| 2 table | where is the ruling? | horizontal open, coverage over the table's own span, evenly-spaced ladder | a page found but no grid, or a grid with the wrong pitch |
| 3 cells | what is in each cell? | cut through the measured rules, per-row slope correction | values read across a rule |

The reason this had to be built out is visible in one measurement.  Row coverage,
which is what the grid detector thresholds at 0.25, reads:

| input | coverage | rules found |
|---|---|---|
| the page, cropped | 0.88 | 55 |
| the same page inside its photograph | 0.48 | 9 |

The device report was "only 3 horizontal lines, peak coverage 0.40", which is
that second row.  It was never a photography problem; the page had not been cut
out of the frame.

### Stage 1 runs two searches

The old detector had one idea -- a bright region against a darker background --
and it is right for a sheet lying on a desk.  It has no answer for a camera photo
where the user filled the frame with the form, because then there is no
background at all.  So there is a second search:

* **Brightness.** Wide box blur as the local baseline, subtract, Otsu, close,
  drop specks, trace each region, simplify to four corners.
* **Edge.** Sobel magnitude, Otsu with a floor at 12 % of the peak, a 9 px close
  to join an edge the pen has crossed, then the same corner search.

The edge search can stitch a rectangle around the printing *inside* a scan, which
would rectify a page against its own table and break every gallery import.  The
gate that stops it is physical rather than geometric: outside a sheet of paper is
a **desk**, a different surface; outside a printed block is **more paper**.
Sampling a band just inside and just outside each edge:

| input | brightness step |
|---|---|
| gallery scans | 0.01 – 0.12 |
| photographs | 0.41 – 0.73 |

The threshold is 0.22, in the gap.  A gallery scan therefore reports "no document"
and the whole image is used, unchanged -- which is also the honest answer, since
there is nothing to rectify.

Both searches end in the same geometric tests: four corners after
Douglas-Peucker, convex winding, near-right corner angles, plausible aspect, and
not more than three corners on the frame.  Geometry alone is never enough to
accept a detection.

### The rectified page keeps a margin

`Perspective.rectify` maps the quad to a rectangle inset by 1 % of the long edge
rather than to the full output.  Mapping it flush puts the detected outer border
on the last pixel column of the output, where the grid detector cannot measure it
-- a rule has to have neighbours on both sides to survive a morphological open.

## 0. What the input path has to survive

`ImageLoader` is the only way a page can enter the pipeline, and it is
deliberately one function for every source: a gallery pick, a share-sheet hand-off
and a camera capture all end in the same `Gray`.

* **Provider URIs.** A `content://` Uri is staged into a private cache file and
  decoded from that file. `BitmapFactory` cannot read some provider streams
  directly, and several providers refuse a second `openInputStream` on the same
  Uri — which broke the old bounds-then-pixels decode.
* **PDF.** A scanned form is often a PDF. Page 0 is rendered through
  `PdfRenderer` at the working width. (Note: `PdfRenderer` only became
  `AutoCloseable` in API 35, so it is closed explicitly; minSdk is 26.)
* **EXIF rotation.** Applied before the grid sees the image. A sideways page has
  its rows running vertically, and the row detector would happily "find" a table
  with the wrong number of columns.
* **Scale.** Everything is scaled to `TARGET_WIDTH = 1700` px. The camera path
  used to skip this and hand over a 12 MP image; it now goes through the same
  helper.

## 0.1 The text engine is shipped, not borrowed

`TextEngine` drives **Tesseract4Android** (`cz.adaptech.tesseract4android`,
Tesseract 5.5.1 + Leptonica 1.85.0, Apache-2.0), which compiles
`libtesseract.so` and `libleptonica.so` into the APK per ABI.

This replaced a JNA binding against a "platform" libtesseract, on the assumption
that Android ships one. It does not. On every device the binding failed with
`dlopen failed: library "libtesseract.so" not found`, every مبداء/مقصد cell came
back empty, and nothing in the build noticed — the digit model kept working, so
the app looked healthy. The lesson is enforced now: CI fails if
`libtesseract.so`, `libleptonica.so` or `libonnxruntime.so` are missing from the
APK for arm64-v8a.

Tesseract resolves a language as `<datapath>/tessdata/<lang>.traineddata`, so
`init()` is given the *parent* of `tessdata/`, and `fas.traineddata` is written
one level down on first run.

## 0.2 Diagnostics are part of the product

`AppLog` is a bounded, in-memory ring of what each stage did — engine load
results, grid row/column counts, rule hits, per-stage failures, camera and import
errors. The diagnostics screen renders it with one copy button, alongside the
package name, Android version, device model, ABI list and both model-file sizes.

It exists because "it doesn't work" is not actionable: the first report of the
fault above was a screenshot of a healthy-looking screen, and the one line that
named it was buried in a log the user had no way to read.

## 0.2.1 The ink threshold, and why everything failed at once

`adaptiveInk` used

    thr = mean * (1 - k * (std / 128 - 1))

— whole-image normalisation arithmetic applied inside a small window. It
collapses precisely where it is needed most: on blank paper `std` is small, so
the multiplier approaches `(1 + k)` and the threshold lands **above** the page
mean. Measured: `thr = 261` against a page mean of `234`. Every pixel then
counted as ink — 70 % of the page — so there were no rules to find, every stage
downstream failed, and the skew estimator scored pure noise and returned
whichever end of its search range it happened to reach (`6.00°`, every time).

Replaced with the local-contrast form, `thr = mean - k*std`, with both
parameters re-measured against the reference scans: `window = 61`, `k = 0.15`.

`minRowCoverage` was independently wrong. A printed rule spans the *table*, not
the *page*, and the table is inset by margins, so requiring 55 % of the page
width discarded most real rules (9 of 38 rows on the cleanest scan). At 30 %:
38/38 and 32/32 exactly, within 2 rows on the other two.

## 0.3 Deskew is not optional

`Deskew.autoRotate` was a no-op (`= g`) and the skew estimator it never called
scored by **variance**, which the reference implementation documents as broken:
a rotation is not area-preserving at the border, so variance rises with *any*
angle and the search always returns the last one it tried.

Measured on the reference scan that detects 38 rows cleanly:

| tilt | rows detected |
|---|---|
| 0.0° | 38 |
| 1.0° | 32 |
| 1.5° | 22 |
| 2.0° | 12 |

A **one-degree** tilt — an ordinary hand-held photo — produces the 33-row grid
that was reported. Everything downstream is then derived from a wrong lattice:
the row pitch is wrong, so `scale = WIDTH_PER_PITCH × pitch / TOTAL_UNITS` is
wrong, so every column boundary is misplaced, so each cell is cut across two
real rows. The document fills with values from the wrong row and the text
columns read garbage.

The estimator now maximises the **sum of the squared horizontal projection**
(as the reference does), verified to recover an injected tilt to within 0.25°,
and `autoRotate` applies it.

## 0.4 A failed detection is refused

Because a tilt drops rules *regularly*, the survivor set still forms a
convincing ladder. The detector therefore bounds the result: the form has 28–42
data rows, and a lattice outside 20–60 is rejected. The user is told the grid was
not found and why, rather than being handed a confident page of wrong numbers.

## 0.5 Dates need the text engine, not the digit model

A date cell is `1405/07/01`. The digit CRNN emits only `۰`–`۹`, so it cannot
produce a separator, so `parseDate` — which requires `/` — rejected every
reading. No date was ever filled in. `DATE` cells now go to a `DateReader` that
takes the eight digits from Tesseract and regroups them 4-2-2; the punctuation
is what Tesseract is least reliable about and the shape is fixed.

## 0.6 The camera tells you when the page is square

Because a degree of roll is the difference between a working scan and a failure,
the camera measures it before the shutter is pressed:

* `rememberLevelState` reads the fused rotation-vector sensor. Roll is the
  in-plane twist that reorients the page in the image; gravity alone cannot
  distinguish that from a rotation about the vertical axis.
* The framing rectangle is white while adjusting, amber when close, **green at
  1.5°**, with a horizon line drawn at the measured roll.
* The shutter is disabled outside tolerance — a capture there is a guaranteed
  failure, so accepting it only produces an error the user cannot explain.
* A short vibration fires the moment it levels: the user is looking at the
  paper, not the screen.

`PaperAngle` in the same file estimates the *paper's* tilt from preview luma,
independently of the phone. It is not wired into the gate yet: it needs a preview
analyser and an on-device performance measurement, and putting an unmeasured
signal into a gate that blocks the shutter would be worse than the one reliable
signal.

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

### What the review overlay is allowed to draw

A cell rectangle is stored in the frame the grid was measured on, and the record
photograph is that same frame: `OcrEngine` returns `Outcome.page = deskewed`,
`TableGeometry`'s cell rectangles are in `deskewed` pixels, `ImageLoader.saveJpeg`
writes `outcome.page` at 1:1, and the review canvas scales rectangles by exactly
the factor it draws the page with. So there is one coordinate space and no
conversion to get wrong — which is why an overlay that points at the wrong row is
evidence about the *grid*, not about the drawing code.

The one thing the overlay may not do is point at a cell it has no rectangle for.
Records from before geometry was stored carry null rectangles, and those draw
nothing: a guessed box is a lie the reviewer cannot detect.

The eye on a table row outlines **every cell of that row**, not its first cell.
The first cell of a row is often a *merged* cell — one value written across three
row slots — whose stored rectangle is the union of those slots. On 2026-12-10 a
reviewer pressed the eye on row 1 and got a single box covering rows 1–3, which
reads as "the app is pointing at row 3". Outlining the row's own cells cannot
point anywhere else: the band that appears is exactly the band those cells were
cut from, and when that band is wrong it is wrong visibly.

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

## Further reading

* [CAMERA-AND-DETECTION.md](CAMERA-AND-DETECTION.md) — the capture path, the
  detection stages with their measurements, the three scan modes, and the list
  of what is still unproven.
