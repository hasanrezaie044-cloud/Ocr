# Scanner audit — 1.20.0 / 66

## Pre-implementation audit (2026-12-13)

This section was written before implementation. Scope: capture detection/rectification and diagnostic guidance only. No changes to camera lifecycle, stabilization, OCR/date correction, raw values or grid thresholds.

Important corrections to the proposed baseline: capture already tries saturation≤45 before grayscale DocumentDetector (1.19.4). Preview SDK OpenCvNativeBridge uses Canny, not this capture saturation mask; preview behavior must remain unchanged. ONNX Runtime **1.19.2 already exists**, used by OCR; do not downgrade that shared runtime to 1.17.0. Capture currently forces ISO √2, rather than allowing square output. Existing detectors already reject some invalid quads. CamScanner's neural output is used for line extraction; its exact semantic heatmap channels are not established. Paper dewarping is not equivalent to calibrated lens-distortion correction.

| Component | CamScanner evidence | Our baseline | Status / priority |
|---|---|---|---|
| ML corners | MNN forward → EDLine → clockwise sort → adjustment; detection thumbnail long side 416 | ONNX OCR runtime exists, no capture corner model | Missing / critical |
| Color edges | CannyColor/Sobel/colored-line native symbols; not proof that every UI path uses these | Capture saturation mask followed by grayscale edge/bright extent | Partial / high |
| Quad validation | native adjustment and ordering | convexity, area and border rejection; no unified angle/edge-balance gate | Partial / high |
| Curved border | separate native curved-border paths | four-corner planar warp | Missing / medium |
| Nonplanar dewarp | separate crop/dewarp APIs | planar perspective only | Missing / medium; eight-point boundary correction is only an approximation, not calibrated lens correction or full book flattening |
| Output dimensions | corner geometry, alignment, optional 3000px upscale | capture forces √2; generic gallery path has its own geometry | Partial / medium |
| Boundary IoU | preview handler calls mode IoU with competing boundaries; preview/capture correspondence not established | no comparable mapped preview/capture diagnostic identified | Missing / low; must not compare different coordinate systems |
| Preview/capture separation | fast YUV and still-image paths | separate vendor preview and RGB still-image entry | Present; preserve |
| Guidance | not reverse-engineered fully | generic closer instruction under low page-share rejection | Partial / low |

## Missing/partial component implementation assessment

- **ML detector:** separates learned document appearance from background brightness. Highest value for pale seats; medium/high effort: verify license, actual tensor contract, preprocessing, confidence, coordinate mapping and native resource lifetime. Never assume requested 416/0–1 contract fits a downloaded model.
- **Color-gradient fallback:** detects boundaries with weak luminance contrast. Medium effort; gradients per RGB channel, nonmaximum suppression/hysteresis and contour candidates; preserve old detector as final fallback.
- **Shared quad validator:** rejects folded/self-intersecting/imbalanced or implausible candidates and tries the next contour. Medium effort; strict requested angle/balance limits can reject real perspective, so log rejection and fail safely instead of fabricating a page.
- **Geometry dimensions:** medium effort; preserve measured aspect, align dimensions and enforce requested OCR minimum within memory cap. Upscaling cannot add handwriting detail. Requested skew and normal branches both use averages; document this rather than claim CamScanner exact equivalence.
- **Curved-edge detector/dewarp:** high effort. Straight-line interpolation cannot detect curvature: boundary evidence must be searched in the image. Five evidence samples per edge and a bounded Coons-patch remap can approximate bowed boundaries, but cannot infer interior folds or remove calibrated lens distortion.
- **Guidance:** low effort; too-large, too-small and invalid-ratio messages need explicit precedence and landscape-aware ratio interpretation.
- **Preview/capture IoU:** medium effort because preview sensor crop/rotation/mirroring and capture EXIF must match. Only compare normalized polygons with a documented mapping and freshness; otherwise explicitly skip, never log misleading numeric IoU.

## Existing working features to preserve

- Preview rendering/detection and saturation-mask settings; capture saturation fallback.
- CameraX cleanup, executor lifecycle, OIS/EIS and JPEG/EXIF path.
- Capture orientation, manual crop, gallery behavior and SidewaysPage.
- OCR engines including CRNN fallback, raw OCR/manual values, confidence-gated date correction (no majority year correction), grid thresholds, physical row mapping and variable row counts.
- Backup/restore, persistent data, signer/in-place update and release quality checks.

## Validation plan and acceptance limits

Pure unit tests: model heatmap decoding/coordinate mapping, quad validation, geometry dimensions, boundary curvature and guidance. Device instrumentation: real bundled model smoke inference, no assertion that synthetic blank paper is confidently detected. CI compilation/JVM tests do not replace A4/A5 bright-seat device validation. Do not force 40/20 rows or 33 dates to manufacture acceptance. Record model contract/license and implementation outcomes below. No proprietary CamScanner library/model is copied.

## Implementation outcomes / intentional deviations

