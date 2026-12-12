# The multi-agent development system

This document describes what was added to the OCR repository, what is genuinely
activated on GitHub, what is not, and how the workflow keeps running when every
optional service is unavailable.

It is written to be checkable: every "activated" claim names the file that
produces it and the run or command that proves it.

---

## 1. What the system is

Two layers, deliberately separate:

| Layer | What it is | Needs |
|---|---|---|
| **Instructions** | `.github/agents/`, `.github/instructions/`, `.github/prompts/`, `AGENTS.md`, `.github/copilot-instructions.md` | nothing — they are files a model reads |
| **Execution** | `tools/agents/` — a coordinator and six checks, standard-library Python | `python3` only |

The instruction layer tells a capable model *how* to behave. The execution layer
produces evidence *whether or not* any capable model is available. That split is
what makes the fallback policy real rather than rhetorical: when Copilot or
CodeQL is unavailable, `tools/agents` still analyses, tests, reviews and reports
the invariants.

## 2. The agents

| # | Agent | Instruction | Executable check | Blocking |
|---|---|---|---|---|
| 0 | Coordinator | `.github/agents/coordinator.md` | `tools/agents/orchestrator.py` | — |
| 1 | Code Analyst | `.github/agents/code-analyst.md` | `checks/analyst.py` | yes |
| 2 | OCR Specialist | `.github/agents/ocr-specialist.md` | `checks/ocr_specialist.py` | yes |
| 3 | UI/UX Designer | `.github/agents/ui-ux-designer.md` | `checks/ui_designer.py` | yes (errors only) |
| 4 | Android Developer | `.github/agents/android-developer.md` | — (implements; the checks judge) | — |
| 5 | QA & Testing | `.github/agents/qa-testing.md` | `checks/qa.py` | yes |
| 6 | Independent Reviewer | `.github/agents/code-reviewer.md` | `checks/security_reviewer.py` | yes |
| 7 | Build & Release | `.github/agents/build-release.md` | `checks/build_release.py` | yes (errors only) |

What each executable check actually inspects:

- **analyst** — `TODO/FIXME` markers, files past 900 lines, exact shared code
  blocks between files, duplicate dependency coordinates at different versions,
  the identity invariants (`applicationId`, arm64-only, minify, no `INTERNET`).
- **ocr-specialist** — model presence and size plus a sha256 prefix (so a silent
  swap is visible), any cloud endpoint in Kotlin, the trainer's normaliser against
  the shared fixture the Kotlin unit test also consumes, Persian and Arabic-Indic
  digit coverage in `PersianText.kt`, ZWNJ handling, explicit LTR overrides, and
  whether a measured `eval/results.json` exists at all.
- **ui-ux-designer** — opaque hard-coded colours outside `ui/theme/` (translucent
  scrims excluded on purpose), controls below the 48 dp touch floor, `IconButton`s
  with a null `contentDescription`, Latin-only labels in Persian screens, and how
  many screens consume the token set.
- **qa-testing** — runs the agent self-tests and the fast training tests; runs the
  Kotlin unit suite when a JDK exists, otherwise reports it as deferred to CI with
  the reason.
- **code-reviewer** — credential patterns (with an explicit allow-list for the
  documented CI placeholder), `INTERNET`, `allowBackup`, exported components
  without a permission, minify/debuggable, JitPack scoping, missing ProGuard keeps.
- **build-release** — `compileSdk`/`minSdk`/`targetSdk`/AGP/Kotlin/JVM against the
  tested values, the signing contract, the CI assertions that must not be weakened,
  and the artifact evidence in the checkout.

## 3. GitHub tooling — actual activation status

Verified on `hasanrezaie044-cloud/Ocr` (**public**) with the credentials available
to this workspace, after the change was merged to `main` (`9a3962f`). "Active"
means a run on `main` succeeded; "owner action" names exactly what only the
repository owner can do.

