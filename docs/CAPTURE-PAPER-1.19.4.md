# 1.19.4 / 65 — capture colour corners and ISO A-series warp

Only the Bitmap still-capture entry changes. Before losing RGB, it samples a
<=720px thumbnail and applies existing PageColorMask (chroma maxRGB-minRGB <=45,
local brightness/texture guards), closes print-sized holes, and uses the largest
valid convex four-corner approxPolyDP contour. Frame-sized and border-merged
regions are refused. All native buffers and temporary thumbnails are released.

If that fails, the existing grayscale DocumentDetector tries outlines and then
bright extent. Logs distinguish saturation_mask, edge, bright_fallback and
none (full_frame). No lattice/work-form dependence is required to find the A5
agency request. Live SDK preview itself is not changed; its current native
implementation uses edges, not PageColorMask. Reusing the existing mask means
reusing its definition, not assuming a live-preview success guarantees capture.

The selected capture quad is passed into ScanPipeline without grayscale
redetection. Capture-only warp uses detected mean short-axis pixels and sqrt(2)
for the long dimension, preserving portrait/landscape ordering, with the existing
3200px long-edge memory cap. No 2400/2600 minimum and no fixed A4 canvas is used.
Exact capture dimensions avoid the legacy fixed border changing the aspect.
Generic/gallery/manual Perspective callers retain their original margin/aspect
behavior. Existing residual deskew may add a white canvas, and orientation may
rotate the result; the logged ISO ratio describes the perspective warp itself.

Forcing ISO shape stretches a perspective projection to a chosen prior; it does
not recover lost detail. Output scale depends on detected pixel size, not a
claimed metric paper size. Without measured distance/reference/calibration,
A4/A5/A6 are indistinguishable from corners and ordinary camera metadata alone.
The log explicitly reports physical size unknown. A smaller/farther sheet can
produce fewer pixels; A5 photographed closer can produce MORE pixels than A4.
Saturation also cannot separate two equally white, low-texture surfaces. These
are limitations, not proof of successful A5 detection.

Unchanged: camera cleanup/executor/stabilization, quality preferences, grid
thresholds, CRNN fallback and date policy.

JVM tests: ISO ratio, smaller/larger pixel footprints, landscape, square projected
quad, resolution cap/no fixed upscale floor, exact Perspective dimensions.
Device test: native color contours on synthetic bright colored backgrounds at
two footprints and rejection of a full white frame. JVM CI does not run that
instrumentation test. Actual car-seat A5 and A4 photographs were not supplied;
validate their corner-source logs and all four corners on the device.