1. **ML:** bundled model 13,167,814 bytes from `ucmao/juziscan` (repository HEAD observed `f1105cd8d3763afce56eb880c62f9ad64ad3b6fa`), SHA-256 `950070fd4a46e25d46db7c35d0ed77612d9063f70d4543c7c504f0da6a943a89`. Upstream repository MIT notice is shipped beside the model; upstream model-specific training-data provenance was not independently established. Actual graph input `img`: float NCHW `[batch,3,256,256]`, RGB/255; output `heatmap`: `[1,4,128,128]` at runtime. Keep a <=416px aspect-preserving thumbnail, then resize to model's **required 256 square**, with inverse endpoint coordinate mapping. Feeding 416 square directly would break this model. Four per-channel argmax peaks must each exceed 0.26; duplicate/nonfinite peaks and invalid quads fall back. Shared ORT **1.19.2 retained**, not downgraded. Input/output native tensors, session and options are closed per capture; no camera lifecycle edits. Cancellation propagates; exceptions/linkage errors log and fall back.
2. **Color fallback:** RGB Sobel sum-of-squares magnitude, directional NMS (strongest channel orientation), connected hysteresis, OR with grayscale OpenCV Canny, contour close/approximation. Existing saturation comes before this new edge fallback; unchanged DocumentDetector remains last.
3. **Validation:** one capture-only gate for ML, saturation/color contour candidates, and old detector result. Sorted contour candidates continue on rejection. ML ratio is the narrower requested interval; all use convexity, bounds, frame share, 70–110 degree angles and <=1.25 opposite-edge imbalance. Existing gallery/manual policies untouched. If old detector's one returned result is rejected it is not warped; the old detector internals are deliberately not rewritten to enumerate more candidates.
4. **Dimensions:** new capture-only mean-edge dimensions, minimum requested height 2400 via uniform scale, rounded to four, maximum long edge 3200. Memory cap wins for very wide landscape pages, preserving aspect. Optional 3000 upscale omitted; 2400 minimum already enlarges small captures. Old IsoPaperWarp helper/tests retained for compatibility but capture no longer calls it. Gallery exact/generic paths unchanged.
5. **Curves/dewarp:** actual grayscale-gradient boundary searches at quarter/midpoint samples within a bounded normal band. Require coherent quadratic bow on all three interior samples of a side and midpoint deviation >3%, <7%; otherwise planar fallback. Eight-point Coons boundary warp with bilinear image sampling and fold/Jacobian guard. This is approximate boundary dewarping, **not** calibrated lens-distortion removal or inference of interior wrinkles. White-on-white boundaries may be unsupported; log planar fallback rather than invent geometry. Larger/ambiguous deformation is intentionally rejected.
6. **Guidance:** paper-area precedence (too near >90%, too small <55%), landscape-aware invalid ratio message, otherwise ready. Applied to existing preview text/toast and capture diagnostics; no preview detector, acceptance or timer changes.
7. **IoU:** existing `CaptureGeometry.mapFrameQuad` was found during deeper audit and preserved (baseline table should be read as no *active capture IoU diagnostic*, not no mapping utility). Added read-only raw-preview snapshot with CameraX rotation and 2-second shutter freshness; freeze immediately before existing takePicture. Capture rotates and uses existing centre-crop mapping hypothesis; convex polygon IoU, not bbox IoU, warns <0.5. Every comparison labels mapping **approximate, sensor crop not calibrated**. No fresh sample/quad means explicit skip. IoU never overrides accepted capture corners. Different stream FOVs/device stabilization can bias this diagnostic; it is not calibrated agreement proof.

## Host model smoke evaluation (not device acceptance)

Python ONNX Runtime CPU successfully loaded the actual bundled model and produced finite `[1,4,128,128]` outputs. Three existing already-cropped sample scans had peak scores approximately `[.026,.012,.012,.006]`, `[.286,.741,.248,.166]`, `[.004,.002,.001,.003]`; none meets all four >=.26. This is **not** a passing detection benchmark or a reason to lower the confidence gate blindly. Full-frame bright-seat A4/A5 performance remains untested. No row count/date count/year outcome is promised or synthesized.

## Tests / release record

New JVM tests cover heatmap peaks/failure, quad ordering/validation, geometry dimensions/cap, straight/coherent/spurious curve samples, real synthetic boundary evidence and remap, equal-luminance color edges, guidance and polygon IoU. Device-only test loads and runs the real native model and then calls the synthetic bitmap adapter; synthetic image detection may legitimately be null. Existing scanner bitmap test is updated only to invoke the now-suspending capture entry. CI and device execution status will be recorded after the build; do not infer device validation from compilation.

### CI iteration 1

Run 49488203982 stopped at Kotlin compilation: the new decoder initially reused the name `HeatmapCorners`, which already existed as a pure decoding helper (but was not wired to a capture model/session). Fixed by naming the model-contract-specific decoder `CaptureHeatmapDecoder`, preserving the old helper and its tests unchanged. This corrects the baseline: **runtime capture ML integration/model was missing; a heatmap utility already existed**. Existing `CornerRefiner` and `CaptureGeometry` utilities likewise remain intact. Also removed per-pixel object allocation in the eight-point remapper to avoid phone GC stalls. No failing build is offered as an APK.

Device smoke tests are also compiled by CI (`:app:compileDebugAndroidTestKotlin`), but not executed without an Android device. CI verifies the bundled model's exact SHA-256 before running tests. Existing pure `HeatmapCorners` and `CornerRefiner` are baseline **partial** corner infrastructure, not active capture neural detection.

CI run [49488612308](https://github.com/hasanrezaie044-cloud/Ocr/actions/runs/49488612308) passed all five jobs for source f0e2156, including both JVM build variants, minified signed release packaging and APK verification. A follow-up CI change adds model-integrity enforcement and compilation (not execution) of Android instrumentation sources, plus shutter-snapshot freshness tests. Device acceptance on bright-seat A4/A5 is still pending.
