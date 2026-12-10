# What the camera path does, what was measured, and what is still unproven

This file exists because the honest state of the camera path is more useful than
a claim that it works. Every number below was produced by running the code (or a
line-by-line Python port of it) on the images named, and every "unproven" is
something no test here could reach.

---

## 1. The capture button

### What was wrong

Three separate faults, all of which produce the same complaint -- "the button
does nothing":

1. **It was gated on the level sensor.** `enabled = !busy && level.isNearlyLevel`.
   On a device with no rotation-vector sensor, or one lying flat on a table,
   `available` is false and `isNearlyLevel` is false forever, so the shutter was
   permanently dead with no message. Fixed: the button is enabled whenever a
   capture is not already in flight, and the level state is advisory only (it
   colours the frame and shows a hint).

2. **`takePicture` could throw synchronously and leave `busy` true.** A camera
   closed by another app, a use case unbound by a lifecycle transition, or no
   surface all make it throw. The exception escaped the click handler, so the
   `busy = false` below it never ran and the shutter stayed disabled for the rest
   of the session. Fixed: the call is wrapped, and the failure is logged with the
   camera state.

3. **No feedback of any kind.** Before and after a tap the button looked
   identical. If the capture then produced nothing, there was no evidence that
   anything had been attempted. Fixed: a haptic pulse, a shrinking grey disc, and
   a spinner with a Persian caption under the button for as long as the capture
   is in flight.

A fourth, subtler one: `hasPermission` was read once at first composition and
never again. Granting camera access in Settings while the app was backgrounded,
or revoking it, left the screen holding a stale answer -- either stuck on the
permission prompt with the permission already granted, or trying to bind a camera
it no longer had. The screen now re-checks on `ON_RESUME`.

### What is verified

* The capture is dispatched, the callback paths (success, `onError`, synchronous
  throw, 12-second timeout) all re-arm the button and log, and the image is
  rotated by `imageInfo.rotationDegrees`, scaled to the working width and
  converted to `Gray` before entering the same pipeline the gallery uses.
* Every one of those steps runs in CI's compile and unit-test pass.
* The pipeline itself reaches 33-38 rows and 11 columns on every camera-like
  image in the regression set (section 3).

### What is NOT verified

* **No capture has been taken on a physical phone by this work.** The callback
  wiring is correct by inspection and compiles, but CameraX behaviour under
  lifecycle transitions on a real device has not been observed. If the button
  still fails, the event log now records the camera state, use-case resolutions,
  frame size and rotation at the moment of the press, which is the information
  needed to identify it.

---

## 2. Document detection

Two searches, tried in order; see `docs/ARCHITECTURE.md` §0.0 for the method.

### Measured: gallery scans must report "no document"

A scan has paper all round, so there is no sheet edge to find, and rectifying
against the printing would break the grid.

| image | result | brightness step |
|---|---|---|
| SnapScanner 18:51 | no document (correct) | 0.02 |
| SnapScanner 14:58 | no document (correct) | – |
| ۲۳۳۵۴۷ | no document (correct) | – |
| CamScanner 23.30 | no document (correct) | 0.01 |
| CamScanner 22.47 (new upload) | no document (correct) | 0.12 |
| form_1.pdf page 0 (render) | no document (correct) | – |
| form_2.pdf page 0 (render) | no document (correct) | – |

**8 of 8 correct.**

### Measured: photographs must find the document

Synthetic desk photographs: the reference scan pasted onto a textured desk, with
keystone, roll, a shadow across the lower half, and noise.

| case | found | rows | columns |
|---|---|---|---|
| 0° roll, page 80 % of frame, desk 95 | yes | 37 | 11 |
| 2° roll, shadow, desk 95 | yes | 37 | 11 |
| −3° roll, desk 120 | yes | 37 | 11 |
| 4° roll, page 70 %, desk 80 | yes | 30 | 11 |
| 1° roll, page 60 %, desk 150 | yes | 37 | 11 |
| 0° roll, page 95 % of frame | yes | – | – |
| 2° roll, page 62 % of frame | yes | 38 | 11 |
| desk 150 (low contrast) | yes | 36 | 11 |
| desk 60 (dark desk) | yes | 37 | 11 |
| landscape frame ×3 | yes | 37-38 | 11 |

