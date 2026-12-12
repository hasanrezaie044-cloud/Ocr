# Open-source research and code-reuse audit — Atieh Persian form OCR

Status: **research only**. Nothing in `app/src` was modified for this document, no dependency was
changed, no model was downloaded into the repository, and the working branch was not switched. The
only files this round adds are this document and `docs/INTEGRATION_ROADMAP.md`.

Date: 2026-12-11 · Branch `arena/759ac913-ocr` · Atieh commit `dc0c97b` (build 18 / 1.12.0)

---

## 0. Evidence labels used everywhere below

Every row of every table in this document carries one of these. They are not decoration: the whole
point of the round that produced this file is that a claim without a measurement is not a claim.

| mark | meaning |
|---|---|
| **[S]** | I opened the file in a clone of the repository and read the code. |
| **[T]** | The repository contains an automated test asserting this; I read the test. *I did not run it.* |
| **[M]** | Measured in **this** repository, in an earlier round, with the command/CI run named. |
| **[D]** | Claimed by the project's own documentation. I did not reproduce it. |
| **[U]** | Not verified by me, and not claimed clearly by anyone. Treat as unknown. |
| **[X]** | Not supported — the code that would have to do it does not exist. |

No accuracy percentage, FPS figure or memory number in this document was invented. Where a number
appears it is attributed to one of the marks above, and §8 states exactly what was and was not run
during this round.

---

## 1. What Atieh is today (audit of the code that exists)

### 1.1 Build and packaging

| property | value | mark |
|---|---|---|
| `applicationId` / namespace | `ir.atieh.formocr` | [S] `app/build.gradle.kts` |
| `compileSdk` / `targetSdk` / `minSdk` | 35 / 35 / 26 | [S] |
| versionCode / versionName | 18 / 1.12.0 | [S] |
| ABIs shipped | `arm64-v8a` only (by design; the comment records that shipping x86_64 too cost 25 MB) | [S] |
| language | Kotlin 2.x + Jetpack Compose (BOM 2024.10.01), Java 17 target, KSP/Room | [S] |
| OCR runtimes | `com.microsoft.onnxruntime:onnxruntime-android:1.19.2`, `cz.adaptech.tesseract4android:tesseract4android:4.8.0` | [S] |
| Camera | CameraX 1.4.0 (core/camera2/lifecycle/view) | [S] |
| release APK | **38 402 212 B**, signed with the committed key, versionCode 18 | [M] CI run `48763753305`, `RELEASE-VERIFICATION.md` |
| unit tests | **546 tests, 0 failures** on a plain JVM | [M] same run |
| test sources | 35 Kotlin test files, 5 701 lines, no `androidTest` source set (the Gradle block references one that does not exist) | [S] |
| models in the APK | `digits_crnn.onnx` 2 564 959 B, `paddle_arabic_ppocrv5.onnx` 8 026 578 B + `_chars.json` 4 612 B, `tessdata/fas.traineddata` 431 500 B | [S] `app/src/main/assets/` |
| models directory total | 11 MB models + 424 KB tessdata | [S] |

### 1.2 The pipeline as implemented

The whole still-image path lives in `app/src/main/kotlin/ir/atieh/formocr/pipeline/` (≈ 25 800 lines
of Kotlin in `app/src/main`). Stage by stage, with the file that owns it:

1. **Decode / orient / budget** — `ImageLoader.kt`, `CaptureBudget` (used by `ScanPipeline`):
   capture ceiling `CAPTURE_WORKING_WIDTH = 2600`, page long edge `TARGET_LONG_EDGE = 2400`,
   `MIN_LONG_EDGE = 1500`, `ENLARGE_MAX = 2.5`, `MAX_WARP_LONG_EDGE = 3200`. **[S]**
2. **Page localisation** — `PageLocator.kt` (269 lines) is a ladder over four sources:
   preview *hint* → `DocumentDetector` (1 129 lines: contour/brightness-extent/line-quad paths) →
   `CornerRefiner` (265 lines, edge-snap and line intersection) → `LatticeLocator` (634 lines,
   density-of-rules + tilt) → `Perspective.extentQuad`. Each step has a plausibility test
   (`PageLocator.isPlausible`, brightness step, area bounds). **[S]**
3. **Rectification** — `Perspective.rectify` with `measureAspect` choosing between the mean-sides
   ratio and Zhang–He (`Perspective.zhangHeRatio`), plus an A4 snap only where the measured ratio
   warrants it. **[S]**, **[T]** `PerspectiveAspectTest`, `PerspectiveRectifyTest`.
4. **Lighting / enhancement** — `Enhancer.kt` (609 lines): `flattenBackground` division, paper-level
   normalisation with a soft knee, unsharp masking, `magicColor` / `documentColor` / `customColor`
   colour paths, `autoMode`, `detectBlur`, plus `Perspective.flattenLighting`. **[S]**, **[T]**
   `EnhancerTest`.
5. **OCR input choice** — `OcrPrep.choose` scores four candidate images (stroke energy, ink mass,
   clip share, spread) and records the label that reached the recogniser; that label is printed in
   the benchmark ("اسکن ۱ — ورودی OCR (بهبودیافته)"). **[S]**, **[M]** `eval/SCANNER-BENCHMARK.md`.
6. **Table geometry** — `FormGridDetector.kt` (862 lines: rule rows/columns, `hint()` for
   template-assisted detection, `longestEvenBlock`, `dropBorderArtefacts`), `TableGeometry.kt`
   (434 lines: `box`, `cellAt`, `readingOrder`, `problems()`, `rescaledTo`, `toGrid`),
   `TableStructure.kt`, `CellExtractor.kt`, `TableGeometryTest` / `GridFitTest` /
   `MergedCellExtractionTest`. **[S]**, **[T]**
7. **Cell reading** — `CellReaders.kt` (`NumericReader`, `TextReader`, `DateReader`, `ColumnTyper`),
   `DateSkeleton.kt` (873 lines, date layout algebra), `CellPreparer.kt`, `PersianText.kt`
   (normalisation + Levenshtein), `PaddleTextRecognizer.kt` (PP-OCRv5 Arabic ONNX),
   `OcrEngine.kt` (1 002 lines, orchestration and status). **[S]**
8. **Review / training / export** — `ReviewScreen`, `TrainingScreens`, `TrainingViewModel`,
   `training/ModelRegistry` (470 lines), `training/DatasetBuilder`, `training/LayoutAnnotator`;
   `Exporter.kt` (CSV, XLSX via `XlsxWriter.kt`, PDF via the platform `PdfDocument`, with every
   value drawn as text and graded by confidence) **[S]**.

