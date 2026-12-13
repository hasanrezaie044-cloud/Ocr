# The scanner: what it does, what it measured, what is still unproven

This document describes the document-scanner work added in v1.5.0
(`versionCode 6`) and v1.5.1 (`versionCode 7`: a benchmark on the repository's
real scans, the generic date column of a cropped page, and hard assertions on the
published APK — §5 and §5.1). It is written the same way as
[`CAMERA-AND-DETECTION.md`](CAMERA-AND-DETECTION.md): every claim is either a
measurement taken from this repository's code or an explicit "unproven".

The starting point was a device report (Samsung SM-S711B, Android 16, the
shipped v1.4.0 build) in which **the same form read 29 of 38 dates as a
CamScanner scan and 0 of 38 as a capture from this app's own camera.** That
report is the specification for this work.

---

## 1. Why the camera path failed, from the log

Four facts from the report, in order:

| log line | what it means |
|---|---|
| `دوربین: برگه: لبه پیدا شد ولی چهارگوشهٔ معتبر نبود` (8×, then again on the capture) | the outline detector never produced a quad for the photo |
| `برگه: کادر برگه تشخیص داده نشد؛ کل تصویر به‌عنوان برگه` | so the whole frame — desk, shadow, page — became "the page" |
| `ناحیهٔ جوهر x=[0..2265] (۱۰۰٪ عرض 2266px)` | the grid detector then measured ink across the entire frame width |
| `تشخیص جدول: فقط 2 خط افقی` ×4 rotations, `جدول رد شد` | no lattice in any orientation: the capture produced no document |

And the one that explains the missing dates even *after* a manual crop:

| log line | what it means |
|---|---|
| manual crop → `فریم=1236x1734`, cells `135×37` | the page reached the recognisers at 1734 px on its long edge |
| gallery scan → `فریم=1700x2410`, cells `171×54` | the same page from CamScanner arrives at 2410 px |
| `ساختار ۴-۲-۲ تشخیص نشد — اندازهٔ سلول ۱۳۵×۳۷` ×10 | the date skeleton needs the larger cell; at 135×37 it refused every row |

So there were two independent defects, and both are addressed:

1. **the page was not cut out of the photo** — everything downstream inherited
   the desk;
2. **the capture was thrown away before it reached the page** — a 4080×3060
   sensor frame was resampled to 1700 px wide and then a page occupying 85 % of
   it was warped to 1734 px, i.e. the form was read at 72 % of the resolution
   every accuracy figure in this project was measured at.

## 2. The new pipeline

`ScanPipeline.run(source, hint, allowExtent, requestedLongEdge)` — pure Kotlin,
no OpenCV, no network:

```
capture
  ├─ 1. ScanQuality.analyze        blur · darkness · glare · shadow · paper share
  ├─ 2. PageLocator.locate         preview hint → outline → paper extent
  ├─ 3. CornerRefiner.refine       sub-pixel line fit per edge
  ├─ 4. Perspective.rectify        one homography, at captured resolution
  │        └ ImageOps.downscale    area average to the working size (never up)
  ├─ 5. OcrPrep.choose             original vs lighting vs smart vs denoise
  └─ 6. Result(rectified, corrected, ocr, quality, notes)
```

Each stage exists for a measured reason:

* **`ScanQuality`** — the camera had exactly one quality signal, the rotation
  sensor. A frame can be level and still be unusable. Blur is `laplacianVariance`
  below 60 (the same bar `Enhancer` uses), darkness is mean luminance below 70,
  glare is more than 25 % of pixels above 245, uneven light is a left/right mean
  split above 0.35, and `paperShare` is the fraction of the frame above the Otsu
  split — the measurement that says "you are too close, the sheet fills the
  frame", which is the exact state the failing capture was in.
* **`PageLocator`** — [DocumentDetector]'s answer ("is there a quadrilateral
  outline?") is right for a scan and for a well-framed photo, but it is not the
  only question, and when it says no the old code read the desk. The locator
  adds (a) the quad the live preview had already locked, validated by a
  brightness step and convexity, and (b) the paper's extent — the largest bright
  blob's bounding box — with a *measured* brightness step ≥ 0.10 as the price of
  entry. Both carry a `Source` so the review screen can say which was used and
  whether the sheet ran off the frame.
