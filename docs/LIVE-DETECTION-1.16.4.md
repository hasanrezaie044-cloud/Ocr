# Live detection on the user's own frames — 1.16.4 (code 27)

## What the recording showed

Three stills from `Screen_Recording_…_CamScanner.mp4` (20 s, 720x1560) were
inspected.  They are in `samples/live-scene-{05,10,14}s.jpg` (the camera area,
720x1135) and prepared for the JVM tests as PPM by
`tools/bench/prepare_images.py`, because the colour path needs chroma.

* 00:05 — the sheet in a metal holder, a **fixed cyan rectangle on the preview's
  own edges** (measured: x≈0 and x≈1078, y≈300 and y≈2002 in the screenshot);
  the sheet inside it is smaller and tilted.  No quad follows the paper.
* 00:10 — the phone swings across the carpet, the sheet half out of frame; the
  same fixed rectangle, still on the frame's edges.
* 00:14 — the captured photo opened in the gallery, no detection overlay.

So the reference app does **not** track the page before the shutter; it crops
afterwards.  Our scanner's requirement is the opposite, which is why the
following was added rather than copied.

## What was added

1. **`pipeline/PageColorMask.kt`** — a paper-likelihood mask from luma, chroma
   and local variance: bright (60th percentile of the frame, floor 150),
   unsaturated (≤ 45), and locally uniform (3x3 variance ≤ 90).  It produces a
   normal `Gray`, so the existing `DocumentDetector` cascade runs on it
   unchanged — no second detector.
2. **A colour fallback in `DocumentAnalyzer`** — only when the grey cascade finds
   no page at all; the same accept/reject rules then apply.
3. **Masking the area outside the detected sheet** in the live overlay, using the
   detector's own four points, so "which white thing did it lock on" is visible
   instead of inferred.  Corner markers and the table/page colour split were
   already there.
4. **`LiveSceneTest`** — measures both paths on the three frames and writes
   `eval/LIVE-SCENE.md`, plus two synthetic tests for the mask (carpet removed,
   paper kept; neutral chroma is zero saturation).

## The measurement, on the user's three frames

`eval/LIVE-SCENE.md`, written by CI (`LiveSceneTest`):

| frame | size | grey cascade | colour mask share | colour cascade |
|---|---|---|---|---|
| live-scene-05s (sheet in holder) | 720x1135 | **no page found** | 39.0 % | no page found |
| live-scene-10s (mid-swing) | 720x1135 | **no page found** | 38.9 % | no page found |
| live-scene-14s (sheet on carpet) | 720x1135 | **no page found** | 35.7 % | full-width box (rejected) |

That is the answer to "does the scanner see the page before the shutter": **on
this scene it does not**, on either path.  The third frame's colour answer spans
the whole frame — page and white floor merged into one bright component — and a
full-frame box is not a page, so the fallback now also requires the quad to cover
10..90 % of the frame before it is used.  The existing `LiveDocumentGuard` would
have rejected it for the outline anyway, but a false lock must not reach the
automatic-capture engine at all.

## Measured limits (honest)

The Python prototype behind the mask separated the **carpet** well (the rug's
patterns drop out of the mask entirely) but could not separate the **sheet from
the white tiled floor** in the 00:10/00:14 frames: both are bright and
unsaturated, and the largest bright component covers page and floor together
(min-area rectangle ≈ 49-51 % of the frame, spanning nearly the whole image).
White paper on a white background is the case this cue cannot solve, and the
test's own report says what each frame produced rather than asserting a
success it does not have.

The next step that the measurement points to is **anchoring on the printed
table** — high contrast even when the sheet's edge is invisible — and inferring
the page around it.  That is not in this release.

## 1.16.5 — the page inferred from the table

`pipeline/TableAnchoredPage.kt` reconstructs the page around a *measured* table
when the sheet's own edge cannot be seen: the table is found on the frame itself
(`FormGridDetector.hint`), the page is expanded around it by 5.5 % of the table's
short side, and the result is flagged `estimated` from the pipeline through to the
overlay — solid line for a measured edge, dashed amber line for an estimate, plus
the sentence «کادر خط‌چین: لبهٔ برگه دیده نشد؛ از روی جدول تخمین زده شد».

Two refusals keep it honest: a table covering less than 12 % of the frame is not
a page, and one covering more than 96 % means the sheet runs off the frame, so
the page's extent is unknown. Auto capture is *told* the estimate is not a page
edge (it receives no quad), so the shutter never fires on an inference — the user
can still press it.


## 1.16.6 — the lattice crop, measured and *not* "fixed" blindly

The user's failing export came from `PageLocator.Source.LATTICE`: the sheet's
outline was not found, so the **table's printed border** was used as the page.
That export carried **37 rows (one header band lost above the table), 11 columns
instead of 13 (outer columns clipped) and an empty date in every row** — all three
symptoms explained by one crop.

The obvious repair — grow the lattice quad outward by the sheet's printed margin
(5 % of the lattice) — was implemented, and **our own benchmark rejected it**:
`CornerBenchTest` measured the resulting crop on
`capture-cloth-2400x1800.pgm` at **1.47× the table's area**, which is a crop of
the photograph rather than of the form.  Shipping it would have replaced one
mis-crop with another, on the very fixture that was added to catch that mistake.
So it is reverted, and what remains from this release is the measurement:

* `samples/live-capture-lattice-2158.jpg` — the review screen's own rectified
  page, cropped out of the user's screenshot at 980×1280;
* `LiveCaptureTest` — runs the grid detector on exactly that page and writes
  `eval/LIVE-CAPTURE.md` (rows, columns, template match, pitch, confidence).

The next attempt at the margin has to be **derived**, not assumed: the lattice's
own rule pitch says how big a printed cell is, and the header band's height above
the table's top rule can be estimated from it; that is measurable on this fixture
and can be checked against the 38-row truth before it is allowed to change a crop.