### 1.3 What is measured and green

| fact | number | mark |
|---|---|---|
| digit recognition, per-column exact match (the model in the APK) | km 97.9 %, hours 100 %, serial 69.7 %, highway 71.4 %, **total 87.8 % exact / 92.9 % per digit** over 329 cells | [M] `docs/ACCURACY.md`, `tools/training/evaluate.py` |
| scanner benchmark, اسکن ۱ | `1576x2157`, 38 rows, 11 columns, 38 date cells, 38 skeletons, 100 % | [M] `eval/SCANNER-BENCHMARK.md`, run `48763753305` |
| same, 1480 px / 1280 px width | 36/38 and 30/38 skeletons | [M] |
| app-processing screenshot | 34 rows, 5 columns, **0** date cells | [M] |
| lattice stage on the two real captures | crop 51 % / 24 % of the frame; all four reference scans, the reference form and the screenshot refused | [M] Python replica + CI |
| Persian **text** accuracy | **no measured figure exists** in this repository | [M] absence is itself the finding |

### 1.4 What is incomplete or failing (this is what the research has to serve)

| # | problem | where it lives | state |
|---|---|---|---|
| F1 | **The crop finds the printed table, not the paper**, on the white-sofa capture | `LatticeLocator` (density of rules) | open; the 1400 px + tilt change fixed the left columns, not the sheet edge |
| F2 | **Row shifting / column misassignment** on real captures | `FormGridDetector` ↔ `TableGeometry` | open; no root cause yet |
| F3 | **Persian text cells** have no accuracy number at all; `TextReader` falls back to Tesseract when Paddle is unavailable and flags every Paddle reading for review | `CellReaders.kt`, `PaddleTextRecognizer.kt` | working but unmeasured |
| F4 | **Handwritten dates** collapse when the rectified cell is small (recorded in `ScanPipeline` KDoc: 171×54 px cells read 29/38; 135×37 px cells read 0/38) | `DateSkeleton`, `CellPreparer` | partially mitigated by `TARGET_LONG_EDGE = 2400` |
| F5 | **Enhance/PDF parity** and the `مبدا` vs `تاریخ` label | `Enhancer`, `Exporter`, `ReviewScreen` | open |
| F6 | **Live preview** uses `DocumentDetector` only (`DocumentAnalyzer.analyze`), never the lattice classifier | `ui/DocumentAnalyzer.kt` | by design, but it means the preview and the still disagree |
| F7 | **No dewarping** for curved paper | — | [X] grep `dewarp|curl|bend` finds nothing |
| F8 | **No searchable PDF**; the PDF draws the recognised values as visible text, not an invisible layer over the image | `Exporter.writePdf` | [S] |
| F9 | Diacritics/handwriting: CRNN digit model + Tesseract/Paddle text model are the only scripts; the *training* screens can label cells and train a layout model, but no text model is retrained in-app | `training/` | [S] |

---

## 2. Repositories actually inspected

All five named repositories exist; all were cloned (shallow) into `/tmp/repos` in this session, and
their file trees were read through the GitHub API where a full clone was too large. Commit hashes are
the ones `git rev-parse HEAD` returned.

| repo | commit | size | lang | license | verdict in one line |
|---|---|---|---|---|---|
| `egdels/MakeACopy` | `76fb11245b4ae985cad762e285de0934eb2269b8` | 582 MB (API); sparse checkout 209 MB | Java | Apache-2.0 | **the one real donor**: corner model + training code + edge-snap + Sauvola + searchable-PDF text layer |
| `shubhambansal500/librescan` | `e58b0d8cafd783cb901e7a9852b20d11d392f37e` | 6.2 MB | Dart/Flutter | MIT | no reuse: Flutter, naive corner scan, English tessdata only |
| `aylar23/document-scanner` | `c2b62e1db4ba3259696bdf012e1fa95dfa3f1039` | 15 MB | Kotlin + C++ | **none** | best algorithms of the four, **unusable** — no license at all |
| `dominikmuellr/trudido-scanner` | `d31dad2480e0033dac0f38b1893a7f12d84becaf` | 20 MB (API); 65 MB of it is vendored OpenCV | C++/Kotlin | **GPL-3.0** | excluded: copyleft would relicense the whole app |
| `PaddlePaddle/PaddleOCR` | `5cf92330404ea5860077b488557bdce2268e980e` | 1.96 GB | Python | Apache-2.0 | the source of the rec model Atieh already ships; SLANet is not Android-friendly |
| `RapidAI/TableStructureRec` | `f79a85dbcbc0c14a5b5a14491a51d0855334d859` | 10.8 MB | Python | Apache-2.0 | best evidence base for table-structure **model choice**, Python-only runtime |
| `klopstack/uvdoc-onnx` | `aabe49561f0db56840e77b710e69a594f9f75df1` | 31 KB | Python | MIT | 214 KB dewarp ONNX — cheap experiment, not yet tried |
| `iw4p/ketab-ocr` | `f1fc8b7cec32812b8043e60f9ea1ac6485f401ef` | 584 KB | Python | Apache-2.0 (repo) | 5.6 M-param Persian ONNX reader, weights on HuggingFace (unreachable here) |
| `ossappscollective/OSS-DocumentScanner` | `b086c48713620061e25a7eef8edd94f72c16a8ff` | 73 MB | C++/TS | MIT | React-Native core; MIT alternative to MakeACopy, not read in depth |

Found by search and **not** relied on: `mayuce/AndroidDocumentScanner`, `Kuama-IT/android-document-scanner`,
`zynkware/Document-Scanning-Android-SDK` (no license), `LittleTrickster/PDF-Doc-Scan`,
`torvexlabs/lynxtsr`, `kuzeyt32/DocScanAI`, `reza1615/PersianOcr` (2016, no license),
`prp-e/persian_ocr_project` (GPL-3.0), `persian-dataset/Arshasb` (dataset, MIT).

---

## 3. Repository-by-repository source analysis

### 3.1 MakeACopy (Apache-2.0) — the document boundary problem, solved with a model

**Corner detection.** `app/src/main/java/de/schliweb/makeacopy/ml/docquad/`
(`DocQuadRunner.java` 286, `DocQuadPostprocessor.java` 1 113, `DocQuadScore.java` 230,
`DocQuadLetterbox`), `ml/corners/` (`DocQuadDetector.java` 248, `EdgeSnapCornerRefiner.java` 616,
`RotatingDocQuadDetector.java` 229), `framing/QuadPlausibility.java` 339. **[S]**