* **`CornerRefiner`** — a thresholded outline is biased a few pixels inward by
  the blur radius and the morphological close, and 4 px of bias on a 2400 px
  page is 1 % of the table's scale. Each edge is snapped to the maximum gradient
  along its normal, a total-least-squares line is fitted to ~20 samples, and the
  corners are the intersections of neighbouring lines. One bad sample cannot
  move a corner; a fit that folds the quad or changes its area by more than
  30 % is discarded and the input quad is returned.
* **resolution** — `ScanPipeline.TARGET_LONG_EDGE = 2400`. The warp happens at
  the capture's own scale and the page is then area-averaged down (a box average
  is the correct prefilter for downscaling; bilinear point sampling inside the
  homography is not). Every threshold between here and the recognisers is a
  fraction of the page, so raising the working size moves none of them; the only
  absolute ones (`MIN_AREA = 8` for an ink component, `MIN_WIDTH = 3`) get
  *easier*, which is the direction that helps.
* **`OcrPrep`** — the old rule was "OCR always reads the untouched page". It was
  right about the danger and wrong about the cure: a dim, lamp-lit capture is
  harder for the digit network than the same page with its illumination
  flattened, and the old rule had no way to say so. The chosen input is now
  decided per page from four measurements — stroke energy relative to the
  original (0.80–1.60 band, the same band `Enhancer.checkForOcr` uses), ink mass
  relative to the original (0.80–1.25), clipping, and contrast — and the
  untouched page is always one of the candidates, so the worst case is the old
  behaviour. The measurement runs at 1400 px, not 700: at 700 px the Persian
  dots and 1–2 px handwriting the guard exists to protect are gone from the
  measurement before it starts. The whole table is written to the event log.

## 3. The camera

Added to `CameraScreen` / `DocumentAnalyzer`:

| feature | how it works |
|---|---|
| live outline | unchanged detector, now with sub-pixel corner snapping on the still |
| jitter | existing temporal smoothing (0.45 exponential, 2-frame confirmation) |
| tap to focus | `startFocusAndMetering(AF + AE)` at the tapped point, ring for 900 ms |
| exposure | auto-exposure by default; **one** positive compensation step when the analyser measures a dark frame, clamped to the device's range |
| pinch zoom | `setZoomRatio`, clamped to `zoomState`, with an on-screen factor |
| torch | unchanged |
| capture size | 2600 px working width instead of 1700, converted row-by-row to keep the peak heap near the bitmap rather than 4 bytes per pixel for the whole frame |
| blur / lighting | measured per frame; each defect names its own action ("تصویر تار است", "نور کم است", "بازتاب نور", "سایه روی برگه", "کمی عقب‌تر بگیرید") |
| motion | mean absolute frame difference; above 14 levels the hint says "گوشی حرکت می‌کند" |
| readiness | the shutter ring turns green only when the *measured* quality is adequate and the phone is steady |
| shutter | still manual, never automatic |

The preview quad is handed to the still pipeline as a hint, scaled from the
analysis frame to the capture (both are upright and share the sensor's aspect
ratio; a mismatched aspect is refused rather than stretched).

## 4. The review screen

`ScanReviewScreen` is the CamScanner contract: nothing is recognised until a
page is accepted.

* the **actual pipeline output** is shown, not the raw frame with a rectangle;
* modes: اصلی / اسکن هوشمند / اسکن جادویی / خاکستری / سیاه و سفید — all
  presentation-only, computed from the same rectified page;
* گوشه‌ها (corner editor), چرخش (rotation), عکس مجدد (retake), صفحهٔ بعد
  (accept and shoot the next page), تأیید و پردازش (accept and read);
* a warning banner names, in words, every reason the page is not trustworthy
  (no outline found, sheet cut by the frame edge, blurry, dark, glare, shadow);
* a failure banner keeps the page on screen when the grid is not found, so the
  corners can be fixed instead of the capture being lost.

Pages accepted with «صفحهٔ بعد» accumulate in a session; `ScanPdf.writeFiles`
writes them as one A4 PDF (150 dpi, never upscaled), shareable from the review
screen or from the home banner.

## 5. What is verified, and how

Run by CI (`.github/workflows/android.yml`) on every push:

