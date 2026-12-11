# Scanner audit: professional document-capture techniques vs. this project

Measured on 2026-12-11 against commit `26da69d` (1.12.0 / versionCode 18), using
the three real images in the task: the FormCamScanner reference scan
(2134×3000), a real camera photograph of the same form (2992×2992) and the
`برگه پیدا نشد` capture (2400×1800 sensor frame, available only as the 825×1090
render the review screen showed).

This document exists because the mission's first requirement is research and
diagnosis before code. Everything below is either a measurement taken with
`tools/bench/diagnose_detection.py` or a statement about a named source file.

## What is publicly documented, and what is not

CamScanner's own algorithms are not published. What *is* documented is the
standard family of techniques that every scanner of this class uses, plus one
commercial team describing its pipeline in detail:

* **Readdle (Scanner Pro), “Inside ScannerPro: the tech behind perfect scans”** —
  custom edge detector, Hough transform for straight lines, quadrilaterals
  assembled from line intersections and **scored by the edge-detector's
  probabilities**, then a DNN segmentation stage, then keypoint detection for
  live preview, and a two-stage capture (cheap live detector, heavy refiner on
  the still). It also states the classical pipeline's failure mode in the
  authors' own words: “low-contrast backgrounds, or complex cases (e.g., a white
  document on a white table) could trip up the edge map”. That is exactly the
  scene this project fails on.
* **`hassankhanorakzai/camscanner`** (open implementation, OpenCV.js) — documents
  the same structure: colour-aware Canny (gray + R/G/B channels), brightness and
  saturation segmentation, max-area four-corner shape on the convex hull,
  candidates **scored by how much of each side lies on a real edge, not by
  area**, and the output aspect ratio estimated from the projected corners using
  **Zhang & He (2007)** rather than from side lengths.
* **Sauvola & Pietikäinen, “Adaptive Document Image Binarization”, Pattern
  Recognition 33(2):225–236, 2000** — the local mean/variance threshold
  `T = m·(1 + k·(s/R − 1))` that suppresses the blank-region noise Niblack
  produces. Tesseract 5 ships Sauvola and Adaptive Otsu as selectable
  thresholding methods precisely because its internal global Otsu is documented
  as “suboptimal if the page background is of uneven darkness”.
* **Suzuki & Abe (1985)** — border-following contour extraction, the definition
  of “a contour” that OpenCV's `findContours` implements; OpenCV's
  `approxPolyDP` + `convexHull` + `warpPerspective` is the reference shape of
  every open document-scanner recipe.

Nothing here claims knowledge of CamScanner's internals. The claim is narrower
and testable: the techniques above are the ones that make the difference between
`برگه پیدا نشد` and a crop, and this project implements some of them partially.

## Research comparison

