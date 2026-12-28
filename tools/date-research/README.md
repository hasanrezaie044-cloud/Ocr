# Date glyph portability research (not production OCR)

## Current checkpoint

- `kotlin/BinaryDateSvm.kt`: portable, validated numeric RBF inference; 105 identical-feature comparisons against Python pass, with max margin error 2.998e-15; 10 rejection cases pass.
- `kotlin/BinaryGlyphFrame.kt`: portable Otsu/bounding box/aspect/framing; native resize is injected. 10,367 host pixel-exact deterministic-reference cases pass (10,000 seeded random images plus real and edge cases).
- Reconstructed exact92 date pipeline host replays: target40 gives40correct/0blank/0wrong; other-form71 gives63/4/4;333 correlated perturbations give310/12/11. Kotlin framing/inference preserve all444 prior candidate date outputs. NOT independent accuracy estimates.
- The Android adapter and test now exist under `app/src/androidTest/kotlin/ir/atieh/formocr/research/`. `androidTest` alone includes these portable sources via its Gradle source set. The app's `main` source set and production OCR call sites are unchanged.
- Test-only frozen assets are under `app/src/androidTest/assets/date-research/`:127 cases (105 observed glyphs,1 synthetic tie regression,5 uniform images,16 two-level images), expected32x32 frames,324 HOG features, SVM margins, and numeric model. These are NOT deployed main assets. Closed-set predictions on arbitrary inputs have no recognition meaning.

## Native Android gate — x86_64 PASS; physical arm64 PENDING

The adapter explicitly sets OpenCV4.10 HOG parameters:32x32 window,16x16 blocks,8x8 stride/cells,9bins, derivative1, sigma-1, L2Hys0.2, gammaCorrection=false,64levels, unsigned gradient. It uses `INTER_LINEAR` resize, releases per-call Mats, and retains input bytes.

**Update:** isolated Android harness run52347933150 successfully built and executed all127 fixture cases on an API35 x86_64 emulator in GitHub Actions. The sandbox itself has no SDK; CI removed that build blocker. This is real Android binding/native validation, but NOT a physical arm64 phone test. Version93 full-app instrumentation also compiled and683 JVM tests passed in signed-release run52349274979. See delivery/ocr-1.20.27/verification.json. Original research source is isolated; version93 production candidate changes are delivered as a reviewed patch on exact92, not broad working-tree edits.

On a configured Android SDK/JDK17 workstation with an arm64 device connected (the app packages arm64 only):

```sh
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=ir.atieh.formocr.research.BinaryDateOpenCvParityTest
```

This installs the separate local debug/test packages; it is not a release or production feature enablement. The test must report127 cases passing: exact frame bytes, HOG absolute tolerance1e-4, margin tolerance1e-4, identical class and experimental0.15 margin-gate decisions, no input mutation, and correct blank rejection. A failure must be investigated rather than relaxing thresholds to preserve scores. The existing CI build does not by itself prove instrumentation execution.

## Host asset checks

Dependencies currently live in the existing `.cache/date93/deps` research environment (OpenCV4.10.0.84, numpy, Pillow). From repository root:

```sh
PYTHONPATH=.cache/date93/deps python tools/date-research/check_android_fixtures.py
PYTHONPATH=.cache/date93/deps python tools/date-research/check_frame_parity.py
```

The first validates frozen asset hashes/format and reference values; the second requires the Kotlin parity jar compiled as described in the persisted research report. Neither executes Android. Fixture export scripts require the existing inspected glyph cache, are not trainers and do not select thresholds. Regeneration must preserve/review manifest hashes and127 case count.

## Before any production integration

The127-case native Android x86_64 gate has passed. A subsequent reviewed group witness corrected the four other-form baseline errors in host replays (target40/40 and other forms71/71); final linear group-mode perturbations328correct5blank0wrong. Independent labelled forms, arm64 native/full-date phone validation, hours/km end-to-end regression and latency evidence remain outstanding. A signed experimental93 build is available; it is not an all-issues-resolved release. Classifier has only39 inherited-labelled training glyphs from two forms; target excluded from training but used for development; model and gate are uncalibrated. Geometric retry and gate were selected on inspected controls. Do not claim an all-forms fix or ship as default based on these results.

## Otsu reproducibility correction

Extended fuzzing found a native tie difference at seeded random case7229 (13x5 pixels): host OpenCV4.10 IPP threshold139, non-IPP135. The previous portable floating implementation selected135 and therefore did NOT match every native backend. Earlier326-case comparisons were limited evidence, not universal parity.

Current Kotlin and Python research references use exact rational score comparisons and the earliest threshold for exact ties. Kotlin uses bounded-input BigInteger arithmetic to avoid overflow; Python uses arbitrary-precision integers. Native Otsu is no longer the reference. Resize and HOG still use native OpenCV, with their Android parity gate PENDING. The synthetic fixture is frozen in `otsu-regression.json` and the Android test assets (127 total).

Rechecked: all105 original real-glyph HOG vectors remain bit-identical, no model retraining, and all444 complete-date host outputs remain unchanged. This is a deterministic preprocessing fix, not new evidence of general OCR accuracy. Run extended host checks with:

```sh
PYTHONPATH=.cache/date93/deps python tools/date-research/check_frame_parity.py --random-cases 10000 --exhaustive-ties
```