* `./gradlew test` — the whole unit-test suite (262 tests), including the new
  `ScannerPipelineTest.kt`:
  * `ScanQualityTest` — a flat frame is blurry, a noisy one is not; a dark frame
    is dark and is not called ready; glare is measured; motion is zero for
    identical frames, large for a pan, and zero for frames it cannot compare;
    paper share is ~0.5 on a half-bright frame.
  * `CornerRefinerTest` — a quad deliberately inset 7 px on every edge is pulled
    *towards* the true edge (total corner error strictly decreases) and stays
    convex; a frame with no gradient returns the input quad unchanged; a fit on
    a noisy scene cannot fold the quad or change its area by more than 30 %.
  * `PageLocatorTest` — a simulated photograph yields a page; a good hint is
    used and reported as such; a bogus hint is refused; a scan-like frame yields
    **no** crop (the gallery regression); an all-bright frame is not "found".
  * `OcrPrepTest` — the original is always a candidate, always safe, and always
    present in the log; an unsafe candidate scores 0 and can never be chosen;
    the chosen candidate is the highest-scoring safe one; `median3` removes
    isolated speckle and keeps a 3 px stroke.
  * `ScanPipelineTest` — a simulated photograph becomes an upright portrait page
    of at most `TARGET_LONG_EDGE`, the corrected copy matches the rectified one,
    the OCR input is named, the source is kept by identity, a scan is not
    warped, `downscaleTo` never enlarges, and a hint drives the warp.
  * `PerspectiveTargetTest` — an explicit long edge is honoured (2400 → ~2448
    with the 1 % margins) and the default is still 1700 (±3 %).
  * `RealCaptureBenchmarkTest` — the only test that runs on **real images**
    rather than synthetic scenes; see §5.1.
* `./gradlew assembleRelease` + the APK verification steps in the workflow, which
  now include hard assertions on the artefact itself: zip integrity, the OCR
  models and the three native libraries present for arm64, **no other ABI**, **no
  INTERNET permission**, `apksigner verify`, and the built `versionCode` /
  `versionName` matching `app/build.gradle.kts`. A green build writes the result
  into `RELEASE-VERIFICATION.md` in the branch (version, signer certificate
  SHA-256, APK size, unit-test counts), so the claim does not depend on a log
  nobody can read.

### 5.1 Measured on real scans, not on synthetic scenes

`RealCaptureBenchmarkTest` runs the pipeline on the images the repository
already ships — four scans of this form made by **two competing apps**
(CamScanner and SnapScanner) — and on the one capture in the tree that is not a
scan. The numbers are written to `eval/SCANNER-BENCHMARK.md` by CI, from the
test run itself:

| image | page | rows | columns | date cells | skeletons | rate |
|---|---|---|---|---|---|---|
| CamScanner 22.47 (reference) | 1693×2400 | 38 | 11 | 38 | 36 | **94 %** |
| CamScanner 11.12 | 1700×2397 | 19 | 11 | 19 | 19 | **100 %** |
| SnapScanner 18.51 | 1700×2373 | 38 | 11 | 38 | 36 | **94 %** |
| SnapScanner 14.58 (cropped, 1104 px) | 1104×2066 | 32 | 5 (generic) | – | – | – |
| the same, enlarged to 1700 px | 1283×2400 | 32 | 7 (generic) | – | – | – |
| the app screenshot (not a scan) | 1109×2400 | 34 | 5 (generic) | – | – | – |

"Skeletons" counts date cells whose ink segments into the ten slots the date
reader needs — the stage the device log named when it read 0 of 38 dates. The
measurement needs no recogniser (`DateSkeleton.outline` is pure geometry), which
is why it runs on a JVM with no model.

Three things come out of this table.

1. **On a complete, upright scan of this form the pipeline reads the whole table
   and almost every date shape**: 38×11 with 36/38 = 94 % on one CamScanner scan
   and the same on a SnapScanner scan, 19/19 on the half-page scan. The 53 px
   median date cell is the size that read 29/38 on the device — the pipeline
   reproduces the reference geometry, so the calibration the accuracy figures
   rest on has not moved.
2. **A page with columns cut off is not misread, it is degrouped**: the
   eleven-column template of the form no longer fits, so the detector falls back
   to the printed vertical rules and reports a *generic* table (5 columns at
   1104 px, 7 at 1700 px — `c0`, `c1`, … instead of `date`, `origin`, …). This
   is by design and it is not a silent failure: the review screen shows generic
   columns, and the confidence of such a grid is capped below 0.5.