| Tool | Status | Evidence / what is missing |
|---|---|---|
| **CodeQL** | **Active** — default branch, PRs, weekly cron, manual dispatch | `.github/workflows/codeql.yml`, `java-kotlin`, `security-and-quality`, manual Gradle build for extraction. Green on `main` (run 48961130175), on the pull request (run 48960727351) and on the verification branch (run 48958632411). Free because the repository is public. Alerts are read in *Security → Code scanning*; the REST endpoint needs a token with `security-events: read`, which this one is not. |
| **Dependency review** | **Active, with the licence half blocked** | The offline gate (`dependency delta`) passes on the pull request (run 48960727491). `dependency-review-action` itself reports *"Dependency review is not supported on this repository. Please ensure that Dependency graph is enabled"* — the dependency graph is off, and the settings API answers 403. It therefore runs as a non-blocking informational job, and its licence check resumes by itself when the owner enables the graph. |
| **Dependabot version updates** | **Active** — file is on `main` | `.github/dependabot.yml` merged in `9a3962f`: Gradle (grouped into Compose / AndroidX / OCR runtimes / build tools) and GitHub Actions, weekly on Monday, AGP·Kotlin·KSP·OCR-runtime majors ignored on purpose. Dependabot only reads this file from the default branch, so the next scheduled run is the first one that can open PRs; nothing was hand-created to fake it. |
| **Dependabot alerts** | **Disabled — owner action** | The API answers plainly: *"Dependabot alerts are disabled for this repository."* Enabling is *Settings → Code security → Dependabot alerts*. The offline `code-analyst` agent still reports duplicate coordinates and version conflicts on every push. |
| **Secret scanning** | **Platform-managed, not queryable here** | Public repositories get GitHub secret scanning without a file to commit; the settings API returns 403 for this token. **Fallback: the `code-reviewer` agent scans every tracked text file for key patterns on every push** (and the allow-list for the documented CI placeholder is explicit). |
| **Copilot code review** | **Not activated — needs a Copilot subscription** | `gh api repos/…/copilot` → 404, settings endpoints → 403. The instructions it would use are prepared (`.github/copilot-instructions.md`, `.github/agents/*`), so the project rules apply the moment the owner enables it in *Settings → Copilot → Code review*. **Fallback: the `code-reviewer` agent reviews every change.** |
| **Branch protection / rulesets** | **Not applied — 403 for this token** | `GET repos/…/rulesets` → `[]`; creating one is refused. Recommended for the owner: on `main`, require a pull request and the checks `Build, test, package`, `Run specialised agents`, `Analyze (Kotlin/Java)`, `Dependency delta (offline)`; block force-push. |
| **GitHub Actions** | **Active** | `.github/workflows/android.yml` (build of record: unit tests, signed APK, scanner benchmark, training and layout gates, evaluation) and `.github/workflows/agents.yml` (offline agent pipeline, standard-library Python, no secrets). Green on `main` in the same merge. |
| **Agent skills / subagents** | **Configured as files** | `.github/prompts/*.prompt.md` (reusable tasks), `.github/agents/*.md` (custom agents), `.github/instructions/*.instructions.md` (path-scoped rules), `AGENTS.md` (entry point). Any capable model reads them; Copilot consumes them where the plan allows. |

None of these is a dependency of the build or of the offline pipeline.

## 3a. Verified runs (evidence, not intent)

| Run | Workflow | Commit | Result |
|---|---|---|---|
| 48961130183 | Android CI on `main` — tests, release APK, benchmark, training gates, evaluation | `9a3962f` | success, `app-release-apk` = 22,316,678 bytes |
| 48961130175 | CodeQL on `main` | `9a3962f` | success |
| 48961130180 | Agent workflow on `main` | `9a3962f` | success |
| 48960727491 | Dependency review on the pull request | `ab36571` | success (offline gate) |
| 48960727440 | Android CI on the pull request | `ab36571` | success |
| 48960727351 | CodeQL on the pull request | `ab36571` | success |
| 48960727316 | Agent workflow on the pull request | `ab36571` | success |
| 48958632411 | CodeQL verification run on the feature branch | `edaa53d` | success |
| 48959309371 / 48959309388 | Agent workflow / Android CI on `7bc885d` | `7bc885d` | success / success |

