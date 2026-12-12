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

Verified on this repository (`hasanrezaie044-cloud/Ocr`, **public**) with the
credentials available to this workspace. "Configured" means the file is committed
and CI has run it; "requires action" names exactly what is missing.

| Tool | Status | Evidence / what is missing |
|---|---|---|
| **CodeQL** | **Configured, runs on GitHub** | `.github/workflows/codeql.yml` — `java-kotlin`, `security-and-quality`, manual Gradle build. Free because the repo is public. Findings land in *Security → Code scanning*. Triggered by hand (`workflow_dispatch`) as well as on `main`, PRs and a weekly cron. |
| **Copilot code review** | **Not activated — needs a Copilot subscription** | Enabling it is a repository setting, not a file: `gh api repos/…/copilot` returns 404 and the settings endpoints return 403 for this token. Instructions for it are nevertheless prepared (`.github/copilot-instructions.md`, `.github/agents/*`), so it adopts the project rules the moment the owner switches it on in *Settings → Copilot*. **Fallback: `code-reviewer` agent reviews every change.** |
| **Dependabot version updates** | **Configured; becomes active when `dependabot.yml` reaches the default branch (`main`)** | `.github/dependabot.yml` — Gradle (grouped: Compose, AndroidX, OCR runtimes, build tools) and GitHub Actions; AGP/Kotlin/KSP majors ignored on purpose. Dependabot only reads this file from the default branch, so it activates on merge. |
| **Dependabot alerts / vulnerability alerts** | **Not queryable with this token** | The repository settings API (`security_and_analysis`, `vulnerability-alerts`) returns 403 for the integration token. For a public repository GitHub enables the dependency graph and alerts by default; if the owner sees them off, *Settings → Code security* has the toggle. Nothing in the workflow depends on it. |
| **Dependency review** | **The official action is blocked on this repository; an offline gate replaces it and runs** | First real run (PR #9) failed with *"Dependency review is not supported on this repository"* because the **dependency graph** is disabled — a repository setting, and the settings API returns 403 here. `tools/agents/dependency_delta.py` therefore does the gating: it diffs the manifests between base and head and fails on a new runtime coordinate or a toolchain major bump. The official action still runs as a best-effort, non-blocking job, so the licence check resumes by itself once the owner enables the dependency graph. |
| **Secret scanning** | **Platform-managed; not configurable from here** | Public repositories get secret scanning from GitHub itself; there is no file to commit and the settings API is 403. **Fallback: the `code-reviewer` agent scans every tracked file for key patterns on every push.** |
| **Branch protection / rulesets** | **Not applied — the token cannot write repository settings** | `gh api repos/…/rulesets` → `[]`, and creating one returns 403. Recommended ruleset (owner action): require `Build, test, package` + `Run specialised agents` on `main`, require a PR, block force-push. |
| **GitHub Actions (build + agents)** | **Active** | `.github/workflows/android.yml` (build of record) and the new `.github/workflows/agents.yml` (offline agent pipeline, standard-library Python, no secrets). |
| **Agent skills / subagents** | **Configured as files** | `.github/prompts/*.prompt.md` (reusable tasks), `.github/agents/*.md` (custom agents), `.github/instructions/*.instructions.md` (path-scoped rules). Copilot consumes them where the plan allows; the same files are read by any other agent working in this repo. |

Nothing in this table is a hard dependency of the build or of the offline agent
pipeline.

## 3a. Verified runs (evidence, not intent)

All three workflows were executed on branch `arena/759ac913-ocr` before this
document was finished:

| Run | Workflow | Commit | Result |
|---|---|---|---|
| [48959309371](https://github.com/hasanrezaie044-cloud/Ocr/actions/runs/48959309371) | Agent workflow (offline, no secrets) | `7bc885d` | success |
| 48958632411 | CodeQL `java-kotlin` (manual Gradle build + SARIF upload) | `edaa53d` | success |
| [48959309388](https://github.com/hasanrezaie044-cloud/Ocr/actions/runs/48959309388) | Android CI (tests, release APK, benchmark, training gates) | `7bc885d` | success |

Two defects were found by running the pipeline rather than by writing it, and
both were fixed in the same branch:

- the QA agent ran `python3` instead of the interpreter that owned the packages,
  so a green local run became a red CI run (`b9a33c8`);
- the QA agent then invoked Gradle on a runner that has no generated benchmark
  inputs, and reported a missing CI artifact as a test failure (`7bc885d`).

That is the intended behaviour of the system: the agent found the problem, the
report named the stage, and the fix is a commit with a test.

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