3. **The dates in that cropped scan are still recovered** — and this was a fix,
   not just a measurement. `ColumnTyper` (`CellReaders.kt`) types the column from
   the cells instead of the header: in the generic table of the cropped scan,
   column `c3` has **32 of 32** cells whose ink segments into a 4-2-2 date
   skeleton (`DateSkeleton.outline`, the same bar as
   `CellReaders.looksLikeDate`), so the column is promoted to a date column, read
   by the date reader, and logged as
   `ستون ستون ۴ به تاریخ ارتقا یافت — ۳۲ از ۳۲ سلول …`. Before it, those dates
   were exported blank: the text reader cannot produce the slashes a date needs.
   The benchmark counts date cells *after* the promotion, i.e. as the engine
   reads them: 32 cells, 32 skeletons, 100 %.

The screenshot row is the honest weak spot of the table, and it is worth naming:
the new path exposes 5 *typed* columns and reads no dates from it, while the old
path exposed 8 generic columns and found date-shaped ink in one. The two are not
comparable — the screenshot holds a landscape table turned ninety degrees, and
the 2400 px long-edge target, which is exactly right for a portrait capture of
this form, leaves only 1109 px across such a table. A rotated page is handled
before the grid by the 0/90/180/270 search in `OcrEngine`, which this benchmark
does not run (it has no models), so the row is a stress test on the geometry
stage only.

The one non-scan capture in the tree (`samples/۲۰۲۶۱۱۱۲_۲۳۳۵۴۷.jpg`) is a phone
screenshot taken mid-scan: a status bar, a progress bar, and the page turned
ninety degrees with its left columns outside the frame. It is kept as a
**robustness** input, not as a quality target: the pipeline must process it
without an exception, must find the rows the old path found (34 = 34), and must
not read fewer date skeletons than v1.4.0 did on the same pixels (0 = 0). It
reads nothing from it, and nothing here claims otherwise — a rotated, cut-off
screenshot is not a form.

## 6. What is **not** verified

* **No physical-device test was possible in this session.** There is no Android
  device attached to this environment. Everything above is JVM unit tests on
  synthetic scenes whose geometry is known exactly, plus compilation of the
  Compose UI. Specifically unproven on hardware:
  * that CameraX `startFocusAndMetering`, `setZoomRatio` and
    `setExposureCompensationIndex` behave as expected on the S23 FE's sensor;
  * the actual capture resolution CameraX returns and the heap peak of a
    2600 px conversion;
  * whether the new preview-hint path improves detection on real photographs
    (it cannot *hurt*: the hint is validated against the pixels and a rejected
    hint costs one candidate).
* **The date-skeleton improvement is measured on scans, not on a camera.** §5.1
  now measures 94–100 % date skeletons on real competitor scans of this form,
  and the device log explains the 0/38 (a page rectified to 1700 px gave 135×37
  px cells). What is still unmeasured is the same number on a *camera* capture
  made by this build: the repository contains no raw camera photograph of this
  form, only scans and screenshots, so the next capture on the user's phone is
  the experiment that settles it. Nothing in the pipeline is tuned to a specific
  number of pixels between the capture and the recogniser for exactly that
  reason.
* **Curved pages are not corrected.** A single homography cannot uncurl a page
  that is physically bowed; the pipeline rectifies the four corners and nothing
  more. This is a deliberate limit, not an oversight.
* **Colour is not preserved.** The app converts every capture to luminance
  immediately (that is what the OCR models were trained and measured on), so the
  scanner's "colour" modes operate on a greyscale page. Keeping a colour copy
  would double the memory of every page for a form that is black print on white
  paper.

---

## 7. Research: what the good scanners actually do, and what was adopted

The 1.5.1 report asks the right question — "why can't this be a scanner like
CamScanner?" — so this section records what those products do, from published
descriptions of their pipelines and from the open-source projects that
reimplement them, and then what of it is now in this app. Everything listed as
adopted has a measurement behind it; everything listed as not adopted has a
reason.

### 7.1 The pipeline every serious scanner shares