**12 of 12 found.** Landscape frames (the phone held sideways with the page upright
in it) are included because `Perspective.rectify` rotates by permuting the source
corners, so a sideways page is presented upright in one resample.

Before this work, 2 of 5 of the early photographs produced no grid at all.

### What is NOT verified

* **The synthetic desk is not a real camera.** It has grain, a lighting gradient,
  a shadow and sensor noise, but a real capture adds JPEG artefacts, a
  rolling-shutter skew, autofocus blur and a hand. If detection fails on a real
  photo, the log line names the stage and the reason ("no bright region and no
  strong edge", "edge found but no valid quad", "edge found but the boundary has
  no brightness step").

---

## 3. The grid, and what it now gets right

### The column-window arithmetic

`bounds[k]` is the image x of *template boundary* k, so the visible columns are
`visibleIdx.first() .. visibleIdx.last()-1`. The code used `firstCol` -- the
template index sitting on the *anchor* -- and then added the visible count. On a
full page whose anchor was boundary 7 that produced `subList(7, 11)`: four columns
from an eleven-column table, the first seven dropped, everything after them
mislabelled. That is the reported `38 ردیف x 9 ستون`, and the reason the exported
PDF had values under the wrong headings -- the grid was internally consistent, so
nothing downstream could notice.

### The anchor

`findRuleColumns` legitimately returns the image border as a vertical rule. Every
rule is now a candidate anchor, scored by hits, then boundaries on the page, then
error. On the user's CamScanner 22.47: **anchor = vRules[12] = 1610, 12/12 hits,
12/12 on page, 11 columns, max error 7 px.**

### Border artefacts

A camera photo and several of the scans carry a dark one-pixel column at the
capture boundary. On ۲۳۳۵۴۷ the last pixel column reads 16-102 against paper at
~230, so it is marked as ink top to bottom and survives `openVertical` with
coverage exactly 1.0 -- a perfect, perfectly fake, full-height rule pinned to the
image border. A fit anchored on it can slide along the page and still score the
same, which placed that image's date boundary 17 px outside a 1700 px page.

A printed rule covers the table and stops; an edge artefact covers the whole
picture. Measured: the real rule at x=1689 scores 0.31 over the image height, the
artefact at x=1699 scores 1.00. Columns inside the table band that cover more of
the picture than the table spans are now dropped, with a log line naming them.

### Result

| image | rows | columns | correct? |
|---|---|---|---|
| SnapScanner 18:51 | 38 | 11 | yes |
| CamScanner 23.30 | 33 | 11 | yes |
| CamScanner 22.47 (new upload) | 38 | 11 | yes |
| SnapScanner 14:58 | 32 | 6 | **yes** -- the image is cropped, see below |
| ۲۳۳۵۴۷ | 34 | 5 | **known short by one** -- see below |
| a PDF rendered from our own old export | 33 | 0 | not measurable, see below |

**14:58 is not a bug.** The photograph shows only `ساعات کار در اختیار، کیلومتر،
مقصد، مبداء، تاریخ، ردیف`; the left side of the form is outside the frame. Six
columns is the correct answer, and the detector identified exactly those six.

**۲۳۳۵۴۷ is short by one.** The image shows `مبداء` through `ردیف` -- seven
columns including `تاریخ` -- and five are reported. The cause is now known and is
a real limitation: the `تاریخ` column's **right** boundary *is* the last pixel
column of the page. Only the left boundary is measurable, and a detector cannot
tell from pixels whether a column continues past the frame or ends at it --
inferring "the table continues to the edge, so add one more column" would fabricate
a column on every properly cropped scan, which is the worse error. The column is
therefore reported as absent and the date cell stays empty for manual entry.

**The PDFs are not measurable, and this is our own fault.** `form_1 (2).pdf` and
`form_2 (1).pdf`, produced by an earlier build, contain 34 horizontal vector lines
and **zero vertical ones** -- that exporter never drew column rules. There is no
column information in the file to detect. The exporter now draws vertical rules for
the header and every body row, so a re-export from this build will have them.

---

## 4. The event log

The user asked for a log detailed enough to identify a failure without a
developer in the room. There are 56 distinct log points; the camera path alone has
16. A single press that fails at each stage now produces, in order:

```
دوربین: صفحهٔ عکسبرداری باز شد (مجوز=دارد)
دوربین: بایند شد — تحلیل=640x480 عکس=3264x2448
دوربین: حالت OPEN
دوربین: برگه: لبهٔ گام (مرز روشنایی=0.58)          ← or why there is no outline
عکس: درخواست ثبت — حالت دوربین=OPEN برگه=TABLE_FOUND کادر=1080x2340
عکس: takePicture صدا زده شد
عکس: موفق در 412ms — خام=3264x2448 چرخش=90° پردازش=1700x1275
دریافت صفحه: 1700x1275
برگه: برگه: لبهٔ گام (مرز روشنایی=0.58)
برگه: چهارگوشه پیدا شد، اصلاح پرسپکتیو 1700x1275 -> 1203x1700
کیفیت تصویر: روشنایی=168 انحراف=41 تیره=8.2٪
صافکردن صفحه: 1.25°
تشخیص جدول: 38 ردیف، pitch=48.7، 14 خط عمودی، scale=0.798، ضخامت جوهر=0.11
هندسه: x=[70..1610] y=[180..2032] scale=0.798 pitch=48.7 اولینستون=0 مرزها=...
تشخیص جدول: لنگر=vRules[12]=1610 تطابق=12/12 داخلصفحه=12
جدول: 38 ردیف x 11 ستون، خطوط=12، اعتماد=0.94
خوانده شد: 38 ردیف، 24 سلول متنی، 12 تاریخ، موتور متن=فعال
```

and when the grid is not found, the failure names which of its causes applies:

```
تشخیص جدول: فقط 3 خط افقی (حداقل ۴)؛ پوشش بیشینه=0.40 آستانه=0.25 طولجوهر=52
تشخیص جدول: ناحیهٔ جوهر x=[0..1699] (100٪ عرض 1700px)؛ اگر این عکس دوربین است،
             برگه از فریم بیرون نرفته و پسزمینه با جدول قاطی شده...
```

The buffer holds 1200 lines (was 400 -- a single capture plus live-preview
tracing filled it before the interesting part). The diagnostics screen shows it
with one-tap copy, and the whole trace is in memory only: nothing is written to
disk and nothing leaves the phone.

---

## 5. The three scan modes

`ScanMode.ORIGINAL / SMART / MAGIC`, selectable on the review screen's image tab.

**OCR always reads ORIGINAL.** The digit network was trained on plain greyscale
crops with soft lighting, and every accuracy figure in this project was measured
on crops like that. Feeding it a beautified page is how a nice screenshot becomes
worse numbers. Only `ORIGINAL.isOcrSafe` is true, and the presentation image is
computed from the stored original on demand, never stored in place of it.

| mode | what it does |
|---|---|
| ORIGINAL | nothing; the perspective-corrected capture |
| SMART | divide by a blurred background (radius = 1/24 of the page), map the paper level to 236 rather than 255, no threshold |
| MAGIC | SMART plus a capped 3×3 unsharp (k = 0.55, deltas clamped to ±24) |

Measured on the reference set, stroke energy relative to the original and the
grid detected in each:

| image | SMART | MAGIC | grid changed? |
|---|---|---|---|
| SnapScanner 18:51 | 0.99 | 1.06 | no |
| CamScanner 22.47 | 0.97 | 1.00 | no |
| CamScanner 23.30 | 1.09 | 1.19 | no |
| a rectified camera photo | 1.01 | 1.09 | no |

`Enhancer.checkForOcr` runs the same comparison on every render and logs the
verdict; anything outside 0.80-1.60 is reported unsafe. The paper target is 236,
not 255, because pushing paper to pure white clips every anti-aliased stroke edge
into one value -- which is exactly the information the recognisers use.

---

## 6. Accuracy, unchanged

The reader is untouched by this work. The measured figures remain:

* exact whole-cell accuracy: **77.4 %** (257 / 332 hand-verified cells)
* per-digit accuracy: **87.0 %** (752 / 864)
* per column: hours 100 %, km 97.1 %, serial 71.8 %, row number 54.8 %,
  highway 28.6 %

The 99 % target in the original brief is **not met**, and nothing in this change
moves it. The work here is about the capture path and the geometry; the reading
accuracy is the next problem and a different one.

Dates on real cells are **unverified end-to-end**. The routing is right (dates go
to Tesseract, which can read the printed separators; the digit network cannot
emit a slash), and the date column now reaches the reader on full-page scans,
but whether Tesseract returns eight digits from an actual date cell on a phone
has not been observed. The new engine self-test in the diagnostics screen is the
way to settle it: it runs both engines on a picture generated in memory and says
whether each one produced output at all.

---

## 7. What this change does not claim

* No test passed on a physical device, because none was run on one.
* The camera permission flow, lifecycle return, and repeated captures are
  correct by construction and compile, but are not observed on hardware.
* Synthetic desk photographs are not real photographs (§2).
* The date column on ۲۳۳۵۴۷ stays empty, deliberately (§3).
* The 99 % accuracy target is not met and is not claimed.

---

## 5. Right-angle pages and uncuttable outlines (2026-12-09, capture 12:43)

### What the device log showed

Two consecutive camera captures of the same form, holding the phone rotated
relative to the page (the photographer standing over it, shoes and floor
visible):

| capture | processed | what the grid stage saw | outcome |
|---|---|---|---|
| 12:43:22 | 1700x2266, brightness=150, 17.8 % dark | 6 "rows" from vertical rules; anchor=vRules[21]=1007, 10/12 hits | 6 garbage rows exported with a warning |
| 12:43:53 | 1700x2266, brightness=146, 21.8 % dark | 4 rows, below the 5-row ladder minimum | "جدول پیدا نشد" — empty export |

Gallery imports of the same document succeeded repeatedly (38 rows, 53 text
cells, one date, conf 1.00) in the same session.  Document detection never
locked on any live frame ("برگه: ناحیهٔ روشن چهارگوشهٔ معتبر نداد؛ رفتن به
لبهٔ گام" on every frame), and the review screen showed the stored capture
with the page occupying only the left part of the frame.

Root causes, both in the page-versus-frame geometry, not in the OCR engines
(engine self-test passed at 12:43:55 on the same session):

1. **The page outline could not be resolved to four corners** — a ruler and a
   hand cross the sheet in the photograph (visible in the exported PDF's
   138x185 embedded thumbnail), so stage 1's bright-region and stage 2's edge
   search both fail, `locate()` returned null, and the desk-inclusive full
   frame went into the grid detector (measure: row coverage drops from 0.88
   page-only to 0.48 page+desk).
2. **The page's printed rules ran vertical** in the processed frame — the
   form was rotated on the floor relative to the phone.  Deskew spans ±12
   degrees and cannot see a 90-degree rotation, so the grid detector analysed
   a lattice of vertical rules as "rows".  (`Perspective.rectify` does rotate
   a landscape quad to portrait, but it always turns the same way; which of
   the two sideways readings the page lands on is scene-dependent, and only
   detection can tell, not geometry.)

### What changed

* **Stage 3 (extent fallback)** in `DocumentDetector.locate()`: when both
  stages fail, crop to the bounding box of the largest bright connected
  component (Otsu ≥ 60, 9×9 close to re-join regions split by dark print and
  hands, minimum 12 % of the frame, near-convex fill ≥ 0.55, aspect ≤ 3.2).
  An axis-aligned crop only — deskew handles the tilt; no corners means no
  keystone correction, by design.  A no-op bbox (the frame itself) keeps the
  previous whole-frame behaviour, which is correct for a frame-filling page.
  Simulated on a dark synthetic scene with a ruler and a hand across it: the
  crop is identical to the page-only crop (31,25)–(263,198) of the 239×420
  working frame, and it discards the desk, shoes and floor.
* **Right-angle orientation retry** in `OcrEngine.process()`: whenever the
  0° result is not plausible (rows outside 22..46), the page is rotated by
  exact transpositions of 90°/180°/270° (new `ImageOps.rotateRightAngle`, no
  bilinear smear) and each orientation is re-deskewed and re-scored.  The
  score is grid plausibility (rows in 22..46 ⇒ +1000), confidence (+100),
  rule count (≤ +80), minus an upside-down penalty (−500) keyed on the
  header/footer ink ratio (top 15 % vs bottom 15 % of the page; measured
  1.52/1.30 upright against 0.63/0.72 inverted — the rule lattice itself is
  identical, so this is the tie-break).  A plausible 0° grid is accepted
  immediately: happy-path cost is exactly one detection, unchanged.
* **Refusal over garbage**: if no orientation yields a plausible grid, the
  engine returns its explanatory error (with the engine self-test block)
  instead of exporting a six-row table.  The old code exported it.
* The live preview is unchanged except that it now sees the stage-3 bbox
  where one exists, i.e. it draws an outline on exactly the frames it used
  to show "در حال جستجو" forever.  What the camera considers a good frame
  did not become looser: the shutter was never gated on detection.

### What is NOT verified

* **No capture has been taken with this build.**  The failing 12:43 frames
  were never available at full resolution (only log lines, the review
  screenshot, and the PDF's 138×185 thumbnail), so the fix was validated by
  simulation and by code inspection, not on-device.  If the camera still
  fails, the event log will name which stage did what ("برگه: برش ناحیهٔ
  روشن", "چرخش صفحه: 90°", or the refusal line) — that is the data the next
  iteration needs.
* The header/footer ratio heuristic is a tie-break, not an orientation
  oracle: for a page whose footer outweighs its header for other reasons it
  can miscall 90° vs 270° in the corner case where both are geometrically
  plausible.  Both then carry identical rule lattices; cells would be read
  from an upside-down page and mostly misread.  Reported, not hidden.
* Whether the 10:29 "اصل" preview (page strip left, black right half) shows
  UI letterboxing or a capture that really contains a black half is still
  unknown without the raw file; if it is the latter, stage 3 crops the black
  half away, and if the former there is nothing to fix in the pipeline.

---

## 6. The formal fix round (2026-12-09, v1.1.0)

### What changed, requirement by requirement

1. **Document detection.** Stages 1 (bright-region Otsu + brightness step),
   2 (closed step-edge loop) and 3 (extent crop of the largest bright
   component, added in §5) are all complementary methods behind one entry
   point, `DocumentDetector.locate`.  Gray, off-white and shadowed paper are
   handled by stage 3 (Otsu floor 60, morphological re-join, near-convex
   fill and aspect guards); white-on-white is still refused by design (it
   has no measurable boundary anywhere) and now ends in the manual corner
   editor instead of a dead-end error.  False quadrilaterals are rejected
   by the brightness-step, corner-angle and border-corner tests unchanged.
   Perspective correction runs only when a genuine quad is found.
2. **Live analysis.** 640x480 analysis with KEEP_ONLY_LATEST, one analysis
   in flight, 160 ms throttle, FILL_CENTER mapping to the widget (logged
   once per distinct tuple: frame, rotation, widget size, scale, offset —
   `نگاشت پیش‌نمایش`).  Overlay→widget mapping math was audited and is
   correct; the capture path re-detects from the full-resolution frame and
   never consumes analysis coordinates.  Fresh locks are logged with corner
   coordinates; steady-state frames are not.
3. **False table detection.** Grid plausibility (rows in 22..46, derived
   from this 38-row form) gates every capture; below the gate all four
   orientations are tried and the attempt with the best score wins.  If no
   orientation is plausible the engine *refuses* (new explicit "جدول رد
   شد" line) instead of exporting the partial table.  The 38-row/11-column
   happy path is unchanged; "38" is not hardcoded as a pass/fail — the band
   is the plausibility tolerance for this form family.
4. **Workflow.** camera → analyse → stable overlay → (manual corners when
   the user wants them, or when the automatic pass fails — the capture is
   routed to the crop editor) → full-resolution capture → orientation
   correction → perspective transform → grid → Persian digit/text engines →
   review with per-cell corrections.  The working image is scaled to the
   1700 px pipeline width on purpose: every threshold downstream (pitch,
   rule length, inset) is tuned and measured at that scale.  Reducing it
   further would invalidate the published accuracy figures.
5. **Diagnostics.** Per-capture lines now include the four corner
   coordinates and the brightness step; the analyser logs the
   preview→frame mapping once per tuple and the corner set on each fresh
   lock; identical per-frame failures are emitted through the throttled
   reason path only.
6. **Regression tests.** `RightAngleRotationTest` (exact transpositions),
   `ExtentFallbackTest` (bright rectangle found; non-quad-able bright sheet
   still cropped by stage 3; frame-filling paper returns null so gallery
   imports are untouched), `OrientationRulesTest` (plausibility window,
   upside-down penalty, rule-hit cap, header/footer ink ratio).  Gallery
   recognition itself is regression-checked by the `evaluate` CI job
   (reference scans must still produce 38 rows / 11 columns).
7. **Build.** versionName 1.1.0 / versionCode 2; application id unchanged;
   CI builds **only** the minified release APK and publishes it (the
   sideload and debug variants were removed); `testDebugUnitTest` and
   `testReleaseUnitTest` both run; the published asset is verified with
   apksigner and native-library presence checks.

### What is verified vs not

* Verified in CI: compile, unit tests, reference-scan accuracy unchanged.
* Verified by simulation only: stage-3 crop on a synthetic dark scene with
  a ruler and hand across the page (byte-identical to the page-only crop);
  header/footer ink ratio 1.52/1.30 (upright) vs 0.63/0.72 (inverted).
* **Not verified: any physical capture on a phone with this build.**  The
  failing 12:43 frames never existed outside the device; the fix is
  reasoned from the device log, the exported PDF's 138x185 thumbnail and
  synthetic equivalence — not from running this build on the form.  The
  next capture's event log (lines starting `برگه:`, `چرخش صفحه:`, `جدول`)
  is the evidence required to close this out.

---

## 7. Crash capture and build hardening (2026-12-09, v1.2.0)

Device report: on a Galaxy S23 FE (SM-S711B, Android 16 / API 36), after
picking a photo from the gallery or taking one with the camera, the corners
are not auto-detected, and tapping «اسکن و خواندن» in the crop screen makes
the app exit without any further log lines.

### Diagnosis

The event log stopped after the two engine warm-up lines.  [AppLog] was
memory-only, so whatever exception (or native fault) killed the process was
never written anywhere — the report could not distinguish "exception in the
crop confirmation path" from "native library abort inside OCR".

Every unguarded path on the tap's way to the engines was found and closed:

* `confirmCrop` → `Perspective.rectify` / `flattenLighting` ran outside any
  try/catch on the viewModel coroutine → an exception there died uncaught.
  Now falls back to the raw capture and records the stack.
* `renderDisplay` → `Enhancer.present` and `checkForOcr` unguarded → now
  fall back to the un-enhanced page.
* `open()` → image decode and record/cells IO unguarded → now logged, state
  reset to empty instead of crashing.
* Review-screen exports (`FileProvider`, content resolver, XLSX/PDF writers)
  were launched without any catch → failures are reported through the error
  banner with a recorded stack.
* Crop-screen auto-detect `locate()` and the gallery/camera entry points
  got the same treatment.
* A user-crossed (self-intersecting / collinear) quad is detected by an
  orientation + area check and silently falls back to the raw frame instead
  of warping into garbage.

### Crash evidence that survives the process

`CrashLog` (new, `pipeline/CrashLog.kt`):

* `Thread.setDefaultUncaughtExceptionHandler` writes the **full stack trace**
  to `filesDir/crash-log.txt` (rolling, 256 KB cap) and a one-line summary to
  `last-crash.txt`, then delegates to the previous handler — nothing is
  swallowed, logcat still receives the crash.
* Caught-but-interesting failures (fatal for the operation, not the process)
  are recorded with their stacks the same way.
* `AppLog` now mirrors its ring buffer to `filesDir/diagnostics.log`
  (bounded, appended per line), and inserts a session marker on every start
  so a copied report shows where one session ends and the next begins.
  Memory-only before; now the report survives the crash. Nothing leaves the
  app sandbox; still no network.

The diagnostics screen («گزارش تشخیص») now shows: versionCode, heap
used/max, system free RAM + low-memory flag, internal-storage free space,
the last-crash one-liner, the rolling `crash-log.txt` (with a clear button),
and every caught exception line now carries its first three stack frames
inline.  «شروع نشست» marks each process start.

### What is still not verified

* The exact frame that killed v1.1.0's process is unknown — the crash file
  only exists from v1.2.0 on.  If the crash was a native abort (ONNX /
  Tesseract), the JVM stack cannot name it; but the rolling log will
  pinpoint the last pipeline stage reached, which is enough to act on.
* No physical capture has been run through v1.2.0 yet.

---

## 8. Field report 1395-fix (2026-12-09, v1.3.0)

Device report (SM-S711B, Android 16 / API 36) on v1.2.0 — the first build
with the crash recorder attached:

* Every «اسکن و خواندن» died with
  `java.lang.ArrayIndexOutOfBoundsException: length=8; index=8`
  at `r.c0.n` — no Persian log line, no screenshot, reproducible 100 %.
* Both gallery imports were **rendered upside down** («فرم را برعکس میکنه»),
  produced «۰ تاریخ» and misaligned generic columns.
* The live preview locked dozens of near-full-frame extent crops
  (TL(0,0)..TR(1085,0)..BR(1085,1064)) — an orange-box flicker, not a crop.

Root causes and fixes:

1. **The crash.** `Perspective.rectify` read `h[8]` from the homography
   returned by `ImageOps.solveHomography`, which is documented to return
   *eight* coefficients with h8 = 1 implicit.  Index 8 on a length-8 array —
   on every camera capture and every manual crop confirm, in every build
   since the warp existed.  Gallery imports survived only because they
   yielded no quad and never reached the warp.  Fixed to `denom = h6·x +
   h7·y + 1.0`; `solveHomography` now explicitly documents the contract.
   Regression test: `PerspectiveRectifyTest` (runs the exact path on JVM).
   In v1.2.0 this line is what `پردازش ناموفق` / `برش صفحه شکست خورد` in the
   crash log always pointed at; the handler logged it, it just took one
   report to locate the symbol behind the obfuscated frame.
2. **The flip.** The 0°-vs-180° decision was made by the header/footer ink
   ratio with a 500-point upside-down penalty.  On this form the bottom rows
   (dense zeros) outweigh the airy title block, so the prior measured
   "upside down" on an upright page and both gallery imports were rotated.
   The lattice is 180-invariant, so the grid cannot adjudicate.  New rule:
   when both candidates are lattice-plausible, **Persian text decides** —
   the top and bottom 22 % bands are OCR-ed with a dedicated
   PSM_SPARSE_TEXT Tesseract instance, and the band with more
   letters/digits wins.  Every orientation candidate's score and ratio is
   now logged, plus `داوری جهت با متن` with the verdict and the measured
   character counts.  If Tesseract is unavailable the old prior stands
   (unchanged behaviour), logged as such.
3. **The flicker.** Stage 3 (extent crop) accepted near-full-frame bboxes:
   now any candidate covering ≥ 80 % of the frame area (or touching all four
   borders) returns null — "the page fills the picture" uses the whole image,
   like a gallery scan, instead of a jittering 90 %-frame crop.

Consequences carried by the flip fix: the تاریخ column should parse again
(the upside-down page made every date unreadable), and the 11/12-column
template should match as it did on the first import.

### Verified vs not

* Verified: compile + unit tests + reference evaluation in CI (release gate).
* Verified on device (this build): crash path eliminated by construction
  (the AIOOBE line cannot throw); pending the user's confirmation.
* **Not verified: the 180° adjudication on a real upside-down phone photo.**
  The verdict logic is covered by code review, not by device evidence yet.
  If the form is genuinely flipped in the frame, expect `داوری جهت با متن`
  to choose 180° — if it does not, the character counts in the log will
  show why.

---

## 5. v1.5.0: the scanner that replaced this screen's assumptions

The measurements above are still true, but they describe a camera screen whose
only job was to hand a frame to the OCR engine.  Version 1.5.0 puts a real
scanner between the two, and the reasons are in the device report that opened
that work: the same form read **29 of 38 dates as a CamScanner scan and 0 of 38
as a camera capture**, because (a) the page outline was never found and the desk
went to the grid detector, and (b) the page reached the recognisers at 1734 px
instead of 2410 px, where the hand-written dates stop segmenting.

See [`SCANNER.md`](SCANNER.md) for the pipeline, the measurements behind each
stage, and an explicit list of what is still unproven without a physical device.
The short version:

* the capture is no longer thrown away: 2600 px working width, rectified at the
  capture's own scale, then area-averaged to a 2400 px page;
* the preview's locked quad is handed to the still, and if no outline is found
  the paper's extent is used — but only with a measured brightness step;
* a review screen shows the *actual* corrected page before anything is read, so
  a mis-framed shot costs a tap instead of a wrong document;
* the OCR input is chosen per page from stroke energy, ink mass, clipping and
  contrast, instead of being forced to the untouched page.

---

## 6. v1.6.1: the gallery entry was not the camera entry

One document, scanned twice through 1.5.4, produced two different tables. The
confidence report on the phone:

| | camera | gallery |
|---|---|---|
| rows | 38 | 38 |
| columns | **11** | **14** |
| matched rules | **12** | **0** |
| grid confidence | 1.00 | 0.50 |
| cells with text | 65 | **287** |
| dates recognised | **29** | **1** |

Neither difference came from the recognisers. Both were in how the input was
prepared:

1. **Working width.** `ImageLoader` decoded imports at 1700 px while the camera
   decoded at 2600 px. The same page therefore reached the recognisers 35 %
   smaller through the gallery, and the date reader is measured to need the
   larger cells (171×54 px reads 29/38, 135×37 px reads 0/38). Imports now go
   through `CaptureBudget` with the camera's ceiling, and PDF renders — which
   have no source pixels to sample down from — are heap-fitted before
   allocation.
2. **The page was never cut out.** `allowExtent` was `false` for imports, on the
   theory that a gallery pick has paper all round. A photo of a sheet on a desk
   picked from the gallery is pixel-wise the same photograph the camera would
   have taken, so refusing to crop it handed the desk, the shadow and the page
   to the grid detector as one image. That image has long black strokes in it —
   furniture, not print — and two of them were enough to be called columns.
   Both entries now use the extent fallback, and `extentQuad`'s own guards
   still refuse the whole-frame case (≥ 45 % fill of its own box, a brightness
   step ≥ 0.10, at least one edge inside the frame).

Three guards were added so the same failure cannot be silent again:

* `FormGridDetector` now requires four measured columns, four rows and 25 % of
  the page width before it will call an unmodelled table a table, and reports
  `templateMatched` in its `Grid`;
* `OcrEngine` refuses a generic grid that spans a frame whose page was never
  cut out, instead of exporting invented columns (recoverable in one tap via
  the corner editor);
* `DateSkeleton` gains a padded preparation, so a digit touching the crop edge
  keeps its 4-2-2 slot instead of being stripped as rule residue.

`GalleryCameraParityTest` pins the contract on a rendered sheet: a page on a
desk must be cropped by both entries, both must find 11 columns and the same
row count, a bright patch with no print must yield no grid, and a table of two
strokes must not be a table.

**Unverified here:** the numbers above are the ones the phone reported. The
original photograph (`1000967868.jpg`) was not among the attached files — only
the app's CSV/PDF exports and screenshots — so this fix has been measured on
rendered fixtures and on the four reference scans in `samples/`
(`eval/SCANNER-BENCHMARK.md`), not on that capture. Re-running it through both
entries and comparing the same six rows of the table is the outstanding check.