* Input `[3,256,256]`, letterbox on **black**; outputs corner heatmaps `[4,64,64]` and mask logits
  `[1,64,64]`. Two threads on CPU ("measured on a Pixel 7a"). **[S]** `DocQuadRunner.java`
* I verified the architecture from the **shipped weights' layer list** rather than from prose: the
  ncnn `.param` has 154 layers — 40 `Convolution`, 15 `ConvolutionDepthWise`, 20 `HardSwish`,
  8 `HardSigmoid` (a MobileNetV3 signature), 21 `BinaryOp` add, 3 `Interp` upsample — and two heads:
  `conv_100 → out0` with `0=4` channels and `conv_98 → out1` with `0=1`. **[S]**
  `app/src/main/assets/docquad/docquadnet256_trained_opset17.ncnn.param`, 13 650 B, 176 blobs.
* Weights: 13 275 472 B fp32. **[S]**
* Postprocessing is the interesting half: argmax or 3×3 or **5×5 quadratic subpixel** peak, then a
  **mask→oriented-rectangle (PCA)** alternative quad, then a **penalty-based choice** between the two
  (`quadPenaltyGeometry`: out-of-bounds, self-intersection, convexity, area, edge ratios;
  `maskDisagreementPenaltyForCorners`). This is what keeps a broken heatmap from producing a
  self-intersecting crop. **[S]**
* **Training code is in the repository**: `training/docquad_m1..m3` (letterbox, targets, losses,
  metrics, synthetic dataset, train loop, `export_onnx.py`). Dataset cards in `NOTICE`.
  **[S]**, weights and pipeline **[D]**.

**Edge-snap refinement — directly relevant to Atieh's F1.** `EdgeSnapCornerRefiner.java`: sample
support points along each edge, search the strongest Sobel gradient along the edge normal with
parabolic subpixel refinement, robust total-least-squares line fit with one outlier-reweighting pass,
intersect adjacent lines, guard against shifts > 3 % of the diagonal and against non-convex results.
**[S]** The key rule, quoted because it *is* Atieh's bug:

> "Ein Gradienten-Peak mit einem gegenläufigen Peak ähnlicher Stärke (`LINE_PAIR_FRACTION`) höchstens
> so viele Pixel daneben ist eine gedruckte Linie (dunkel auf hell: zwei Kanten), nicht die
> Papierkante (eine Stufe), und wird übersprungen. Ohne diese Regel rasteten Formulare und
> Datenblätter auf ihre Rahmenlinie ein (Sheets Eval, SmartDoc: 56 statt 64 von 75 Fotos mit allen
> Ecken innerhalb 1 %)." — `EdgeSnapCornerRefiner.java:91-100` with `LINE_PAIR_DISTANCE = 4`,
> `LINE_PAIR_FRACTION = 0.5`. **[S]**

That is: a printed rule is a *pair* of opposing gradients a few pixels apart; a paper edge is a
*single* step. Without the pair test, forms snap to their printed frame — **56/75 photos with all
corners within 1 % instead of 64/75** **[D]** (their measurement, their sets).

**Enhancement.** `utils/image/raster/Enhance.java` (393) — 40×40 block paper estimate (25 % brightest
pixels per block), lift to white (removes shadows **and** colour casts), ink stretch to black, unsharp
on luma; `BlackWhite.java` — Sauvola over a text-line window, written to avoid two full integral
images ("140 MB" comment). No OpenCV anywhere: the `NOTICE` records that OpenCV was removed and the
work is plain Java. **[S]**

**OCR.** `utils/ocr/paddle/` (`PaddleDetRunner` 335 = DBNet, `PaddleRecRunner` 653,
`DbPostProcessor` 405, `CtcDecoder` 245, `LineSplitter` 358, `WordSplitter` 599,
`MultiColumnLayoutPolicy` 795, `OCRPostProcessor` 460) — all running on **ncnn**, 8 PP-OCRv5
recognition models + PP-OCRv6 small, incl. `arabic_PP-OCRv5_mobile_rec` 7.91 MB. **[S]**

**Searchable PDF.** `utils/export/PdfWriter.java` 317, `PdfTextLayer.java` 248, `GlyphlessFont.java`
282, `PdfCreator.java` 1 271: a **glyphless Type0/Identity-H font with an empty glyph pair and a
ToUnicode map**, text drawn in render mode 3, one run per OCR line scaled to the line box, RTL lines
written in visual order, so extractors get Persian back without embedding a 12 MB Noto per script.
**[S]** This is the cleanest reusable component in the whole survey.

**Runtime cost.** ncnn is **not committed**: `app/src/main/cpp/CMakeLists.txt` builds a reduced,
statically linked `libmakeacopy_ncnn.so` from the `external/ncnn` submodule (BSD-3) via
`scripts/build_ncnn_android.sh`, one library per ABI; the `NOTICE` says the sources are unmodified.
**[S]** So reusing their model the way *they* run it means adding an NDK build.

### 3.2 LibreScan (MIT) — no, and why

`lib/services/image_processing.dart`'s `suggestCorners` scans 7 rows/columns from each side for the
first gradient above a fixed threshold of 22 and takes medians — an axis-aligned box, no quad, no
pair test, no plausibility beyond "≥ 30 % of the frame". **[S]** That is exactly the approach
`docs/SCANNER-AUDIT.md` shows latching onto the picture frame. OCR is Tesseract via
`tesseract_ocr` with **`bundledLanguages = ['eng']`**; binarisation is Otsu + a gamma/contrast
adjust; PDF is built in Dart. Flutter → nothing here can be linked into a Kotlin app. **[S]**
Verdict: **conceptual reference only**.

### 3.3 aylar23/document-scanner (no license) — best algorithms, legally unusable

`scanner/detect/src/main/cpp/detector.cpp` (36 107 B): integer 5-tap Gaussian, Sobel, NMS, edge
binarisation, connected components, **180-step Hough** with near-horizontal/vertical clustering,
quad assembly and ordering; buffers are preallocated and reused per frame (`resizeBuffers`), and the
downscale is fused with the optional rotation. `scanner/imaging/src/main/cpp/enhance.cpp` (15 106 B):
Rec.601 luma, **Sauvola adaptive threshold via integral images**, percentile contrast stretch with a
clip fraction, per-channel white balance to a high-percentile paper peak, paper white normalised to
235 to leave specular headroom. **[S]**