| stage | what the good ones do | source |
|---|---|---|
| capture guidance | live quad, level, shadow/glare warning, shutter blocked only by real problems | CamScanner / vFlat behaviour |
| page detection | multi-scale edge + quad fit, validated by a brightness step across the edge | general |
| **geometric correction** | homography **plus** cylindrical/spline dewarping for bowed pages | vFlat's "Zucker spline" dewarp; the `Pages` engine's `CylindricalSurfaceModel` |
| illumination | background estimation and division (not subtraction), then contrast limiting | `Pages`, `DocWarp` |
| binarization | **local** (Sauvola/Niblack) on an integral image so it is O(1) per pixel; Otsu only when lighting is flat | DIBCO literature; `Pages` ("Adaptive Sauvola with O(1) constant time"), `DocWarp` (k=0.20, window 35) |
| deskew | Hough on the ruling lines, or projection-profile variance; sub-0.1° | standard; published: 5° of skew costs 15–20 % character accuracy |
| text/cell normalisation | resize each line or cell to a **canonical height** (32/64 px) before recognition | every handwriting pipeline: 32 px line height is the common default |
| segmentation | **over-segment, then validate**; multi-hypothesis accepted only on agreement/confidence | hybrid projection + skeleton segmentation papers; "recognition for segmentation" |
| memory | decode → transform → write in native buffers, return a 512 px thumbnail to the UI | `DocWarp AI`'s "OOM-crash-proof architecture" |

Two facts from that literature decided the work in this round:

* **binarisation and size normalisation can shift character accuracy by 15–40
  percentage points** on the same engine and the same document (DIBCO-derived
  benchmark summaries). It is the highest-leverage stage, and this app was
  running it once, globally, for the whole page.
* **A single hyper-parameter set cannot serve a scan and a hand-held capture.**
  The device report is a direct instance: the same reader scored 30/38 at 54 px
  cells, 1/38 at 31 px and 0/38 at 46 px.

### 7.2 What this app already had

* homography rectification with sub-pixel corner refinement (`CornerRefiner`),
* a background-subtracting ink map per cell (a local method, cheap),
* per-cell segmentation measured in fractions of the cell rather than pixels,
* a whole-page adaptive threshold for the grid (`ImageOps.adaptiveInk`),
* a memory-bounded greyscale conversion (row-by-row, no full ARGB array).

### 7.3 What was adopted in this round

1. **Multi-hypothesis cell preparation** (`DateSkeleton.alternatives`): when the
   identity preparation does not yield ten slots, the cell is re-prepared at a
   canonical height, sharpened (unsharp mask), and rotated ±3° — and a retry is
   believed **only when two independent preparations agree** on the same slot
   layout. This is the "over-segment, then validate" rule of §7.1, applied to a
   cell instead of a line.
   *Measured on the repository's own scans* (`eval/SCANNER-BENCHMARK.md`): a
   CamScanner scan resampled to the device's failing widths went from the
   cliff behaviour to **38/38 at 47 px cells**, 33/38 at 41 px, and 6/38 at
   34 px (the device read 1/38 in that last band).
2. **Heap-bounded decode** (`CaptureBudget`): the capture is decoded *at* the
   working width (API 28+ `ImageDecoder.setTargetSize`, else `inSampleSize` plus
   one scale) instead of decoding 12 MP, copying it to rotate it, and scaling
   afterwards. The peak allocation for one press fell from about 123 MB to about
   45 MB on a 4080×3060 sensor, and the width itself is now chosen from
   `Runtime.maxMemory()` in documented steps (2600 → 1200) rather than assumed.
   This is §7.1's last row in Kotlin: no native buffers, but the same idea —
   never hold the full frame twice.
3. **Rotation without a second bitmap** (`ImageOps.rotationDestFor`): the
   tampered-with part of the old path, `Bitmap.createBitmap(matrix)` on a 12 MP
   frame, is 49 MB of pure waste. The rotation is now applied while the pixels
   are copied into the greyscale page, and the arithmetic is unit-tested for all
   four right angles (a rotation that is half-applied would hand the detector a
   sideways page).
4. **Single-flight scan and OCR** (`AppState.scanBusy`): two presses no longer
   start two pipelines that each hold four full-page images. A second request is
   refused with a log line rather than queued — the difference between "slow"
   and "frozen" on the phone.

### 7.4 What was deliberately not adopted

* **Cylindrical dewarping** (vFlat/`Pages`): it needs a surface model fitted to
  the ruling lines across the whole page, and the published implementations fit
  it with a trained model or a 2.5D parameter sweep. On a *form* whose table is
  already rectangular after the homography the gain is small; on a bowed page it
  is large. It is the next real geometric improvement if bowed pages matter.