| # | Area | Professional technique | Existing Atieh implementation | Measured weakness | Proposed offline solution |
|---|------|------------------------|-------------------------------|-------------------|---------------------------|
| 1 | Document boundary detection | Canny with hysteresis (adaptive thresholds from the gradient histogram) → closed contours | `DocumentDetector.edgeMask`: Sobel magnitude, threshold `max(otsu(mag), 0.12·peak)`, then `close(9)`+`open(3)` | On the 2992² photo the cut lands at **88** (otsu) giving an **11 %** mask; **no connected region ≥ 12 %** of the frame survives, so stage 2 never produces a candidate. On the sofa frame the same stage yields **21.8 %** mask and `close(9)` welds sheet to furniture | Canny with hysteresis; **border-following contours** (Suzuki–Abe) instead of component outlines, so each enclosed loop is its own contour and the printed grid stops polluting the page's hull |
| 2 | Four-corner detection / contour validation | `approxPolyDP` on each contour, convexity + area + right-angle checks, **candidates ranked by edge support, not area** | `quadsOf` + `approximateQuad` (Douglas–Peucker sweep), `edgeSupport` ≥ 0.55, MIN_QUAD_AREA 0.70, MIN_FILL 0.75 | Measured on the 2992² photo: the whole printed grid is **one** edge component (2 596 px); its convex hull needs **10** points and DP lands on **5**, so no quad exists even though the page's outline is in the same image | Contour-based candidates + greedy vertex removal to four (drop the corner with the smallest area loss) + ranking by side support |
| 3 | White-on-white / low-contrast capture | Documented as the classical pipeline's hard case; commercial fix is a segmentation/keypoint DNN | Brightness-step veto only: `hasBrightnessStep` requires **step ≥ +0.22** | Sofa frame: **+0.027**. 2992² photo, across the printed frame: **−0.100** (the table is inkier than the paper margin). Both rejected; every brightness-based path is blind | Keep the positive-step rule as the *primary* discriminator (it is what protects gallery scans), add (a) a **polarity-agnostic seam** test — a thin dark *or* bright transition within ~1 % of the side — and (b) a **paper-like-outside** veto: if the area outside the quad is bright *and* flat, the quad is printing inside a page, not a sheet |
| 4 | Fallback when one method fails | Always-available fallback + confidence score; never a dead end | `PageLocator`: hint → outline → extent; `Source.NONE` on failure, then the pipeline processes the whole frame | On the sofa frame all three paths fail and the whole frame (sofa, rug, picture frame) goes to the grid detector | Lattice anchor: if no quad passes, and ≥ 6 regularly spaced horizontal rules exist, crop to the lattice + 2 % margin. A form always has a lattice; a sofa never does |
| 5 | Perspective correction | Homography from four points, output size from the **true aspect ratio (Zhang & He 2007)** | `Perspective.rectify`: homography, but the target size comes from **mean side lengths** + 1 % margin | Tilted pages get a slightly wrong aspect (the naive estimate is exactly the one the referenced implementation keeps only as a fallback) → digits subtly squashed; harmless for straight-down shots, not for the 2992² photo | Zhang–He aspect from the homography; keep the existing margin logic |
| 6 | A4 normalisation without stretching | Rectify to the document's own ratio; A4 is a *consequence* of a correct aspect, never a forced target | Same policy (documented in `Perspective.rectify`), which is correct | None observed — this project already refuses to force A4. Recorded here so it is not “improved” into a stretch later | Keep. Add a test pinning it |
| 7 | Shadow removal / illumination | Background division: estimate the paper surface with a large blur, divide, renormalise; then threshold | `Perspective.flattenLighting` + `Enhancer.magicColor` / `documentColor` (curve + background whitening, luma/chroma preserved) | Not measured as a failure: the reference scan's flattening is already close to the competitor's output | Keep. Measure before touching |
| 8 | Binarisation | Sauvola (2000) or adaptive-mean with C, window tied to stroke width | `ImageOps.adaptiveInk(gray, window = 41, k = 0.50)` — a Sauvola-style rule, already used by the grid detector, orientation rules and OCR prep | Not a failure; window 41 is fixed and not tied to stroke width, which matters for small cells | Keep the algorithm; expose the window as a function of the measured stroke width |
| 9 | Thin-line preservation | Morphological line extraction **per orientation** (erode with a 1×k element for horizontal rules, k×1 for vertical), separately, then re-union | `FormGridDetector` uses projection profiles over `adaptiveInk`; no orientation-specific extraction | Projection profiles work on a rectified page but cannot find a lattice in a scene (walls, rugs and furniture produce their own peaks) | Orientation-specific line masks (thin, gap-tolerant) for the lattice-anchor path of item 4 |
| 10 | Table structure / cell boundaries | Binarise → separate H and V rules → recover broken rules → intersections → cells; merged cells detected as missing internal rules | `FormGridDetector` + `TableGeometry` (single shared geometry) + merged-cell handling, header-band convention | Verified fixed in 1.12.0 for row numbering (`CellExtractor` header rows) and covered by `ReferenceFormTest` / `MergedCellExtractionTest` | Keep. Any change here must keep both test classes green |
| 11 | Cell-level OCR | Crop each cell, upscale to a fixed stroke height, run recognition per field type, validate with field rules | `CellPreparer` + `CellReaders` + `DateConsensus`/`DateSkeleton` + `OcrPrep` candidate selection | Out of scope for this document; the mission's priority is geometry | Keep engines; evaluate per field only after geometry is stable |
| 12 | Quality assessment | Blur (Laplacian variance), glare, shadow, coverage checks before capture | `Enhancer.detectBlur`, `ScanQuality`, `LiveDocumentGuard`, `CaptureBudget` | Not measured as failing | Keep |

## The three failure modes, traced to code

### A. `برگه پیدا نشد` on a white sheet on a light background

`ScanPipeline` line ~218 adds the note when `PageLocator.locate` returns
`Source.NONE`. The measurements say *why* none of the three paths in
`PageLocator` can succeed on that frame:

| path | code | measured on the sofa frame |
|---|---|---|
| hint | `isPlausible` needs `step ≥ 0.06` | no hint: the live analyser had already reported “no valid quad” for 8 consecutive frames |
| outline | `DocumentDetector` stages 1/2 | bright class = **81.7 %** of the frame in one region 98 % of the frame wide → stage 1 empty; gradient mask 21.8 % → `close(9)` welds sheet to sofa → no 4-corner contour |
| extent | `extentQuad` takes the **largest** bright component | the largest component *is* the background; the page is not a separate component (they are all > Otsu 191) |

The brightness step across the sheet's true outline is **+0.027** against the
required **+0.22** — so even a perfect quad from another path would have been
vetoed.

### B. The printed frame wins over the paper edge

On the 2992² photograph the strongest closed rectangle — the one every
area-ranked candidate finds first — is the form's own printed border (35.9 % of
the frame), not the paper edge surrounding it. Its brightness step is
**−0.100**, which the code correctly rejects — but then nothing else is tried
that could find the *paper*. Two consequences worth stating plainly:

* the stage that is supposed to find the paper (`paperExtent`) picks the largest
  bright blob, and here the blob is the whole frame;
* `lineQuad` fits the four **outermost** gradient pixels per scanline, so on any
  scene with furniture (the picture frame behind the sheet, the table edge) the
  four lines belong to the furniture.

### C. An edge map that is one component

`Components.labelled` gives *connected components*, not contours. In a
photograph of a **table**, every printed rule touches the border, so the entire
grid is a single component and its outline is the outer border of the table —
with any stray edge (shadow, crease) included in the hull. Measured: 2 596 px
component, 10-point hull, DP landing on 5 points. A Suzuki–Abe contour pass
would instead yield the table's border loop *and* the paper's edge loop as
separate contours.

### D. Measured: what actually finds a sheet on a sofa or a floor

Stage 1 was implemented and measured before anything else (this section), and
two of the candidate signals were **rejected on the evidence** rather than
shipped:

