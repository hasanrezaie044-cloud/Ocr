# 1.20.27 (versionCode93) — experimental date witness test build

This is an isolated patch on the exact delivered92 source, NOT a replacement of the inherited dirty working tree. Reconstruction follows the existing85→92 delivery patches in the new `ocr-date-witness-release.yml` workflow, then applies this patch and verifies all changed-file SHA256 values in manifest.json. Only a signed test artifact is requested; no GitHub Release or default-branch merge.

Changes: closed-set2/3 HOG/SVM date witness; deterministic exact-rational Otsu; guarded geometric retries; multi-scale date-group observations; reviewed-only single-uncertain-slot group correction with calendar validation; date-group Tesseract calls synchronized and settings restored. Existing digitCRNN asset, text model, traineddata, hours/km parsers remain unchanged. Model is tiny research-derived, not calibrated: outputs remain flagged for review.

Measured host evidence (inspected development data, not blind accuracy):
- 40/40 user-reference target dates correct.
- 71/71 dates from two other forms correct against inherited manual references, including four baseline errors now corrected. No target training, but gate selection used inspected controls and some control glyphs trained the SVM.
- Linear-resize group mode used for the final Android-portable candidate; target40 and other-form71 both correct on the host. Final linear group mode also tested on333 perturbations:328correct/5blank/0wrong, no formerly-correct output lost.
- Earlier Lanczos group prototype333 perturbations:328correct/5blank/0wrong, no formerly-correct output lost. These are correlated derivatives, not333 new independent forms.
- OpenCV Java/Android x86_64 emulator parity for127 fixtures succeeded in run52347933150; NOT arm64 physical phone validation. Production main adapter shares the tested implementation; CI additionally compiles the full app's Android tests.

Build/testing scope: new7 group policy tests and8 geometric assertions in1JUnit test, existing release regression tests, full release compile/signature verification and Android-test compilation. Native full-date Tesseract behavior and hours/km40-row outputs still need physical-phone evidence. A successful build is NOT proof all dates on arbitrary forms are fixed. Do not claim40/40 on the phone before testing the produced APK.

No known numeric response errors remain on the111 original development dates; five blanks in a derived earlier perturbation experiment remain a robustness limitation, and independent real-form coverage remains outstanding. This is a REVIEW-REQUIRED TEST BUILD, not a final all-issues-resolved release.

## Completed build verification

CI52349274979 succeeded at dafe68ae6af6a145aa5727c52468ff98695c8418:683 release JVM tests,0 failures/errors/skips; full app Android instrumentation compiled; signed release APK verified. Package ir.atieh.formocr, versionCode93, versionName1.20.27;73,345,311 bytes; SHA256 d63618c0d5e50c11624d3e435831349b0879a3d77e52ed3919e3f888c6c1745d. Certificate1b31533605d80feddd13d5a72c9436342d82fa9d2ca0e336bedaa44f849c8594 matches delivered92. APK artifact18072951815, evidence18071244220. No GitHub Release published, no physical phone or end-to-end hours/km rerun. Exact evidence in verification.json. Sandbox artifact download is network-restricted; use the GitHub Actions artifact link.