* **A learned layout/text detector** (CRAFT/DBNet, or a line-segmentation
  network): the right answer for arbitrary layouts, and the wrong answer here —
  the app must ship no network access and every model is a megabyte in the APK,
  and the form's geometry is known exactly.
* **Native (C++/OpenCV) processing**: the app already fits in a phone heap once
  the full-frame copies are gone (§7.3.2–3); moving to native would buy the
  remaining margin at the cost of an NDK toolchain nothing else here needs.
* **Global binarisation of the page for the date cells**: measured, not assumed —
  the enhanced OCR image segments **35/38** dates against **36/38** for the raw
  rectified page. The date reader therefore keeps the rectified evidence, and the
  enhancement stays for display and text.

### 7.5 The honest summary

What separates this app from CamScanner now is not the *shape* of the pipeline —
both do detect, warp, normalise, threshold, deskew and recognise — it is that
CamScanner's readers are trained models with millions of samples behind them,
while this app's date reader is a hand-built geometric skeleton with a bounded
retry. The skeleton reads 36–38 of 38 dates on real scans of this form; a trained
sequence model would not need the skeleton at all. That is the upgrade that would
close the remaining gap, and it needs a labelled dataset (the app's own records
are that dataset, once enough pages have been reviewed).

---

## 8. The 1.5.3 round: what the second device report produced

Three complaints, three different kinds of bug, and only one of them was in the
vision code.

### 8.1 The scan PDF could not be shared (a real, reproducible bug)

The 1.5.2 report contains the same exception three times:

```
IllegalArgumentException: Failed to find configured root that contains
/data/data/ir.atieh.formocr/cache/scans/scan_1796925151588.pdf
```

`ScanPdf.share` writes into `cache/scans/`, but `res/xml/file_paths.xml` only
declared `cache/exports/` — so `FileProvider.getUriForFile` refused every scan
PDF. The scans themselves were read fine; only the last step was broken.
Fixed by declaring the root, and the workflow now compiles resources before the
tests (it did not, which is why the XML was not exercised until the release
build).

### 8.2 The "last scans" tab rendered nothing (also real)

`AppBottomBar` took `onRecent = { scope.launch { results = null; query = "" } }`:
the tab cleared the search box and left the user on the same screen. Nothing was
ever rendered *for* the tab. The bottom bar now owns a real selection and three
tabs with content: خانه (the hero card, the session banner, search and the
record list), آخرین اسکنها (the same records with a count in the title bar and a
proper empty state), اعلانها (the last error, the running stage and the session
count in one place).

### 8.3 A 772 px gallery picture read 0 dates — and why that is not the reader's fault

The report's first scan is 772x1081. Its date cells were **79x25 px**: the writer's
digits are 3-4 px tall at that size, and no reader — skeletal or trained — can
segment ten slots out of that. What was wrong was the pipeline's silence: a page
below `MIN_LONG_EDGE` was passed through untouched.

It is now enlarged (up to 2.5x, capped at the 2400 px working size) before the
grid runs, and the review screen says so in its warnings. Measured
(`eval/SCANNER-BENCHMARK.md`, "اسکن ۱ با عرض 772 px"): the page reaches the reader
at 1694x2400 with 53 px cells — the size the reader is calibrated on — and reads
**10 of 38 dates** where it read nothing before. Ten, not thirty-eight, because
the detail was destroyed in the original capture; enlargement cannot create it.
The honest fix for that case is to capture with the camera, and the app now says
so instead of exporting an empty column.

### 8.4 The camera freeze: three mitigations, and what is still unknown

The 1.5.2 report contains **no camera capture at all** — every event in it is a
gallery pick — so there is nothing in it to diagnose the camera path from. What
could be done without a device is to make the failure mode impossible to hide:

1. **The decode can no longer kill the app.** `jpegToGray` catches
   `OutOfMemoryError`, halves the working width and retries once, logging both
   attempts. A slightly coarser page beats a process the system kills.
2. **A refused request is visible.** `beginScan` now returns whether it accepted
   the work, and the caller only navigates when it did; a second capture during a
   running scan says "پردازش صفحهٔ قبلی هنوز تمام نشده" instead of opening an empty
   review page.