Both files carry **no JNI and no Android headers on purpose** so they compile on a workstation:
`scanner/detect/src/test/cpp/detector_harness.cpp` (19 246 B) asserts **mean corner error under 2 % of
frame width** on generated fixtures with exact ground truth, and `MUTATIONS.md` records deliberately
broken variants. **[S]**, **[T]** (the harness is a test, but I did not compile it).

The repository has **no LICENSE file** and GitHub reports `license: null`, so default copyright
applies: copying either file into Atieh would be infringement. Its value to Atieh is as a **published
algorithm description to reimplement independently** — which is what §10 recommends for the
enhancement stage, not as code to paste.

### 3.4 dominikmuellr/trudido-scanner (GPL-3.0) — excluded by license, not by quality

`scanner/` is a genuine AAR module: `scanner.cpp` 482 lines with **six** detection strategies
(`findContours`+`approxPolyDP` with `RETR_EXTERNAL`, per-channel Canny, per-channel + SAT,
Lab-channel Canny, CLAHE-Canny), an edge-support score, and CameraX glue; `CMakeLists.txt` links a
**vendored OpenCV 4.13.0** whose static libraries alone are 65 MB in-tree for four ABIs. **[S]**
Tests: two `ExampleUnitTest`/`ExampleInstrumentedTest` stubs, i.e. **no real tests** **[S]**.

GPL-3.0 on the module means linking it into Atieh makes the whole app GPL — it cannot ship as this app
does. Nothing here is worth a relicense. **[S]**

### 3.5 PaddleOCR / PP-Structure (Apache-2.0) — the table model is the wrong tool for this app

* Structure models present in `configs/table/`: `SLANet.yml`, `SLANet_lcnetv2.yml`, `SLANet_plus.yml`,
  `SLANeXt_wired.yml`, `SLANeXt_wireless.yml`, `table_master.yml`; pipeline modules
  `paddleocr/_models/table_structure_recognition.py`, `table_cells_detection.py`,
  `table_classification.py`, `_pipelines/pp_structurev3.py`. **[S]**
* SLANet = PPLCNet + CSPPAN + **SLAHead** (`ppocr/modeling/heads/table_att_head.py`, 421 lines). The
  head is an **autoregressive decoder**: `for i in range(max_len + 1)` with `argmax` per step and a
  per-step location branch, `max_len` 488 in the shipped config; `loc_preds` are decoded into
  **cell bounding boxes** (`ppocr/postprocess/table_postprocess.py`, `bbox_batch_list`). So yes, the
  model yields cell coordinates — but only after a 488-step sequential decode. **[S]**
* Export: `deploy/paddle2onnx/readme.md` covers det/rec/cls only; the SLANet doc itself says "由于C++
* 预处理后处理还未支持SLANet" (C++ pre/post-processing does not support SLANet yet). **[S]**
* Accuracy: SLANet-LCNetV2 **76.67 %** structured accuracy on PubTabNet **[S]** (`docs/version2.x/algorithm/table_recognition/algorithm_table_slanet.md`);
  independent TEDS comparisons in `RapidAI/TableStructureRec` place SLANet around 0.72–0.85 TEDS
  depending on variant **[S]** (their table, their dataset).
* **The decisive point for Atieh**: PubTabNet is *Chinese/English document tables in HTML*; our form
  is a **fixed, known, wired template of 38×11 cells**. We already know the structure; a structure
  *predictor* is the wrong stage. And Atieh already ships the part of PaddleOCR that matters to us —
  the PP-OCRv5 Arabic recogniser, as ONNX (`docs/PADDLEOCR.md` records the provenance, paddle2onnx
  opset 11, output `1×40×749`, max abs diff vs Paddle Inference **1.76e-6**). **[S]**, **[M]**

### 3.6 RapidAI/TableStructureRec (Apache-2.0) — evidence base, not a runtime

A Python inference library over ONNXRuntime for wired (`wired_table_rec`, LORE-family) and lineless
(`lineless_table_rec`) table models plus a table classifier, with a published TEDS table:
surya-tabled 0.339, table-transformer 0.600, PP-Structure table_master 0.616, PP-Structure engine
0.679, **RapidTable(SLANet) 0.717**, wired v2 + lineless 0.777, PaddleX SLANetXt+RT-DETR 0.799,
**RapidTable(SLANet-plus) 0.845**, unitable 0.862. **[S]** read from `README_en.md`.
Weights are downloaded at runtime by the packages; I did not fetch or inspect them. **[U]**
Use to Atieh: **model-selection evidence** for a *fallback* if we ever want a learned row/column
recovery; not a runtime we can ship.

### 3.7 klopstack/uvdoc-onnx (MIT) and iw4p/ketab-ocr (Apache-2.0)