* **Hough lines.** Prototyped on the raw photo, the sofa frame and a reference
  scan: the accumulator's top peaks are the picture frame behind the sheet (a
  302-vote vertical line spanning the frame) and the rug. Because the rho
  profile is dense, autocorrelation reports the *minimum* lag (6 px, score
  0.99–1.00) on every image and every orientation, and the quads recovered from
  the peak chains cover 1.7–6.4 % of the frame — a fragment of the table, never
  the sheet.
* **Connected components / contours.** Every printed rule touches the table's
  border, so the whole grid is one component of 2 596 px whose hull needs ten
  points; on the 2 992² photo the edge map's Otsu cut leaves 11 209 px in 963
  components, the largest 2 596 px, and no enclosed hole at all (0 holes ≥ 5 %
  of the frame).
* **Rule-mask row/column profiles.** Autocorrelation over a row profile gives 4,
  5, 20 and 26 px periods depending on the image — the profile is dominated by
  the picture frame, not the form.

What survives is **density of rule-shaped ink in 16 px blocks**: ink that is
darker than its own wide neighbourhood, closed 9 px, opened along each axis at
5 % of the frame, then counted per 16 px block and thresholded at 18 % of the
busiest block. The largest connected block region is the table in every case:

All figures at a 700 px working width, block cut 18 % (the vetoes were re-measured
unchanged at the 1 400 px width this stage now runs at — see §D2), on the files CI
prepares with `tools/bench/prepare_images.py`:

| image | dense bbox | area | clear of the frame | border median / share ≥ 210 | rejected by | verdict |
|---|---|---|---|---|---|---|
| 2 992² photo, form on a wooden floor | (96,144)–(640,592) | 49.7 % | 8.6 % | 150.6 / 0.006 | — | **crop** |
| 825×1030 capture, form on a white sofa | (192,192)–(528,624) | 23.7 % | 24.6 % | 236.4 / 0.779 | — | **crop** |
| scan 1 — CamScanner, the reference scan | (16,32)–(672,912) | 83.0 % | 2.3 % | 254.8 / 0.878 | area cap | no crop |
| the reference form fixture | (16,16)–(672,912) | 85.3 % | 2.3 % | 254.8 / 0.878 | area cap | no crop |
| scan 3 — SnapScanner, 1 700 px | (16,16)–(672,880) | 83.0 % | 2.3 % | 255.0 / 0.886 | area + border | no crop |
| scan 2 — CamScanner ۲۳.۳۰ | (16,16)–(672,848) | 79.9 % | 2.3 % | 239.0 / 0.637 | margin | no crop |
| scan 4 — SnapScanner, 1 104 px | (0,0)–(688,1296) | 97.0 % | 0 % | 254.3 / 0.803 | area + margin | no crop |
| the app's own processing screenshot (form cut off) | (0,288)–(688,1456) | 75.8 % | **0 %** | 193.8 / 0.385 | margin | no crop |

The last four rows are why this stage must be paired with vetoes rather than
used alone. **A scan is itself a lattice inside a paper frame**, and cropping it
to its table would be the «same image, different table structure» bug in a new
disguise. Three vetoes, all measured here:

* **the frame's own border band is paper** — outer 6 % of the short side,
  median ≥ 240 *and* ≥ 88 % of it above 210. The populations are wide apart
  (0.006 and 0.78 against 0.88, 0.89) and the sofa, white paper on white
  upholstery, lands on the correct side;
* **the lattice keeps a margin from the frame** — at least 5 % of the short
  side, because a sheet with scene around it always leaves some, and a lattice
  that reaches the edge means the surroundings were never photographed. Both
  real captures clear it by 8.6 % and 24.6 %; scans 2 and 4 and the screenshot
  clear it by 2.3 %, 0 % and 0 %;
* **the lattice is not almost the whole frame** — a 80 % cap, which on its own
  catches the three full-page scans (83–97 %).

No single veto covers every row — scan 2 is at 0.637 and scan 4 at 0.803 on the
border test, and the reference scan sits on 0.878 against a 0.88 bar —
which is exactly why there are three of them and why the numbers are published
here rather than a claim that one threshold works.

Re-measured at the 1 400 px width the stage now runs at, the border column is
150.7 / 0.007 (photograph), 237.6 / 0.780 (sofa), 255 / 0.90 (scan 0),
239.9 / 0.654 (scan 1), 255 / 0.90 (scan 2), 254.6 / 0.82 (scan 3) and
253.4 / 0.92 (the reference form). Scan 1 is the one whose verdict depends on
the width: at 700 it cleared the page bar at 0.878, and at 1 400 it does not —
but it was never the page test that refused it, the margin test was (2.3 %),
and that is unchanged. The crop/keep ordering of all eight fixtures is
identical at both widths.

The margin veto is not cosmetic: without it the app's own processing screenshot
was cropped to the visible part of its table and its grid fell from 34 rows to
17 (`RealCaptureBenchmarkTest`).

This is stage 2b of the ladder (`PageLocator` → `LatticeLocator`), and it runs
only where the earlier stages returned nothing.

### D2. The crop was cutting the form's own columns

The table above was measured at a 700 px working width, which is also what the
first two rounds of this stage shipped. Looking at what that crop actually
contained — the annotated frame, not the numbers — showed the defect the numbers
could not: on the 2 992² photograph the density box stopped **37-40 px short of
the table's printed frame on the left**, i.e. it cut ~7 % of the table's width,
and with it the form's leftmost header columns. The grid detector then had to fit
eleven columns into nine or ten, which is exactly the «ستون‌ها جابه‌جا شده‌اند»
report.