3. **The shutter is labelled while it works.** The capture reports
   "رمزگشایی عکس…" and then "آمادهسازی صفحه…", and the existing 12-second
   watchdog still re-arms the button if CameraX never calls back.

What is *not* known: whether the freeze is an OutOfMemoryError (now survivable),
a CameraX callback that never arrives (now re-armed), or a main-thread stall
somewhere else. The build logs the heap budget, the decode width, the attempt
count and the timings on every press, so the next report taken **immediately
after a freeze** will name the stage. That is the one question this session
cannot answer without the phone.

---

## 9. The 1.5.4 round: a freeze with no log, and dates that disagreed with the page

The 1.5.3 report the user sent contains no camera event at all. It is worth
stating why, because it explains every decision below: the report is built from
the **in-memory** ring, the freeze happened **before** the 23:22:46 restart, and
the ring died with the process that had to be force-closed. The evidence existed
on disk (`diagnostics.log` is a rolling mirror) and was never read back.

### 9.1 What a freeze looks like from the outside

The screenshot is a live preview with a normal, enabled shutter, no stage text,
no error, and — according to the user — taps do nothing until the app is killed.
That combination has one structural reading: **the preview keeps drawing while
the main thread is blocked**, because the camera feeds the `SurfaceView`
directly. A blocked main thread cannot write its own obituary, which is why nine
rounds of "add a log line" produced nothing.

So a second thread does it: `MainThreadGuard` posts a heartbeat to the main
looper every 400 ms and, when a beat is 2.5 s overdue (and an activity is
visible), dumps the stack of every thread — `main` first — into `anr-log.txt`,
logs one line in the rolling log, and repeats at most every 20 s. The copied
diagnostics report now has a «قفل‌شدن رابط کاربری» section. If the freeze
happens again, the next message names the frame.

The event log itself is now seeded from the previous run: `AppLog.init` restores
the tail (last 300 lines / 24 KB) before the new session appends, and a marker
says «اجرای قبلی ناگهانی تمام شد». A report taken after a force-close therefore
shows the *frozen* run, not just the run after it.

### 9.2 Three structural changes to the capture path

1. **The decode left CameraX's thread.** `onCaptureSuccess` used to decode the
   JPEG, rotate it, convert to greyscale and run the preparation on the capture
   executor. CameraX cannot deliver the next frame while that thread is busy, and
   a blocked capture thread is a documented way for a camera to stop responding.
   It now copies the bytes, closes the proxy and returns; a separate
   `captureExecutor` decodes, and every Compose state write is posted to the main
   handler.
2. **Every state write is a main-thread write.** `busy`, `captureStage` and
   `onCaptured` used to be written from the capture thread. That "works" most of
   the time, which is worse than not working.
3. **Cancellation, not patience.** At 6 s a capture shows «لغو انتظار»; at 20 s
   the state is cleared unconditionally (it used to be 12 s with no way out).
   The pipeline has a 60 s ceiling (`AppState`), after which the scan gate is
   released and the user is told, instead of being refused with «هنوز تمام نشده»
   forever. A failed camera bind now offers «راه‌اندازی دوبارهٔ دوربین» and rebinds
   in place, instead of needing a process restart.

### 9.3 Dates that contradict the page

The export in the report is one month's sheet — thirty-eight rows of ۱۴۰۵/۰۷ —
and it contains «۱۴۰۵/۰۲/۰۴» (row 3), «۱۴۰۹/۰۷/۱۴» (row 18) and a «۲۲» (row 33)
sitting between rows that read ۲۷. All three left the reader as *confident*
values: 59 of 418 cells were flagged, none of them these.

`DateConsensus` now runs over the built rows and uses the page as evidence:

* the **month** is the one most confident rows agree on; a date that says another
  month is marked uncertain, and the note says which month the page is;
* the rows are **chronological**, so a day that steps backwards is marked (only
  the row that steps back — blaming the correct neighbour is how a review list
  stops being read);
* a date-shaped cell that cannot be a date (month 13, day 40) is marked on its
  own, even on a page too short to have a month.

It never rewrites a value. "The neighbours all say 27" is not evidence about
*this* cell's ink, and a scanner that silently invents a date is worse than one
that flags it. What it changes is where the reviewer's attention goes: these
cells now appear under «فقط نامطمئن‌ها» and in the confidence report.

