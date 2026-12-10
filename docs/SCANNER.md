# The scanner: what it does, what it measured, what is still unproven

This document describes the document-scanner work added in v1.5.0
(`versionCode 6`). It is written the same way as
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

* `./gradlew test` — the whole unit-test suite, including the new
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
* `./gradlew assembleRelease` + the APK verification steps already in the
  workflow (zip integrity, required assets, native libs, **no INTERNET
  permission**, `apksigner verify`).
* `git diff --check` before the commit.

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
* **The date-skeleton improvement is inferred, not yet measured end-to-end on
  this build.** The evidence is the device log (24/38 % larger cells read
  29/38 versus 0/38) and the fact that no threshold between the pipeline and the
  recogniser is expressed in absolute pixels — but the honest statement is that
  the next capture on the user's phone is the experiment that settles it.
* **Curved pages are not corrected.** A single homography cannot uncurl a page
  that is physically bowed; the pipeline rectifies the four corners and nothing
  more. This is a deliberate limit, not an oversight.
* **Colour is not preserved.** The app converts every capture to luminance
  immediately (that is what the OCR models were trained and measured on), so the
  scanner's "colour" modes operate on a greyscale page. Keeping a colour copy
  would double the memory of every page for a form that is black print on white
  paper.
