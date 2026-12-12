# Repository instructions (Copilot code review, coding agent, and any other assistant)

This repository is an **offline Persian OCR Android application** (`ir.atieh.formocr`,
"فرم‌خوان آتیه"). It photographs the Atieh Taavon Sepahan work form and turns it
into XLSX/CSV/PDF on the device. There is no network permission and there must
never be one.

## Non-negotiable invariants — refuse a change that breaks any of these

1. **Offline.** No `android.permission.INTERNET`, no cloud OCR endpoint, no
   telemetry. The APK is inspected in CI for this.
2. **Identity.** `applicationId = "ir.atieh.formocr"`, `versionCode`/`versionName`
   only move forward deliberately.
3. **Engines.** ONNX Runtime (CRNN digits + Paddle Arabic recogniser) and
   Tesseract4Android (`fas` traineddata) stay. Never replace a trained model or
   claim better accuracy without a measurement produced by CI.
4. **ABI.** `arm64-v8a` only. Adding an ABI doubles a 29 MB download.
5. **Persian RTL.** `LayoutDirection.Rtl` is set once in `MainActivity`; digits are
   laid out LTR *inside* their cell. Strings are Persian, numerals Persian.
6. **Data.** Room migrations must not be destructive; user records and form
   images are never dropped.

## Layout

- `app/src/main/kotlin/ir/atieh/formocr/pipeline/` — detection, segmentation, OCR,
  Persian normalisation (`PersianText.kt`), training mirrors. No Compose here.
- `app/src/main/kotlin/ir/atieh/formocr/ui/` — Compose screens; design tokens in
  `ui/theme/Tokens.kt`, palette in `ui/theme/Theme.kt`, components in
  `ui/theme/FormOcrComponents.kt`.
- `tools/training/`, `tools/layout/` — Python trainers, evaluation, gates.
- `docs/` — architecture, scanner, accuracy, agent system.
- `.github/workflows/android.yml` — the build of record (tests, signed APK,
  benchmark, training gates).

## House style

- Kotlin, no new dependency unless it is unavoidable and justified in the PR.
- Comments explain *why* (often what went wrong before), never *what*.
- Every screen must remain usable at 360 dp width with 48 dp touch targets.
- UI text is Persian; code, identifiers and comments are English.
- Never write `/*` inside a KDoc comment: Kotlin block comments nest.
- Tests are the evidence. "Looks fine" is not a result.

## Reviewing a change

Reject when: a feature is described but not implemented; a test was not run and no
reason is given; a build is claimed without an artifact or a CI run; a new cloud
call appears; a model file is swapped silently; the APK grows without explanation.

## The agent system

`.github/agents/` holds the specialised agents, `.github/instructions/` the
path-scoped rules, `.github/prompts/` the reusable tasks. The executable fallback
lives in `tools/agents/` and runs in CI with no external service
(`python3 tools/agents/orchestrator.py`). See `docs/AGENT-SYSTEM.md`.
