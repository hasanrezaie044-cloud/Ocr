# Agent run report

- When: `2026-12-12 09:36:25Z`
- Ref: `arena/759ac913-ocr` @ `565b80d`
- Python 3.11.2, CI: `false`
- Totals: 0 error, 9 warn, 22 info across 6 agents (1 fallback, 0 unavailable)

| # | Agent | Responsibility | Status | Performed by | E | W | I |
|---|---|---|---|---|---|---|---|
| 1 | `code-analyst` | structure, duplication, dependencies, identity invariants | ⚠️ warn | code-analyst | 0 | 6 | 2 |
| 2 | `ocr-specialist` | Persian/digit rules, shipped models, offline guarantee, measured accuracy | ✅ pass | ocr-specialist | 0 | 0 | 5 |
| 3 | `ui-ux-designer` | RTL, tokens, touch targets, icon labels, untranslated text | ⚠️ warn | ui-ux-designer | 0 | 2 | 9 |
| 4 | `qa-testing` | unit tests, training tests, agent self-tests | ↩️ fallback | main-agent (coordinator) | 0 | 1 | 1 |
| 5 | `code-reviewer` | secrets, exported components, release hardening, dependency sourcing | ✅ pass | code-reviewer | 0 | 0 | 2 |
| 6 | `build-release` | toolchain, signing, CI gates, artifact evidence | ✅ pass | build-release | 0 | 0 | 3 |

## `code-analyst` — warn

- 83 Kotlin sources scanned
- static analysis only; no compilation

- **warn** `ANALYST-LARGE-FILE`: 1129 lines; consider splitting screen, state and drawing code — `app/src/main/kotlin/ir/atieh/formocr/pipeline/DocumentDetector.kt`
- **warn** `ANALYST-LARGE-FILE`: 1096 lines; consider splitting screen, state and drawing code — `app/src/main/kotlin/ir/atieh/formocr/pipeline/ImageOps.kt`
- **warn** `ANALYST-LARGE-FILE`: 1027 lines; consider splitting screen, state and drawing code — `app/src/main/kotlin/ir/atieh/formocr/pipeline/OcrEngine.kt`
- **warn** `ANALYST-LARGE-FILE`: 1113 lines; consider splitting screen, state and drawing code — `app/src/main/kotlin/ir/atieh/formocr/ui/CameraScreen.kt`
- **warn** `ANALYST-LARGE-FILE`: 952 lines; consider splitting screen, state and drawing code — `app/src/main/kotlin/ir/atieh/formocr/ui/ReviewScreen.kt`
- **warn** `ANALYST-LARGE-FILE`: 947 lines; consider splitting screen, state and drawing code — `app/src/main/kotlin/ir/atieh/formocr/ui/TrainingScreens.kt`
- _… 2 more informational finding(s) in the JSON report_

## `ocr-specialist` — pass

- no accuracy is claimed here; only artifacts that already exist are reported
- device-level recognition (camera -> text) still requires the CI evaluation job

- **info** `OCR-ACCURACY`: measured artifact present (keys: caveats, dataset, digit_exact, model, numeric_cells, numeric_exact, per_column, per_form) — `eval/results.json`
- **info** `OCR-ASSET`: digits_crnn.onnx: 2564959 bytes, sha256:89fc433f7fb09bd1 — `app/src/main/assets/models/digits_crnn.onnx`
- **info** `OCR-ASSET`: paddle_arabic_ppocrv5.onnx: 8026578 bytes, sha256:6d406e284ce53d45 — `app/src/main/assets/models/paddle_arabic_ppocrv5.onnx`
- **info** `OCR-ASSET`: fas.traineddata: 431500 bytes, sha256:db1c0a91208aff00 — `app/src/main/assets/tessdata/fas.traineddata`
- **info** `OCR-NORMALISER`: 12 shared cases agree between Python and the Kotlin fixture

## `ui-ux-designer` — warn

- visual review against design/ui-preview is still a human/agent judgement call

- **warn** `UI-SMALL-TARGET`: 18dp control near a clickable region (floor is 48dp) — `app/src/main/kotlin/ir/atieh/formocr/ui/TrainingScreens.kt`:468
- **warn** `UI-SMALL-TARGET`: 18dp control near a clickable region (floor is 48dp) — `app/src/main/kotlin/ir/atieh/formocr/ui/TrainingScreens.kt`:471
- _… 9 more informational finding(s) in the JSON report_

## `qa-testing` — fallback

- fallback reason: required tool or service is not available here
- static inventory only; no test was executed

- **warn** `QA-NOT-EXECUTED`: tests were not executed here (required tool or service is not available here); the CI `build` job is the runner of record
- _… 1 more informational finding(s) in the JSON report_

## `code-reviewer` — pass

- static review; a human still owns the final approval of a change

- **info** `SEC-EXPORTED`: exported by design: .MainActivity — `app/src/main/AndroidManifest.xml`
- **info** `SEC-EXPORTED`: exported by design: .ShareReceiverActivity — `app/src/main/AndroidManifest.xml`

## `build-release` — pass

- CI verification record present; no APK is kept in the tree (binaries are release artifacts)

- **info** `BUILD-EVIDENCE`: RELEASE-VERIFICATION.md present: # Release APK verification
- **info** `BUILD-SIGNING`: bundled distribution key present (3490 bytes); updates install in place
- **info** `BUILD-WRAPPER`: Gradle 8.9