Two causes, both measured:

* at 700 px a rule that is one pixel wide in the 2 992 px original is a fifth of
  a working pixel; the form's *outer* border and its narrow header columns never
  enter the rule mask, so the density box cannot include them. At 1 400 px the
  same code with the same thresholds puts the box within **14 px** of the printed
  frame (`WORK_WIDTH` is now 1 400);
* intersecting four fitted lines shrank the crop to **70-74 %** of the box on
  both real captures, because a least-squares line through a band of two or three
  printed rules is a line through their average. The corner geometry is now the
  **box's extent with the rules' tilt**: the extent comes from the block map, the
  rotation from a per-scanline fit of the outermost rule on each side (measured
  tilts: −0.58° on the photograph, +0.40° on the sofa capture).

Measured against the table's printed frame, `(75,155)-(630,575)` in the
700 px space the crops used to be measured in — *inside* means the crop cuts the
form, *outside* means it keeps paper around it:

| edges of the crop | left | top | right | bottom |
|---|---|---|---|---|
| shipped in rounds 1-2 (700 px, four lines intersected, `(136,560)-(597,177)`) | 61 px **inside** | 22 px inside | 33 px inside | 15 px inside |
| now (1 400 px, box + tilt) | 3 px outside | 11 px outside | 10 px outside | 1 px outside |

The left 61 px are the ستون column and half of نام و نام خانوادگی, and the top
22 px are the two header rows — see `docs/img/lattice-crop-2992.png`, where the
red outline is what rounds 1-2 shipped and the green one is what ships now.

The vetoes were re-measured at 1 400 px and are unchanged in effect: all four
scans, the reference form, and the app's processing screenshot are still refused
(area 81-100 %, margin 0-2.3 %, border 0.65-0.92), while both real captures are
still cropped (50 % and 23 % of the frame).

