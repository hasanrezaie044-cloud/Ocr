# AGENTS.md — how work is done in this repository

This file is the entry point for **any** automated contributor (GitHub Copilot's
coding agent, Copilot code review, Claude, Codex, a local script or a human
following the same steps). It describes the multi-agent workflow of this OCR
project, the invariants that no agent may break, and the fallback that keeps the
workflow running with **no paid AI service at all**.

Full description: [`docs/AGENT-SYSTEM.md`](docs/AGENT-SYSTEM.md).

---

## The project, in one paragraph

`ir.atieh.formocr` ("فرم‌خوان آتیه") is an **offline** Android app that photographs
the Atieh Taavon Sepahan work form, detects the table, recognises Persian
handwriting and typography, and exports XLSX/CSV/PDF. ONNX Runtime runs two
models (a CRNN digit recogniser and a Paddle Arabic recogniser); Tesseract4Android
reads the two place columns. The app has **no `INTERNET` permission** — CI fails
the build if it ever does.

## The agents

| Agent | File | Owns |
|---|---|---|
| Coordinator | `.github/agents/coordinator.md` | sequencing, context, final report |
| Code Analyst | `.github/agents/code-analyst.md` | structure, duplication, dependencies, identity invariants |
| OCR Specialist | `.github/agents/ocr-specialist.md` | Persian forms, digits, models, measured accuracy |
| UI/UX Designer | `.github/agents/ui-ux-designer.md` | RTL, tokens, typography, accessibility, usable controls |
| Android Developer | `.github/agents/android-developer.md` | the implementation, in the existing idiom |
| QA & Testing | `.github/agents/qa-testing.md` | running the suites and reporting real results |
| Independent Reviewer | `.github/agents/code-reviewer.md` | security, correctness, regression, approval |
| Build & Release | `.github/agents/build-release.md` | Gradle/SDK, signing, APK contents, CI gates |

Path-scoped rules: `.github/instructions/*.instructions.md`.
Reusable tasks (agent skills): `.github/prompts/*.prompt.md`.

## Order of work for a substantial change

```
code-analyst → ocr-specialist (if recognition) → ui-ux-designer (if UI)
             → android-developer → qa-testing → code-reviewer → build-release
```

Activate only what the task needs. One writer per file at a time.

## Invariants (a change that breaks one is rejected, not discussed)

1. Offline. No `INTERNET`, no cloud OCR, no telemetry.
2. `applicationId = "ir.atieh.formocr"`; arm64-v8a only; minified release.
3. The shipped models and engines are not replaced without a measurement.
4. Room migrations are never destructive.
5. Persian RTL and Persian/Arabic-Indic/Latin digits keep working.
6. Camera → crop → review → export keeps working.
7. No success claim without a command that returned 0, an artifact, or a CI run id.

## The fallback that always works

```bash
python3 tools/agents/orchestrator.py                 # all agents, no build
python3 tools/agents/orchestrator.py --build         # also assembleRelease (needs JDK)
python3 -m unittest discover -s tools/agents/tests -t .
```

It is standard-library Python. It needs no API key, no subscription and no
network. CI runs it on every push (`.github/workflows/agents.yml`) and writes
`agents/reports/latest.md`, naming which agent performed each step — including
when the coordinator took over from an unavailable service.

If a hosted agent or service is missing, rate-limited, unsubscribed or broken:
**take over its responsibility and continue**. Never stop, never retry a quota
failure, never claim the service did the work.