Running the pipeline is what found its own defects, and each fix carries a test:

- the QA agent shelled out to `python3` instead of the interpreter that owned the
  packages, so a green local run became a red CI run (`b9a33c8`);
- it then invoked Gradle on a runner with no generated benchmark inputs and
  reported a missing CI artifact as a test failure (`7bc885d`);
- `dependency-review-action` failed on a disabled repository setting rather than
  on the change, which produced the offline delta gate (`7cc949a`, `2aee496`).

## 4. Fallback architecture

```
task
 └─ coordinator                      (always: a model, or a human following AGENTS.md)
     ├─ try specialised agent  ──► result, performed_by = that agent
     └─ unavailable / error / rate-limited / over quota
          └─ coordinator takes over ──► tools/agents check, performed_by = main-agent
                                        (reduced scope, stated in the report)
```

Concretely, in `tools/agents/orchestrator.py` each stage is a `Stage` with a
`probe`. If the probe fails (no `pytest`, no `java`, no `pytest`+`java` at all,
an exception in the check, a timeout), the stage runs its `fallback` — a
dependency-free subset — and is recorded with `status=fallback` and
`performed_by="main-agent (coordinator)"`. The report prints both fields, so a
reader can always tell who did the work.

Rules that follow from this:

- Never retry a quota or billing failure; take over immediately.
- Never stop the pipeline because an optional service is down.
- Never claim an external service performed work it did not.
- Remaining quota is **not** assumed to be queryable. Exhaustion is detected from
  an actual provider response (HTTP 429/402/403, a "no quota" message, a timeout),
  and the fallback path handles it the same way as any other unavailability.

## 5. Workflow, testing and build procedures

For a substantial change:

```bash
python3 tools/agents/orchestrator.py            # analyst, OCR, UI, QA, review, build invariants
python3 -m unittest discover -s tools/agents/tests -t .   # the agent system's own tests
./gradlew --no-daemon testDebugUnitTest testReleaseUnitTest   # needs JDK + Android SDK
./gradlew --no-daemon assembleRelease
```

CI (`.github/workflows/android.yml`) remains the build of record: unit tests,
signed release APK, `apksigner` verification, scanner benchmark, training gates,
layout-model gate and the reference evaluation. The agent workflow runs beside it
and never replaces it.

Reports: `agents/reports/latest.md` (human) and `agents/reports/run-<utc>.json`
(machine). CI publishes both as the `agent-report` artifact and as the job summary.

## 6. Known limitations

- **No JVM in this workspace.** Kotlin compilation and APK production happen only
  in CI; the local agent run reports those stages as deferred, never as passed.
- **Copilot code review and repository settings cannot be enabled with the token
  available here** (403/404). Those need the repository owner in the GitHub UI.
- **Dependabot activates only from the default branch.** Until `dependabot.yml`
  is on `main`, no bot PRs will be opened.
- **CodeQL alerts are not readable from here** either — `code-scanning` endpoints
  are 403 for this token. The workflow uploads SARIF; reading the alerts needs the
  UI or a token with `security-events: read`.
- **Device-only behaviour stays device-only.** Camera autofocus, font shaping with
  Shabnam, and gesture feel are not verifiable in a headless environment; the
  agents say so instead of pretending.
- **The agents are static analysers, not language models.** They catch the class
  of problems that can be stated mechanically. Judgement calls (is this the right
  design?) still need the instruction layer — a model or a human reading
  `.github/agents/*.md`.

## 7. Adding an agent

1. Write `.github/agents/<id>.md` with front-matter (`name`, `description`,
   `tools`) and the responsibilities, method, output format and fallback.
2. Implement `tools/agents/checks/<id>.py` returning a `StageResult` from
   `agentlib`, with findings that carry a file, a line and a code.
3. Register it in `orchestrator.build_stages()` in pipeline order.
4. Add a self-test under `tools/agents/tests/` — a check that cannot fail is not a
   check; the tests assert both directions (clean tree passes, injected defect
   fails).
5. Add a row to §2 and to `AGENTS.md`.