### 9.4 The UI defects visible in the screenshots

* the export row (PDF / اکسل / CSV / اشتراک) was drawn **under** the gesture bar
  — `navigationBarsPadding()` was missing on the review screen's bottom bar, so
  the buttons were half cut off;
* the confidence report was five plain text rows; it is now a percentage card
  with the fraction it came from, three colour-coded count cards, and the caveat
  in its own panel, because "trust 0.62" is not a number anyone can act on;
* the data table gained a colour legend (مطمئن / احتمالی / نامطمئن / اصلاح), since
  the cell colours were the only explanation of the colours;
* the home screen's primary action is a gradient card with an explicit «شروع»
  pill instead of a flat fill that read as one more list item.

### 9.5 What is still open

* **The freeze is now diagnosable, not yet fixed.** The capture path changes
  remove the two mechanisms most likely to stall it, but until a report arrives
  with an `anr-log.txt` section there is no proof of the cause.
* **Handwritten digits at ~46 px are still misread about a third of the time.**
  Consensus catches the dates that contradict the page; it cannot recover a ۷
  read as a ۲ when the neighbours are consistent.

---

## 10. The Google Document Scanner, and what «مشکلی پیش آمد» actually means

The scanner screen can be handled by Google's ML Kit Document Scanner, which
returns cropped page images and a PDF. On a device with
`play-services-mlkit-document-scanner:16.0.0-beta1` pressing the button produced
Google's own message — «Something went wrong, please try again later» — and the
app said nothing at all, because the launch result was reduced to a single
`RESULT_OK` check.

### 10.1 Why the app was silent

| what happened | what the app saw | what the user saw |
|---|---|---|
| Play Services too old for the scanner module | `RESULT_CANCELED`, no data | nothing |
| the module download failed (no network, no disk, MDD error) | `RESULT_CANCELED`, no data | nothing |
| Google's scanner hit an internal error | `RESULT_CANCELED`, no data | Google's generic screen |
| the user pressed back | `RESULT_CANCELED`, no data | — |

Three different faults and one normal termination were all the same value. The
`ActivityResultContract` for `GmsDocumentScanning` wraps failures in an
`ApiException`; that exception was never read, so its status code — the one thing
that says *which* fault it was — was thrown away.

### 10.2 What 1.15.0 does

1. **Preflight, before Google's UI opens.** `GoogleApiAvailability
   .isGooglePlayServicesAvailable` and the installed GMS version are logged, and a
   non-`SUCCESS` code becomes a `ScannerFailure` with its Persian remedy instead
   of a screen that fails later with no explanation.
2. **A taxonomy, not a boolean.**
   `PLAY_SERVICES_MISSING · OUTDATED · DISABLED · MODULE_UNAVAILABLE ·
   MODULE_DOWNLOAD_FAILED · NO_DISK_SPACE · ACTIVITY_ERROR · UNKNOWN`, each with
   its own Persian sentence and its own advice (update Play Services, free space,
   connect once to download the module, …).
3. **The real evidence is logged.** `logLine()` records kind, exception class,
   status code, status name and message, and writes it to `CrashLog`, so a report
   from a phone contains the number that identifies the fault.
4. **Cancellation is not a failure.** `RESULT_CANCELED` without an exception is
   treated as the user changing their mind: no error, no fallback.
5. **A failure is never a dead end.** The message is shown and the app navigates
   to its own CameraX capture screen, which has always worked — so a broken Google
   path costs the user a retry, not the screen.
6. **OCR stays local.** The scanner only captures: pages and the PDF come back as
   images/pages, and recognition is done by the app's configured engine
   (PP-OCRv5 / digit CRNN / Tesseract `fas`). Nothing is sent to Google for OCR.
7. **Package visibility.** `<queries><package android:name="com.google.android.gms"/></queries>`
   is declared, so on Android 11+ the app can report the actual GMS version
   instead of "unknown".

### 10.3 What is not proven

The classification is a pure function of the exception and its status code, and
the preflight path is unit-tested; the scanner itself has not been run on a device
in this environment. If the message still appears, the
log now contains a line like

```
اسکنر ML Kit: خطا · MODULE_DOWNLOAD_FAILED · class=ApiException · status=13 (ERROR) · …
```

and that line names the next step. **Claiming it is fixed on hardware would be a
guess, and this document does not make it.**
