# The five stages, and where each one actually lives

This app is a document scanner, and it has been one for a while — it is not a
greenfield project.  So the answer to "build the CamScanner pipeline" is a map,
not a second codebase: for each stage, what exists, where it is, what was missing,
and what was added today.  A parallel OpenCV/Python stack next to a working
on-device Kotlin pipeline would give two scanners to keep correct, and only one of
them can be shipped.

Everything below runs **on the device**; there is no server, no upload, and no
network call in the pipeline.  The only network the app has is the user's own
GitHub repository, for downloading a model and uploading a dataset they exported
by hand (pinned hosts, cleartext refused — `app/src/main/res/xml/network_security_config.xml`).

## Stage 1 — edges and the four corners

| what the spec asks for | where it is here |
| --- | --- |
| ONNX heatmap corner model, confidence thresholded | **added:** `pipeline/HeatmapCorners.kt` — the decoding half: four-channel and single-channel layouts, 3×3 NMS, peak ≥ 0.30, separation radius, convexity, border-hugging rejection, scaling back to image pixels |
| fallback when AI confidence is low | `ui/DocumentAnalyzer.kt` — the grey cascade, then the colour mask, then the table-anchored estimate; each stage is an *extra* attempt whose result still has to pass the same accept rules |
| blur → edges → close → contours → `approxPolyDP` | `pipeline/DocumentDetector.kt` + `pipeline/ImageOps.kt` (`boxBlur`, `dilateSquare`/`erodeSquare`/`close`, `unsharp`, `isConvexQuad`, `quadArea`, `orderQuad`) — the same algorithms, implemented for `Gray` with no native dependency |
| Hough lines + aspect prior when there is no contour | `DocumentDetector` (four-line path) and `pipeline/TableAnchoredPage.kt` (inference from the printed table when the sheet's own edge is absent) |
| handle cluttered backgrounds | `pipeline/PageColorMask.kt` (saturation mask, measured insufficient on white-on-white — see `docs/LIVE-DETECTION-1.16.4.md`) |
| handle what no edge can fix | **added 1.16.7:** `pipeline/ManualCorners.kt` + `QuadAffine.kt` — four draggable corners, with the geometric rules as pure functions |

**Why no OpenCV:** the app ships `arm64-v8a` only and minified (38 MB). OpenCV
Android adds ~20 MB of native libraries for morphology, contours and homography
that `ImageOps` already implements in Kotlin, in a form the JVM tests can check
off-device.  Adding it would trade 50 % APK size for functions we have.

**What the AI stage still needs:** the model file itself.  The interface is now
pinned by tests — input `256×256` grayscale normalised to 0..1, NCHW; output a
`w×h` heatmap with either 4 channels (one per corner, `docaligner_heatmap`
layout) or 1 channel.  Drop the file at
`app/src/main/assets/models/docaligner_heatmap.onnx` and the remaining wiring is
one call site in `DocumentAnalyzer` (it needs a `Context` to open the asset,
which is why it is not wired in the same commit as the decoder).

## Stage 2 — perspective correction

| spec | here |
| --- | --- |
| `getPerspectiveTransform` | `ImageOps.solveHomography` (`pipeline/ImageOps.kt`) |
| `warpPerspective` | `ImageOps.warpQuad` — bilinear, any quad → any rectangle, no native code |
| correct aspect ratio, not just a stretch | `pipeline/Perspective.kt` (`measureAspect`, A4/paper priors) |
| partial / cut-off documents | `PageLocator` (clipped flag), `CaptureGeometry` (frame → still mapping), four-line extension in `DocumentDetector` |

## Stage 3 — enhancement

| spec | here |
| --- | --- |
| shadow removal / background flattening | `ImageOps.flattenBackground` and `Enhancer.present` (SMART / B&W / GRAY modes) |
| adaptive threshold | `ImageOps.adaptiveInk` (window + k), used by the grid detector and the B&W mode |
| automatic choice by page brightness | `Enhancer.autoMode` |
| denoise / sharpen | `ImageOps.median3`, `boxBlur`, `unsharp` |
| blur warning for the user | `Enhancer.detectBlur` (`laplacianVariance`) |

**Gap worth closing next:** CLAHE is not implemented; `flattenBackground` removes
the illumination gradient, which is the part CLAHE is usually reached for, but a
local-contrast boost is still missing for faded print.

## Stage 4 — OCR

| spec | here |
| --- | --- |
| Tesseract 5 offline | `pipeline/OcrEngine.kt` via Tesseract4Android, `fas.traineddata` bundled |
| ONNX recognisers | `pipeline/DigitRecognizer.kt` + `paddle_arabic_ppocrv5.onnx` (arm64, ONNX Runtime) |
| plain text | the review screen and the CSV/XLSX export |
| searchable PDF | `export/SearchablePdf.kt` — the page image plus an invisible text layer (PDF render mode 3), written byte by byte |
| **hOCR** | **added:** `export/Hocr.kt` — `ocr_page`/`ocr_carea`/`ocr_line`/`ocrx_word` with per-word `bbox` and `x_wconf`; `Hocr.fromCells` maps the stored cells (one line per table row, right to left) and the review screen has «خروجی hOCR (متن + مختصات)» |

## Stage 5 — export

| spec | here |
| --- | --- |
| PDF per document | `export/Exporter.kt` (table PDF) and `export/SearchablePdf.kt` (page + text layer) |
| XLSX | `export/XlsxWriter.kt` (a real zip with `[Content_Types].xml`, shared strings, etc.) |
| images | `Export` in `ui/` (JPEG/PNG per page) |
| hOCR file | `export/Hocr.build(pages)` behind `ExportActions.hocr`, reachable from the review screen menu; 14 tests, six of them on the cell mapping |

## The tests that make the claims checkable

`app/src/test/kotlin/…/pipeline` and `…/export` hold the JVM tests; the
scanner-specific ones are `CornerBenchTest` (11 labelled fixtures, IoU and
corner error), `HeatmapCornersTest` (8), `ManualCornersTest` (7),
`QuadAffineTest` (5), `HocrTest` (8), `LiveSceneTest`, `LiveCaptureTest`,
`TableAnchoredPageTest`.  `eval/*.md` is written by the tests and committed by
CI, so every number in the docs is reproducible from a checkout.