Evidence, runs
[48762705441](https://github.com/hasanrezaie44-cloud/Ocr/actions/runs/48762705441)
on `29df350` and
[48763753305](https://github.com/hasanrezaie44-cloud/Ocr/actions/runs/48763753305)
on `8b9a735`: 546 tests, 0 failures, APK 38 402 212 B both times. **No row of
`eval/SCANNER-BENCHMARK.md` moved in either** — اسکن ۱ is still `1576x2157`,
38 rows, 11 columns, 38 date cells, 38 skeletons, 100 %; the 1 480 px and
1 280 px variants still 36/38 and 30/38; the processing screenshot still 34 rows
and 0 date cells. The only differences in that file are timings, and they differ
by up to 160 ms *between the two runs of the same code* (اسکن ۳: 742, 809 and
967 ms), so the timing column is noise and nothing else in it is. The fixtures in
it are cropped by `DocumentDetector` before this stage is reached, which is why a
change to this stage cannot move them, and why the green runs are evidence
rather than luck.
`LatticeBenchTest` now *fails* on CI when `tools/bench/prepare_images.py` did
not produce its fixtures, so these tests can no longer pass by being skipped.

### F. Where the page locator lands: a corner metric, finally

Everything above measures *what happens after* the crop: the grid fits, the
dates segment, the digits read. None of it says whether the quad is on the
**sheet** or on the **printed table inside it** — and for a form that fills its
paper, both answers pass every one of those tests. That is the gap the
«ستون‌ها جابه‌جا شده‌اند» report fell into.

`CornerBenchTest` closes it. Its reference polygons come from
`tools/bench/prepare_images.py` (`bench/corners.json`) and are **hand labels**:
the paper's own corners on the two real captures, read off a 2× zoom grid and
confirmed by drawing the quad back onto the photograph
(`docs/img/paper-corners-table.jpg`, `docs/img/paper-corners-sofa.jpg`); for the
four scans and the processing screenshot the polygon is the frame itself and the
correct answer is *no crop*. The labels are committed as numbers, so the test
cannot agree with the code by construction.

Three numbers per fixture, written to `eval/corners.json` (CI commits it):

* **cornerErrorPct** — mean corner distance / frame diagonal, so it is
  resolution-independent;
* **iou** — labelled paper vs returned quad;
* **paperCoverage** — share of the *labelled paper* the quad covers. This is the
  one that separates the two failure modes: a quad on the printed table covers
  roughly 0.5–0.7 of the sheet, a quad on the sheet covers ≈ 0.95.

The labelling is hand work and not exact; its own precision is about ±10 px on
the 2 992² photograph, i.e. 0.24 % of that frame's diagonal, which is well below
the gap between "the table" and "the sheet" (150–200 px on the sides). It is a
reference, not a ground truth to four digits, and the report says so.

**What it measured first (run 48771604967), and why it changed the plan.** The
baseline said my own premise was wrong:

| fixture | source | corner error | IoU vs paper | paper coverage |
|---|---|---:|---:|---:|
| `real_table.pgm` | LATTICE | 4.5 % | 0.808 | **0.808** |
| `real_sofa.pgm` | LATTICE | 3.0 % | 0.801 | **0.801** |
| `scan0.pgm` | OUTLINE | 5.8 % | 0.792 | 0.792 |
| `scan1.pgm`, `scan2.pgm`, `scan3.pgm`, `photo_capture.pgm` | NONE | — | — | — |

The plan had been "the crop must reach the sheet's edge, coverage ≥ 0.90". The
numbers say that is the wrong target: on both captures the crop **is the form's
printed table plus its margin**, which is exactly what a form scanner should
return — the sheet's white margin carries nothing the grid reads, and expanding
to it would only add upholstery and floor. The "missing" 20 % is that margin.

What the same numbers did show is a real defect, one quantisation step wide: the
density box is built from 16 px blocks, so its boundary lies *on* the printed
border. On the sofa capture the crop at 700 px sat **2 px inside** the printed
frame on the left and top and 1 px inside at the bottom (quad
`(192,192)-(528,624)` against a printed frame at `(190,190)-(516,625)`), i.e. two
to three of the four sides cut the form's outer rule; rectified to a 2 400 px
page that is 3–7 px of that rule gone, which is what the grid then has to
invent a column boundary without.

The fix is one constant and one function: `LatticeLocator` now grows its quad
by **1.5 % of the frame's short side** (`CROP_PAD_FRACTION`) — 10 px at 700,
21 px at 1 400, more than one block and less than the 23–87 px of paper margin
the captures have — moving each corner along the outward normals of its two
edges and clamping to the frame. `CornerBenchTest` now fails if a capture's
coverage drops below 0.85, a bar the baseline (0.808 / 0.801) would have failed.

**A scene where the sheet's edge is useless, measured (run 48813913690).** The
report that prompted this was a capture of the form on a patterned carpet with a
white cloth behind it: white paper on bright cloth and dark carpet, so the
outline and extent stages have nothing to stand on and only the lattice can
answer. That frame is now a fixture — the page the app itself stored for the
record, recovered byte-identical from the `/DCTDecode` stream of the searchable
PDF it exported — and its expectation is a new kind, `table`, because the paper
polygon is not the right reference when the paper's edge is invisible. What the
row demands: the crop must contain the printed table (coverage ≥ 0.90) **and**
must be a crop (area between 0.90 and 1.45× the table's; the whole frame is 4.2×
it and would pass a coverage test while having found nothing).

| fixture | source | corner error | IoU vs sheet | sheet coverage | table coverage | crop / table |
|---|---|---:|---:|---:|---:|---:|
| `capture-cloth-2400x1800.pgm` | LATTICE | 3.1 % | 0.818 | 0.908 | **0.999** | 1.22× |

The label is hand work like the others and its own precision is ±10 px on the
table's frame (`docs/img/table-cloth-quads.jpg`: blue is the sheet, red the
table). The measurement says the ladder handles this scene *at this resolution*
— which is why the device report is still open: the chip on the phone prints the
**rectified** size (2400×1800), and `ScanPipeline` downscales the source to a
2400 long edge, so the frame the locator saw was that or larger, and the stored
page is one downscale downstream of it. That is a hypothesis with a test, not a
conclusion: the diagnostics report's own line («اسکن: … از {source}×{source}»)
settles it.

### E. The page's aspect ratio: Zhang–He, and A4 only when it is A4

`Perspective.rectify` sized its output from the quad's own sides. A photographed
page is a **trapezium**: the near edge projects longer than the far one, so the
mean of the two short sides over the mean of the two long ones overstates the
width, and the error goes straight into every cell's height-to-width ratio after
rectification — i.e. into row segmentation.

Measured, by projecting an A4 rectangle through a pinhole camera and comparing
the two estimators:

| tilt | mean-side ratio | error | Zhang–He ratio | error |
|---|---|---|---|---|
| 12° | 0.7149 | +1.1 % | 0.7071 | +0.00 % |
| 20° | 0.7218 | +2.1 % | 0.7071 | +0.00 % |
| 30° | 0.7876 | +11.4 % | 0.7071 | +0.00 % |
| 35°, yaw 25° | 0.7458 | +5.5 % | 0.7071 | +0.00 % |

(truth 0.7071; the estimate reproduces it for f = 1000, 1500 and 2500 px alike,
i.e. it does not need the camera.) With the corners jittered by up to ±3 px over
1 080 trials the error stays at 0.03–0.25 % median and ≤ 3 % at the 95th
percentile.

The method is Zhang & He's: the quad's two vanishing points must be orthogonal
in the camera frame, which fixes the focal length; the ratio is then the value at
which `K⁻¹H` decomposes into two orthogonal axes of equal length, found by a
60-point log scan plus golden section — one 8×8 solve per evaluation, under a
millisecond per capture.

**The guards are the interesting part, and every one of them was needed by a real
file in this repository:**

| input | unguarded Zhang–He | guard that fires |
|---|---|---|
| axis-aligned crop | no vanishing point | parallel sides |
| the sofa capture's lattice quad | f² < 0 | negative focal |
| 2 992² photo's page quad | ratio **1.000** (a square), residual 0.11 | residual > 1e-3 (noise measures 1e-14) |
| the same quad | a square is 41 % off the sides | deviation > 25 % from the mean-side ratio |

With those four, the real photograph's page quad comes out at 0.730 short:long —
3.3 % wide, because its perspective is too weak for the vanishing points to be
believable.

**A4 normalisation, and how far it is allowed to reach.** When the ratio was
*measured with the perspective undone* and lands within 3.5 % of 210:297, it is
set to 210:297 exactly, so the rectified page is A4 to the pixel. A sheet with a
genuinely different ratio is untouched — US Letter is 0.773, 9 % away — and so
is every table crop (the photo's lattice is 0.824, the sofa's 0.751).

Widening the rule to the mean-side ratio was tried, shipped, and taken back out
on the numbers: on the reference scan the quad's sides give 0.7303, so snapping
it to A4 narrowed the rectified page from 1 576 to 1 537 px at the same long
edge — and the calibrated grid lost its column names and two of its 38 date
skeletons (38/38 → 36/38, and 30/38 → 26/38 at the 1 280 px width), because the
thresholds that read this form are in absolute pixels and were measured at the
old width. The geometry was arguably better and the reading was worse, so the
prior is applied only where the measurement can carry it. Re-basing those
thresholds on A4 geometry is the follow-up, and it needs its own measurements.

**Nothing else moves.** When the ratio is not corrected, `rectify` takes exactly
the branch it always took (output size from the sides), so every calibrated
input — the four scans, the reference form, the gallery/camera parity frames —
comes out at the size it always did.

### G. A generic lattice may not turn the page

The device report of 2026-12-10 (v1.12.0, SM-S711B) contains a page whose table
came out as `32 ردیف × 15 ستون`, `خطوط=0`, `اعتماد=۰٫۵۰`, **0 dates** — and whose
log says why:

| line | what it means |
|---|---|
| `جهت ۰°: امتیاز=۰٫۰۰` | the upright pass found no grid at all: five horizontal rules, no regular ladder |
| `تشخیص جدول: 32 ردیف، pitch=۲۱٫۷، 16 خط عمودی، scale=۰٫۳۵۵۸` | the 90° pass *did* build one |
| `قالب تطبیق نکرد؛ استفاده از 17 ستون ژنریک` | …but it matched no template column and no rule: a generic lattice |
| `جهت 90°: امتیاز=۱۰۵۰٫۰۰` | 30 rows is inside 22..46, so it collected the +1000 plausibility bonus: `1000 + 0.50×100 + 0` |
| `32 ردیف × 15 ستون، خطوط=0، اعتماد=۰٫۵۰` | the rotated page was then exported |

The defect is in the scoring, not in the grid detector.
[`OrientationRules.score`](../../app/src/main/kotlin/ir/atieh/formocr/pipeline/OrientationRules.kt)
gives **+1000** to any candidate whose row count falls in the form's plausible
band, and **0** to "no grid". A generic lattice has no model behind it: its
confidence is capped at 0.5 by construction (`FormGridDetector`, generic path)
and its column count is whatever strokes it found. So *a guess about some table*
outvoted *the absence of a table* by 1050 to 0, and the page was turned a
quarter turn on that evidence. On a photograph whose page was never located
(§A/§F of the same report), the "table" was the scene.

The fix makes orientation the one thing a generic lattice cannot decide:
`OrientationRules.mayRotate(grid)` requires `grid.templateMatched`. A generic
lattice may still be *used* at the orientation it was found in — the four
benchmark scans and the hand-ruled generic fixture are scored exactly as before,
because their upright pass already collects the bonus and the rotation search
never starts. What changes is only the case where the upright pass found
nothing: the page is no longer turned on a guess, the upright attempt stands,
and the guard that already existed (`جدول رد شد … خطوط افقی/عمودی کافی …`)
refuses the document instead of exporting 32 rows of carpet. Each refused
candidate is now a log line with its own numbers
(`چرخش 90° رد شد: امتیاز=… ولی قالب تطبیق نکرد (…)`), so the next report can
tell "never tried" from "tried and refused".

Evidence, run
[48825911247](https://github.com/hasanrezaie44-cloud/Ocr/actions/runs/48825911247)
on `5bb726d`: 5/5 jobs green, **572 tests, 0 failures**, APK 38 402 212 B (same
bytes as the run before it), and **no row of `eval/SCANNER-BENCHMARK.md` moved**
— اسکن ۱ 38/11/38/100 %, ۲ 19/11/19/100 %, ۳ 38/11/38/97 %, ۴ 32/5/32/100 %,
the width variants 36/38, 30/38, 11/38, and the processing screenshot 34 rows /
0 date cells. The only differences in `eval/corners.json` are `elapsedMs`, and
the only differences in the benchmark are timings. That is the claim the gate is
allowed to make: it changes which *orientation* a document may be read at, and
every fixture whose orientation was already right keeps its numbers.

Limits, stated: this is measured from one device log, not from an image of that
page — the report carries sizes and messages, not the frame. The push that
produced it also did not yet contain `شبکهٔ جدول: پیدا نشد`, so the absence of
that line in the log does **not** say the lattice stage was skipped. What the
log does support is the scoring arithmetic above, which the unit tests now pin:
`OrientationRulesTest` asserts that the generic candidate *does* outscore the
empty upright attempt and that `mayRotate` still refuses it.

### H. The same sheet, measured: the detector was never the problem

The 2026-12-10 report's own page arrived from the user on 2026-12-11
(`samples/form-page-2130x3007.jpg`, a CamScanner export of that sheet at
2130x3007). Hand-counted on projections: 41 horizontal rules at a 62 px pitch —
four of them the header band — and 12 vertical rules, so 38 rows × 11 columns.
Measured by `RealCaptureBenchmarkTest`, runs
[48829980087](https://github.com/hasanrezaie44-cloud/Ocr/actions/runs/48829980087)
and [48831980928](https://github.com/hasanrezaie44-cloud/Ocr/actions/runs/48831980928)
(the last row):

| orientation | page | rows | columns | date cells | skeletons | pitch | scale | conf | rules |
|---|---|---|---|---|---|---|---|---|---|
| 0° | 2130x3007 | 38 | **11** (full template) | 38 | 37 (97 %) | 61.5 | 1.008 | 1.00 | 12 |
| 0° at 1700 px | 1700x2400 | 38 | **11** (full template) | 38 | 38 (100 %) | 49.1 | 0.804 | 1.00 | 12 |
| 90° | 3007x2130 | 0 | — | 0 | 0 | — | — | 0.00 | 0 |
| 180° | 2130x3007 | 38 | 8 (partial) | 0 | 0 | 61.5 | 1.007 | 0.65 | 6 |
| 270° | 3007x2130 | 0 | — | 0 | 0 | — | — | 0.00 | 0 |
| **shipped path** (`ScanPipeline.run`) | 1790x2448 | 38 | **11** (full template) | 38 | 37 (97 %) | **55.3** | **0.907** | 1.00 | 12 |

Four things follow, and the first one identifies the page:

1. **The shipped path reproduces the device log's good run to the digit.**
   `ScanPipeline.run` on this page — locator crop, perspective, downscale,
   grid — gives `pitch=۵۵٫۳` and `scale=۰٫۹۰۷` where the report's good run says
   `pitch=۵۵٫۳، scale=۰٫۹۰۶`. That is how this page is known to be the same
   sheet, and it is asserted now: 38 rows, 11 columns, 38 date cells, ≥90 %
   skeletons, through the product path and not only through the detector.
2. **`FormGridDetector` reads this paper.** 38 rows, all eleven template
   columns, and 37 of 38 dates segmenting at native size; 38 of 38 at the
   1700 px working width. The broken run's `32 ردیف x 15 ستون، خطوط=۰،
   scale=۰٫۳۵۶` is therefore not a property of this sheet. It is a property of
   the image the capture path handed the detector — a frame whose page was never
   located, so the fit landed on something else at 0.36 of the right scale. The
   grid defect and the «برگه پیدا نشد» defect are the same defect, seen twice.
3. **The upside-down pass scores exactly what the device log says.** With the
   measured values, `OrientationRules.score` gives 180° `1000 + 0.65×100 + 6 =
   1071`, which is the report's `جهت 180°: امتیاز=۱۰۷۱` to the point. That is how
   this page was identified as the sheet in that report. Upright scores
   `1000 + 100 + 12 = 1112`, so on a clean page the right answer wins — by 41
   points, because the partial eight-column match is less confident, not by any
   construction. When the upright pass is *rejected* it scores 0 and loses to
   1071, which is the report's good run before the text verdict saved it.
4. **A quarter turn away there is no lattice at all** (0 rows at 90° and 270°).
   So the gate added in §G is consistent with this page: a sideways *generic*
   guess can never be a better answer than the upright pass, whatever its row
   count says.

Both 0° numbers and the two empty quarter-turns are asserted now, so either
regression — a template that stops matching this sheet, or a detector that
invents a sideways lattice on it — is a red build. The 1112 vs 1071 margin is
asserted too, from the fixture's own measured confidence and rule hits rather
than from constants.

Nothing here claims the bad run is fixed: the capture that produced it is still
the defect, and it needs the frame, not the page.

### I. The ladder was orientation-blind — and that was «برگه پیدا نشد»

§H proved the grid reads the report's sheet completely, so the failure had to be
upstream: the frame the locator is handed.  Two differences between the app's
still and the page it stores were *measured by the app itself*, so each became a
derived fixture of the one capture the ladder does locate, changing exactly one
thing:

| fixture | what changed | measured result |
|---|---|---|
| `capture-cloth-2400x1800` | nothing (baseline) | **LATTICE**, table coverage 0.999, border brightness 109 |
| `cloth-dark` | −38 levels: mean 102.1, sd 51.6, 46.5 % of pixels < 100 — the failing capture measured 102 / 50 / 47.3 % | **LATTICE**, the *identical* quad, coverage 0.999, border brightness 71 |
| `cloth-rot90` | the same pixels a quarter turn clockwise | **NONE**, reason `برگه: لبه پیدا شد ولی نه چهارگوشهٔ معتبر بود نه چهار خط لبه` |

The dark row is the useful negative result: **darkness is not the cause.** At
the brightness the phone actually recorded, the ladder returns the same quad to
the third decimal. The rotated row reproduces the device's failure *character for
character* — the message in the report is the message in `eval/corners.json` —
with nothing changed but the orientation. Every rung looks for horizontal rules
(`DocumentDetector`'s four edge lines, the extent blob's proportions, and
`LatticeLocator`'s horizontal density map), and a page lying sideways has none.

Evidence, run
[48841275034](https://github.com/hasanrezaie44-cloud/Ocr/actions/runs/48841275034):
5/5 green, the two rows above in `eval/corners.json`.

The fix is a retry, not a redesign: `PageLocator.locate` runs the ladder on the
frame as given, and only if that returns nothing, on the same frame turned 90°
and 270°. The quad is mapped back into the caller's coordinates
(`unRotateQuad`, the exact inverse of `ImageOps.rotateRightAngle`'s transposes)
and `Page.turn` records which rotation made the page findable. The cost is two
extra ladder runs, paid only by a frame that already failed, and zero on every
capture that works today.

The rotation that *made the page findable* is not the rotation that leaves the
crop upright — the first attempt that succeeds wins, and 90° often succeeds
because the finders are 180-invariant. Measured: turning the rectified page by
`page.turn` gave a 1924x1397 page, the form on its side (run 48842636341). So
the pipeline applies no rotation at all; which right angle is upright is a
question about the page's content, and `OcrEngine` already answers it for every
scan by scoring all four with the template (§H: 38x11 at 0°, 8 columns and 0
dates at 180°). The page it stores is its chosen one, so the reviewer and the
PDF see the form upright either way — and the locator's own result is asserted
where it belongs, in the corner bench: `cloth-rot90` is now a `table` row,
**LATTICE, `turn=90`, table coverage 0.949**.

**What this does not fix, measured.** With the page located, the crop of *this
scene* still does not read. Run
[48845003097](https://github.com/hasanrezaie44-cloud/Ocr/actions/runs/48845003097)
measures both captures through `ScanPipeline`:

| fixture | page the grid sees | rows | columns | dates | pitch |
|---|---|---|---|---|---|
| `capture-cloth-2400x1800` (upright) | 1705x1968 | 0 | — | 0 | — |
| `cloth-rot90` | 1397x1924 | 0 | — | 0 | — |
| `cloth-rot90`, crop turned 90° / 270° | 1924x1397 | 14 | 12 generic | 0 | 33.8 |
| `form-page-2130x3007` (the same sheet, scanned flat) | 1790x2448 | **38** | **11** | **38** | **55.3** |

The upright and the turned capture fail identically, so the rotation was never
the reading problem. The difference is how many pixels a printed row gets: the
table is 1397–1705 px tall in these crops, i.e. 37–45 px per row, against 55 px
in the scan of the same sheet that reads 38 rows and 38 dates. This is the
sheet being a third of the frame, not a threshold: the raw still is 4080x3060
and the table covers about 1070 px of it, so no setting recovers rows that were
never sampled. What the app can do is say so — the refusal already tells the
user to frame the sheet more tightly; it does not yet say *how much*.

Limits, stated: this makes the *capture* work when the form is lying sideways.
It does not teach the live preview (`SEARCHING_DOCUMENT`, `DocumentAnalyzer`) to
lock on such a scene — the preview will still say «همهٔ لبه‌های برگه را داخل کادر
دوربین قرار دهید» while the shutter is pressed, and the frame is located after
the fact instead. Teaching the preview the same trick is a separate change with
its own per-frame budget.

### J. From "the capture reads nothing" to a page the grid can read

§I ended with the capture located but unread: 0 rows on the crop, and 37-45 px
per printed row against 55 in the scan of the same sheet.  Four changes, each
measured before and after (runs 48854143730, 48856563158, 48857253432,
48860868309):

| change | why | measured |
|---|---|---|
| `PageLocator` retries the ladder at 90°/270° | every rung hunts horizontal rules; a sideways form has none | `cloth-rot90`: NONE → LATTICE, table coverage 0.949 |
| the page is straightened in the pipeline (`Deskew`), not only inside `OcrEngine` | on this project's own reference page 1.0° of tilt takes 43 rules to 0 | carpet capture: **0 rows → 38 rows** at 31.8 px pitch |
| the warp's orientation is decided by the grid, not by the shape of the page box | a foreshortened upright page has a landscape box: the old rule turned it on its side (14 "rows" = the 12 column boundaries) | the page stored is upright; `Perspective.rectify` takes the angle |
| the form's known shape replaces the measured one *only where the box contradicts it* | the corners cannot determine a page's aspect; this capture is squashed 1.45x | turned variant of the same capture: **39 rows, 11 template columns, 38 date cells** |

The shape prior is deliberately narrow.  Applying A4 to every page cost scan 1
twelve template hits (12 → 4) and dropped its confidence from 1.00 to 0.50 for a
2.5 % change in width, because a real scan is cropped by its own edges and is not
exactly A4.  It is therefore used only when the page box is *wider than tall* for
printed matter that is taller than wide -- the one case the corners cannot
resolve, where the sheet is either lying sideways or was seen at an angle steep
enough to squash it -- and the grid's four-angle search decides which.

What is still open, stated plainly: the same capture, upright in the frame,
gives 38 rows at a 36.9 px pitch and a sixteen-column generic lattice with no
dates, while the same pixels rotated give 39 rows at 44.4 px, eleven template
columns and 38 dates.  Both crops are the table; the difference is the
resampling, and at 27 px per printed row in the source the row pitch the ladder
finds is not stable.  That instability -- not the locator, not the orientation,
not the shape -- is what remains between this capture and a full read.

## Implementation order (evidence first, smallest change that moves a number)## Implementation order (evidence first, smallest change that moves a number)## Implementation order (evidence first, smallest change that moves a number)## Implementation order (evidence first, smallest change that moves a number)

1. ~~Contours + quad fit + ranking~~ — **rejected by measurement** (§D): the
   edge map has no region of 12 % of the frame on either photograph, and the
   grid is a single component whose hull is not a quad.  The lattice route below
   does the same job without a contour at all.
2. **Polarity-agnostic acceptance** (items 3 + 4): paper-border veto **done**,
   lattice anchor **done** (§D, `LatticeLocator`); seam test for the sofa's
   *page* edge (the lattice there sits inside the sheet) is still open.
3. ~~Aspect from the homography~~ — **done** (§E): measured 0.03–0.25 % error on
   noisy synthetic projections against 1.1–11.4 % for the mean-side estimate,
   with four guards that all fire on real files, plus A4 normalisation at a 3.5 %
   tolerance.
4. Only then: threshold window vs. stroke width, and any OCR work.

Each step ships as its own commit with its own test, and the release APK is
built from a green run of the existing workflow. No cloud, no new dependency,
no engine replacement, and no forced A4.