* uvdoc-onnx: UVDoc (Verhoeven et al., SIGGRAPH Asia 2023) exported to ONNX, **214 KB weights**,
  ONNX Runtime only, "well under a second" on CPU **[D]**, MIT glue and MIT upstream
  (`tanguymagne/UVDoc` and `UVDoc-Dataset` both MIT — verified via API). Dewarping is what Atieh
  has no answer for at all (F7). **[S]**/**[D]**
* ketab-ocr: 5.6 M-parameter **ONNX** Persian printed-text reader + a 4.8 MB line finder; its own
  benchmark table reports CER 0.09 % (v9) on Arshasb, 3.65 % on IDPL-PFOD, versus **Tesseract(fas)
  1.36 % / 16.22 %** **[D]** (self-reported, not reproduced). Repo is Apache-2.0; the weights live on
  HuggingFace, which this sandbox cannot reach, so both the weights and the card's license are
  **[U]** here. This is the only candidate that could plausibly beat the shipped PP-OCRv5 on Persian
  *text* cells — and it is worth exactly one benchmark, not a rewrite.

---

## 4. Feature comparison

Marks as in §0. "Atieh" = this repository at `dc0c97b`.

| Capability | Atieh | MakeACopy | LibreScan | Native Scanner (aylar23) | PP-Structure | Other candidates |
|---|---|---|---|---|---|---|
| **Automatic page detection** | heuristic ladder: contour → brightness extent → line-quad → lattice (`PageLocator`, `DocumentDetector`) **[S][T][M]** | **learned**: DocQuadNet-256 (MobileNetV3+FPN, 13.3 MB) + penalty choice + edge-snap **[S][D]** | first-gradient box, axis-aligned **[S]** | 6 Canny/Hough/contour strategies in C++ **[S]** | none (table box only, via PaddleX RT-DETR) **[S]** | uvdoc-onnx: none (dewarp only) **[S]** |
| **Four-corner accuracy** | corner refinement exists (`CornerRefiner`) **[S]**; no end-to-end corner-error metric in the repo **[U]** | published: mean error 1.0–1.6 % of diagonal on their crop path; 5.2 %→1.4 % on a tilted hold-out **[D]** | untested **[U]** | host harness asserts **< 2 % of frame width** on synthetic fixtures **[S][T]** | n/a | — |
| **Perspective correction** | `Perspective.rectify`, Zhang–He aspect, A4 snap **[S][T][M]** | homography + dewarp model **[S]** | Dart warp **[S]** | `warpPerspective` **[S]** | n/a | — |
| **Shadow removal** | `flattenBackground` division + soft knee **[S][T]** | block paper lift (40×40, 25 % brightest) **[S]** | none beyond contrast **[S]** | Sauvola + per-channel paper balance **[S]** | n/a | RapidUnDistort (separate repo) **[U]** |
| **Uneven illumination** | same as above (`Enhancer.normalise`, `flattenLighting`) **[S]** | same as above **[S]** | gamma only **[S]** | percentile stretch + white balance **[S]** | n/a | uvdoc-onnx (curvature, not lighting) **[D]** |
| **Adaptive binarization** | `ImageOps.binariseCell`, `blackAndWhite` mode **[S]** | Sauvola (`BlackWhite.java`), memory-conscious **[S]** | Otsu **[S]** | Sauvola via integral images **[S]** | n/a | — |
| **Dewarping (curved paper)** | **none [X]** | cylindrical Bezier model + `applyDewarp` **[S]** | none **[X]** | none **[X]** | none **[X]** | uvdoc-onnx 214 KB ONNX **[D]** |
| **Table detection** | `FormGridDetector.detect` + template assist **[S][T][M]** | **none [X]** | none **[X]** | none **[X]** | SLANet family, cell bboxes **[S]** | wired_table_rec / lineless_table_rec (TEDS 0.75/0.78) **[S]** |
| **Row/column detection** | rule rows/cols, `longestEvenBlock`, `evenLadder` **[S][T]** | none **[X]** | none **[X]** | none **[X]** | SLANet structure tokens **[S]** | TableStructureRec wired model **[S]** |
| **Cell coordinates** | `TableGeometry.box/cellAt`, spans, `problems()` **[S][T]** | none **[X]** | none **[X]** | none **[X]** | `loc_preds` → `bbox_batch_list` **[S]** | same |
| **Persian text OCR** | PP-OCRv5 Arabic ONNX 8.0 MB + Tesseract `fas` 431 KB, vocabulary snap measured 132/284 → 234/284 **[S][M]** | 8 PP-OCRv5 rec models incl. arabic (ncnn) **[S]** | no (`eng` only) **[S]** | ML Kit bundled **Latin** **[S]** | model exists upstream, not shipped as Android asset **[U]** | ketab-ocr 5.6 M ONNX **[D]** |
| **Persian digit OCR** | own CRNN 2.56 MB, **87.8 % exact / 92.9 % per digit** **[M]**; the Paddle charset carries all ten Persian and all ten Arabic digits plus پ چ ژ گ ک ی (747 entries) **[S]** | via arabic rec dictionary **[U]** | none **[X]** | none **[X]** | none **[X]** | — |
| **Offline** | yes, asserted (no INTERNET permission in the CI check) **[M]** | yes (F-Droid build) **[D]** | yes **[S]** | yes **[S]** | Python only offline **[S]** | yes |
| **Android / ONNX** | ONNX Runtime 1.19.2 + tesseract4android already in the APK **[S]** | ncnn (NDK build, `.so` not committed) **[S]** | Flutter plugin **[S]** | pure C++/NDK **[S]** | Python; ONNX via paddle2onnx, no Android runtime **[S]** | uvdoc-onnx: ORT, trivially portable **[D]** |
| **License** | (app has no LICENSE file of its own) **[S]** | Apache-2.0 + NOTICE **[S]** | MIT **[S]** | **none** **[S]** | Apache-2.0 **[S]** | TableStructureRec Apache-2.0; uvdoc-onnx MIT; ketab-ocr Apache-2.0 repo / weights **[U]**; trudido GPL-3.0 **[S]** |
| **Tests in repo** | 546 JVM tests **[M]** | `DocQuadGoldenTest`, `DocQuadLatencyBenchmarkTest`, postprocess compare tests, `training/` eval **[S][T]** | CI badge only **[U]** | host harness + mutation logs **[S][T]** | unit tests in Python **[U]** | — |

---

## 5. Persian OCR: what exists, and what it is worth

The trap here is to swap engines because another one is better known. Atieh already ships **two**
Persian engines and has measured exactly one of them (digits). The table below is what can actually be
tested against the form.

| candidate | architecture | charset / language | weights available? | size | license | Android runtime | offline | Persian + Arabic digits | needs retraining | measured on *our* form |
|---|---|---|---|---|---|---|---|---|---|---|
| **PP-OCRv5 mobile rec (arabic)** — *in the app* | PPLCNet-style CRNN + CTC, 48×320 input, 749-token charset | Arabic script incl. Persian letters | yes, in the repository (converted) | 8 026 578 B ONNX | Apache-2.0 | ONNX Runtime 1.19.2 (shipping) | yes | yes (dict contains ۰–۹ and ٠–٩) **[S]** charset json | no | **no** — only a 3-word smoke test is recorded in `docs/PADDLEOCR.md` **[M]** |
| **Tesseract 5.5.1 `fas`** — *in the app* | LSTM line recogniser | Persian | yes, in the repository | 431 500 B | Apache-2.0 (tessdata: Apache-2.0) | tesseract4android (shipping) | yes | yes | no | **no** |
| **Atieh digit CRNN** — *in the app* | small CRNN + CTC | Persian/Arabic digits | yes, in the repository | 2 564 959 B | project's own | ONNX Runtime | yes | yes | — | **yes: 87.8 % exact** **[M]** |
| **ketab-ocr** | 5.6 M-param line reader, ONNX | printed Persian (book) | HuggingFace (unreachable here) | not measured **[U]** | repo Apache-2.0; weights **[U]** | ONNX Runtime (portable in principle) | yes | claims Persian; digits **[U]** | no | **no** |
| **PersianOcr (2016)** | old Tesseract pipeline | Persian | n/a | — | none | no | yes | **[U]** | yes | no |
| **Sales/other "Persian OCR" repos** | mostly Tesseract wrappers or GPL | — | — | — | — | — | — | — | — | no |
| **English models (PaddleOCR latin, ML Kit Latin)** | — | Latin only | yes | — | — | yes | yes | **no** | — | not applicable |

Conclusion for this stage, stated as a decision rule rather than a preference: **do not replace the
engine; measure it first.** A generator of the 284-cell text set (place names, the «مبدا/مقصد»
columns) run through the four candidate paths (PP-OCRv5, Tesseract `fas`, ketab-ocr if it can be
fetched, and vocabulary-snapped PP-OCRv5) would settle the question in one CI job. Only if ketab-ocr
beats the shipped PP-OCRv5 by a margin that survives a confidence interval on ≥ 200 cells is a swap
justified — and even then it is a *one-file* swap behind the existing `LineReader` interface
(`PaddleTextRecognizer` implements it), because `CellReaders.TextReader` already takes any
`LineReader`.

---

## 6. Licensing and dependency analysis

| source | license | commercial redistribution | obligations | risk for Atieh |
|---|---|---|---|---|
| MakeACopy code (`utils/`, `ml/`, `framing/`, `training/`) | Apache-2.0 **[S]** | yes | keep the license text, state changes, keep `NOTICE`; no trademark use | **low** |
| DocQuadNet-256 weights | Apache-2.0 per their `NOTICE` §12 **[S]** | yes, with attribution | Apache text + attribution; the NOTICE itself flags that **DTD** (texture dataset, "no license file … research purposes") contributed backgrounds, and says "whether the dataset's terms affect the trained weights is not settled; downstream users should assess this" **[S]** | **medium** — a legal question about the *weights*, not the code |
| "Sheet" (source of `Enhance.java` per its own header) | **unknown** **[U]** | unknown | unknown | **medium** — the port is not attributed in `OPEN-SOURCE-LICENSES.md`; verify before copying that file |
| ncnn | BSD-3 (math routines zlib) **[S]** | yes | attribution | low, but building it needs NDK + submodule |
| PaddleOCR models | Apache-2.0 **[S]** | yes | attribution | low |
| `arabic_PP-OCRv5_mobile_rec_infer` already converted in Atieh | Apache-2.0 provenance recorded in `docs/PADDLEOCR.md` **[S]** | yes | attribution | low |
| LibreScan | MIT **[S]** | yes | notice | low, but nothing to reuse |
| aylar23/document-scanner | **none** **[S]** | **no** | — | **blocking** |
| trudido-scanner | GPL-3.0 **[S]** | yes, **as GPL** | whole-app copyleft | **blocking** |
| OpenCV (trudido's vendored 4.13.0) | Apache-2.0 | yes | notice | 65 MB in-tree; not needed |
| UVDoc / uvdoc-onnx | MIT (upstream + glue) **[S]** | yes | notice | low |
| TableStructureRec | Apache-2.0 **[S]** | yes | notice | low; weights **[U]** |
| ketab-ocr | Apache-2.0 repo, weights on HF **[U]** | likely yes | unknown until the model card is read | **unknown** |

Native-library and ABI consequences, which is where "just add a model" usually goes wrong:

* ONNX Runtime **already** costs ~15 MB per ABI in this APK (the `ndk` comment in
  `app/build.gradle.kts` records the measurement that made the app arm64-only), Tesseract ~8 MB.
  A new model that runs on ORT costs **model size only** — 214 KB (uvdoc) or 13.3 MB (DocQuadNet)
  or 8 MB (arabic rec, already paid).
* A new *runtime* (ncnn, OpenCV) costs a native build per ABI plus several MB each; with arm64-only
  that is one build, but it is a build pipeline, not a dependency line.
* Nothing in this survey requires a new transitive Java/Kotlin dependency.

---

## 7. Android / ONNX compatibility assessment

| component | fits today's stack? | why |
|---|---|---|
| DocQuadNet-256 as **ONNX + ORT 1.19.2** | **yes** | the model is a plain CNN (conv/depthconv/hardswish/add/interp) — all ORT-supported; their own history shipped it as `.ort` before switching to ncnn (`NOTICE` §12) and `training/docquad_m3/export_onnx.py` exists **[S]**. 256×256 fp32 is ~0.4 GFLOP-scale; no need for ncnn. |
| DocQuadNet as **ncnn** | yes, but not free | `.so` is built from the submodule, not committed **[S]**; adds a CMake/NDK path to a project that currently has **no** `externalNativeBuild` **[S]**. |
| `EdgeSnapCornerRefiner`, `DocQuadPostprocessor`, `QuadPlausibility` | **yes** | pure Java over `Bitmap`/float arrays, no Android-API exoticism **[S]**; porting to Kotlin over Atieh's `Gray` is mechanical. |
| `Enhance.java` / `BlackWhite.java` | yes | plain `int[]` ARGB loops **[S]** — but see the "Sheet" provenance question. |
| `GlyphlessFont` + `PdfTextLayer` | **yes** | pure Java, writes its own PDF objects **[S]**; Atieh's `Exporter` would keep `PdfDocument` for the visible layer and add the invisible one, or move to `PdfWriter`. |
| SLANet / PP-Structure | **no** | 488-step autoregressive decode + Paddle postprocessing; no ONNX/C++ pre-post support upstream **[S]**. |
| RapidTable / wired_table_rec | no (Python) | would have to be re-exported and re-implemented in Kotlin **[U]**. |
| uvdoc-onnx weights | **yes in principle** | 214 KB ONNX, ORT-compatible by construction **[D]**; untested on our captures **[U]**. |
| ketab-ocr weights | probably yes, **unverified** | ONNX, 5.6 M params; cannot be fetched from this sandbox **[U]**. |
| OpenCV 4.13 static (trudido) | possible, heavy | 65 MB of static libs in their repo, GPL wrapper **[S]**. |

Memory: Atieh's `CaptureBudget` already lowers the decode width when the heap cannot carry it, and the
rectified page is capped at `MAX_WARP_LONG_EDGE = 3200` **[S]**. A 13.3 MB fp32 model adds ~14 MB of
resident weights and a single 256×256 activation stack (a few MB) — the same order as the 2.5 MB digit
model plus buffers that already ship. **No measurement of peak RSS was made in this round**; §8 makes
it a gate rather than an assumption.

---

## 8. Benchmark methodology (reproducible, uses what the repository already has)

Everything below runs on the fixtures that already exist: `app/src/test/resources/bench/*.pgm`
(generated by `tools/bench/prepare_images.py` from `samples/`), `forms/form_reference.pgm`, the
`samples/` JPEGs, and `tools/training/evaluate.py` against `eval/results.json`.

### 8.1 Metrics and how each is computed

| metric | definition | fixture set | gate |
|---|---|---|---|
| page-corner error | mean \|corner − ground truth\| / image diagonal, failures = 100 % (the definition MakeACopy uses, so the two are comparable) | hand-labelled corners on the 6 photos + 4 scans | new model must beat the current ladder's value on ≥ 5 of 6 photos |
| corner IoU / crop sanity | quad IoU vs labelled paper polygon; **must not be the printed table** | same | IoU ≥ 0.90 on the two real captures; the sofa must no longer return the table |
| table boundary | row/column counts vs labelled counts | 4 scans + 2 photos | never below today's 38/11 on اسکن ۱ |
| row & column accuracy | correct count and 1-px-level offset of each rule | same | ≥ today, no new row-shift |
| cell assignment | share of cells whose row/column index equals the label | `MergedCellExtractionTest` fixtures + labelled set | must not regress |
| digit exactness | exact string equality per numeric cell | 329 labelled cells from `docs/ACCURACY.md` | ≥ 87.8 % exact / 92.9 % per digit |
| CER / WER for Persian text | Levenshtein over normalised text (`PersianText.normalize`), vocabulary-free | **to be labelled** — 284-cell text set from the «مبدا/مقصد» columns | reported, no gate until a baseline exists |
| time | wall clock per stage, the way `SCANNER-BENCHMARK.md` reports it (and it says timing noise is ±160 ms) | same | ≤ +20 % on the still pipeline |
| peak memory | `Debug.getMemoryInfo`/`Runtime.totalMemory` high-water per capture | 2992² photo | no OOM at 2600 px ceiling |
| APK size | artifact bytes from CI | — | ≤ +16 MB (one 13.3 MB fp32 model, quantized later) |

### 8.2 Test cases that must be in the set

white paper on white/bright background (the sofa capture) · hard shadows and uneven light (the
wooden-floor capture) · tilted and perspective-distorted (the 825×1030 sofa capture and the 2992² photo) · broken/faint rules
(the app-processing screenshot) · high-resolution camera input (2992²) · last column at the image edge
(اسکن ۴) · table touching the border (the screenshot, `photo_capture.pgm`). The existing bench set
already covers eight of these; the labelled text set is the only genuinely new data this plan needs.

### 8.3 What was actually executed in this round

* **Nothing was run against the candidate repositories.** No model was downloaded, converted, or
  evaluated. No C++ was compiled. No Python inference was performed for TableStructureRec, SLANet,
  uvdoc-onnx or ketab-ocr.
* What *was* done: shallow clones, source reading, file trees via the GitHub API, license reads, and
  inspection of the shipped DocQuadNet layer list (which is text, not inference).
* Atieh's own numbers quoted here come from the repository's committed CI evidence
  (`RELEASE-VERIFICATION.md`, `eval/SCANNER-BENCHMARK.md`, run `48763753305`) and `docs/ACCURACY.md`.

Every claim about a candidate model's *quality* is therefore **[D]** or **[U]** — deliberately. The
roadmap's stage 0 exists to convert exactly those into **[M]** before anyone touches `app/src`.

---

## 9. Integration risks

1. **Two inference runtimes.** Adding ncnn means ORT + tesseract + ncnn in one APK and three native
   build paths. Recommendation: stay on ORT; take DocQuadNet's **ONNX** export, not its ncnn one.
2. **The corner model was trained on other people's paper.** UVDoc/SmartDoc/CORD are receipts,
   letters and crumpled paper. A Persian ruled form photographed on a wooden floor is *in
   distribution* for "document on a textured background" but **not** for "document full of printed
   rules". Their own `EdgeSnapCornerRefiner` comment says forms snap to their frame line without the
   line-pair rule — the model has the same weakness. Expect the *table* to be a strong attractor and
   budget the edge-snap + pair-rule work accordingly.
3. **Row shifting (F2) is a geometry bug, not a detection bug.** No open-source component replaces
   `FormGridDetector`; a better page quad will *change* the numbers and can hide or expose it. Fix F2
   on the current pipeline first, then add the model, so the two effects stay separable.
4. **A learned corner model can be worse on scans.** It has no notion of "this is already a page";
   Atieh's vetoes (`area 6–80 %`, margin, page border) exist because of exactly that failure, and they
   are measured. Whatever replaces the locator must keep the vetoes as a separate, testable layer.
5. **Weights provenance.** DTD's "research purposes" note and the unattributed "Sheet" port are the
   two licence questions that must be answered *in writing* before shipping a derivative build.
6. **Do not touch `TARGET_LONG_EDGE`/`CAPTURE_WORKING_WIDTH` during this work.** They are the
   difference between 29/38 and 0/38 dates (F4); a model change tested against moved thresholds
   measures nothing.
7. **The preview path is separate** (`DocumentAnalyzer`). A model that only runs on the still would
   leave the live box disagreeing with the capture; either accept that explicitly or budget the
   preview cost (256×256 at ~30 fps is not free on a mid-range phone — unmeasured).

---

## 10. Recommended architecture for Atieh

Keep the skeleton; replace one stage and add one stage. Concretely:

**Keep unchanged**
* `ScanPipeline` budget constants, `ImageLoader`, `ScanQuality`, `CaptureBudget`.
* `Perspective` (rectify + Zhang–He aspect + A4 snap) — measured, tested, no donor beats it.
* `FormGridDetector` + `TableGeometry` + `TableStructure`: this **is** the form-understanding engine
  and nothing in the open-source set does wired Persian tables better (the learned alternatives are
  either not ONNX-able or not trained on this form).
* `DateSkeleton`, `CellPreparer`, `CellReaders`, `OcrEngine` interfaces (`LineReader`), the training
  screens, `Exporter` formats, the 546-test suite.
* Every veto in `LatticeLocator`/`PageLocator` — they are the reason the scans stay uncropped.

**Replace (stage 2)**
* The *first* stage of the page ladder on **camera captures only**: `DocumentDetector`'s guesswork
  becomes `DocQuadNet-256 (ONNX, ORT) → DocQuadPostprocessor (5×5 quadratic + mask-PCA + penalty
  choice) → EdgeSnapCornerRefiner with the line-pair rule`. Gallery imports keep the current ladder
  first, because a scan has no paper edge and the model has never seen one.

**Add (stage 3)**
* The invisible text layer: `GlyphlessFont` + `PdfTextLayer` semantics ported to Kotlin, so exported
  PDFs are searchable in Persian. Independent of every model, zero accuracy risk, visible to users.

**Experiment, then decide (stage 4/5)**
* Persian text: benchmark PP-OCRv5 (shipped) vs Tesseract `fas` vs ketab-ocr behind the existing
  `LineReader`; keep the winner. No swap without ≥ 200 labelled cells.
* Dewarping: uvdoc-onnx (214 KB) only if the labelled corner set shows curvature error on the
  wooden-floor capture; otherwise skip — our paper sits flat.

**Do not adopt**
* ncnn, OpenCV, ML Kit, PaddleOCR's Python pipeline, SLANet, GPL or unlicensed code, and any second
  digit/text model "because it is newer".

Impact, clearly separated:

| item | kind | number |
|---|---|---|
| DocQuadNet-256 ONNX fp32 | **measured file size** | 13 275 472 B **[S]** |
| same, int8 quantised | **estimate** (not done) | ~3.3–3.5 MB, quality unmeasured |
| code added (postprocessor + refiner + letterbox, Kotlin) | **measured** in the donor | ~1 113 + 616 + ~250 Java lines **[S]** |
| extra runtime | — | none (ORT already shipped) |
| APK after stage 2 | estimate | 38.4 MB + ~13.3 MB ≈ 51.7 MB before minify, or ~41.7 MB if quantised |
| latency | **estimate** | one 256×256 forward pass per capture; their Pixel-7a note says 2 threads is the fastest setting **[D]**; unmeasured here |
| stage 3 searchable PDF | measured in donor | `GlyphlessFont` "a few hundred bytes" instead of a 12.6 MB Noto **[S]** |

---

## 11. Prioritised roadmap

Full detail, dependencies and acceptance criteria: **`docs/INTEGRATION_ROADMAP.md`**. Ranking below is
by (1) accuracy potential, (2) proven source quality, (3) Android fit, (4) offline fit, (5) Persian
form suitability, (6) maintenance/licence risk.

| rank | action | why it ranks here |
|---|---|---|
| 1 | **Line-pair rule in the corner/edge logic** (reimplement `LINE_PAIR_*` semantics over `Gray`) | directly fixes F1 (form frame vs paper edge); ~40 lines; no licence question if reimplemented from the published description; no model |
| 2 | **DocQuadNet-256 via ONNX + ORT**, behind the existing `PageLocator` ladder, camera-only | highest accuracy potential of anything found; Apache-2.0 code and weights; fits the shipped runtime; retrainable from in-repo training code on *our* captures |
| 3 | **Searchable Persian PDF** (glyphless font + invisible layer) | certain user value, zero accuracy risk, ~500 lines, Apache-2.0 |
| 4 | **Persian text benchmark** (PP-OCRv5 vs Tesseract vs ketab-ocr) | converts F3 from "unknown" to a number; may be a one-file swap |
| 5 | **uvdoc-onnx dewarp experiment** | 214 KB, MIT; only if curvature is measurable on our captures |
| 6 | Row-shift root cause (F2) | not an open-source question at all; must be fixed on our own pipeline |

---

## 12. Components that should NOT be reused

| component | why not |
|---|---|
| any file from `aylar23/document-scanner` | **no license** — all rights reserved; default copyright forbids copying |
| anything from `trudido-scanner` (`scanner.cpp`, its CMake, its vendored OpenCV) | **GPL-3.0** — would relicense the whole app |
| OpenCV 4.13 static libs | 65 MB in-tree for an app that already does all of this in Kotlin |
| ncnn runtime & `libmakeacopy_ncnn.so` | not needed: the same model runs on the ORT already in the APK; adds an NDK build |
| SLANet / PP-StructureV3 table pipeline | 488-step autoregressive decode, no ONNX/C++ pre-post support upstream, trained on PubTabNet HTML tables, and it predicts a structure we already know |
| RapidTable / wired_table_rec / lineless_table_rec **code** | Python runtimes; weights not inspected; only their TEDS table is useful |
| ML Kit / any Play-Services OCR | Latin-only for our purposes and a cloud-ish dependency model; the app is deliberately INTERNET-free |
| LibreScan code | Flutter; corner logic is weaker than what Atieh ships |
| `Enhance.java` **as copied code** | "Ported from Sheet's core.image.Enhance" and Sheet is not in their `OPEN-SOURCE-LICENSES.md`; reimplement the described algorithm (block paper lift) instead of copying |
| `reza1615/PersianOcr`, `prp-e/persian_ocr_project` | ancient / GPL respectively |
| A second digit model | the shipped CRNN already measures 87.8 % exact on the real form; nothing found beats it on digits |

---

## 13. Direct links and commits inspected

| repository | link | commit inspected |
|---|---|---|
| MakeACopy | https://github.com/egdels/MakeACopy | `76fb11245b4ae985cad762e285de0934eb2269b8` |
| LibreScan | https://github.com/shubhambansal500/librescan | `e58b0d8cafd783cb901e7a9852b20d11d392f37e` |
| document-scanner | https://github.com/aylar23/document-scanner | `c2b62e1db4ba3259696bdf012e1fa95dfa3f1039` |
| trudido-scanner | https://github.com/dominikmuellr/trudido-scanner | `d31dad2480e0033dac0f38b1893a7f12d84becaf` |
| PaddleOCR | https://github.com/PaddlePaddle/PaddleOCR | `5cf92330404ea5860077b488557bdce2268e980e` |
| TableStructureRec | https://github.com/RapidAI/TableStructureRec | `f79a85dbcbc0c14a5b5a14491a51d0855334d859` |
| uvdoc-onnx | https://github.com/klopstack/uvdoc-onnx | `aabe49561f0db56840e77b710e69a594f9f75df1` |
| ketab-ocr | https://github.com/iw4p/ketab-ocr | `f1fc8b7cec32812b8043e60f9ea1ac6485f401ef` |
| OSS-DocumentScanner | https://github.com/ossappscollective/OSS-DocumentScanner | `b086c48713620061e25a7eef8edd94f72c16a8ff` |
| UVDoc (upstream) | https://github.com/tanguymagne/UVDoc | MIT, `pushed 2024-07-28` (API) |

**Limitations of this inspection, stated plainly**

* HuggingFace was not reachable from this sandbox, so ketab-ocr's weights and model card (and with
  them the licence of the weights and their real size) are **[U]**.
* No candidate model was executed. All quality figures are theirs.
* I did not run any of the donors' test suites, so their **[T]** marks mean "a test exists and I read
  it", not "it passes today".
* `librescan`, `document-scanner` and `trudido` were read selectively (corner detection, enhancement,
  build files, licensing) — not line by line.
