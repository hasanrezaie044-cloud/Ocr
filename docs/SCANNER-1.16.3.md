# Scanner capabilities added in 1.16.3 (code 26)

The scanner already had live detection (`DocumentDetector`), quad tracking with
smoothed agreement, perspective correction (`Perspective`), manual corner
editing (`CropScreen`), enhancement (`Enhancer`), CameraX capture and PDF export
(`ScanPdf`). 1.16.3 adds the four things the audit listed as missing.

## 1. Auto capture — `pipeline/AutoCapture.kt`

A pure decision engine (no Android types), fed one sample per analysed frame:

| rule | measurement | on failure |
| --- | --- | --- |
| document present | 8 corner floats | `NO_DOCUMENT` |
| not moving | mean corner move / quad diagonal ≤ 2.0 %, area change ≤ 12 % | `MOVING`, streak reset |
| sharp | Laplacian variance ≥ 55 on the 640x480 frame | `BLURRY` |
| exposure | mean grey 55..238, dark share ≤ 55 % | `TOO_DARK` / `TOO_BRIGHT` |
| stable over time | 5 consecutive good frames, then a 900 ms countdown | `COUNTDOWN` with the remaining time |
| one shot per approach | 2.5 s cooldown after firing | `COOLDOWN` |
| camera stalled | frame gap > 500 ms resets the streak | streak restarts |

One frame can never fire it: the first frame is the reference, and the streak
starts at the second. The shutter button and the engine call **the same**
`shoot` lambda, so auto capture cannot take a different (e.g. low-resolution)
path from a finger.

## 2. Flash and lens — `ui/CameraScreen.kt`

* flash is three states: off / auto (capture flash only) / torch (light while
  framing); `ImageCapture.flashMode` and `enableTorch` are both set, each guarded;
* front/back switch re-binds the use cases (`DisposableEffect(rebindTick, lensBack)`),
  asks `hasCamera` on every bind and stays on the rear lens when there is no
  front one, logging it;
* the detection overlay is untouched by a switch: it comes from the analyser,
  not from the bound use cases.

## 3. Paper size — `pipeline/PaperSize.kt`

A0..A6 are the same shape (1:√2), so a single uncalibrated frame can only name
the **family**. `PaperSize.estimate(ratio)` returns every size that fits,
`needsChoice = true`, and a confidence based on the ratio deviation; a real
length (`measuredLongMm`) is the only path that returns one size
(`needsChoice = false`). `quadRatio` measures the *sides*, not the bounding box,
because the bounding box of an angled page overestimates by up to 40 %.

## 4. Tests

`AutoCaptureTest` (8) and `PaperSizeTest` (10) cover: single frame never fires,
5 frames + countdown fire exactly once, movement resets, missing corners, blur,
dark/bright, stall reset, off/on reset; and A-family ambiguity, Letter, Legal,
business card, receipt, custom, millimetre resolution, manual selector, side-based
ratio. The 38-row golden tests (`GoldenTableRecoveryTest`, `ReferenceFormTest`,
`RealCaptureBenchmarkTest`) still run in the same build.

## Not done in this release

* **Multi-page session** (Phase 4): the capture → crop → review flow is a
  single-page navigation contract, and restructuring it blind — no device, no
  instrumentation tests in this repo — would put the working path at risk. It
  needs its own release with a real device in hand.
* Nothing here is device-tested: the engine, the ratio classifier and the
  session-free paths are covered by JVM tests; the flash/lens buttons compile
  and follow CameraX's documented API, but "the front camera switches on a
  Galaxy S23 FE" is not something a CI build can state.
