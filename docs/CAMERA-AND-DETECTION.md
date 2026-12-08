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
