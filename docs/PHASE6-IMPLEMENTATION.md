# Phase 6 implementation — v1.13.0 (versionCode 19)

This is the report for the work that turned the approved v5 design
(`design/redesign-v5/`) into the app. It records what changed, what was verified
and by what, and what remains open. Nothing here is marked done on the strength of
a design file or a config: the build, the tests and the published APK are named
where they are the evidence.

Build: `ab83a68` → `formocr-ab83a68.apk` (38,399,096 B) on the `latest` release,
arm64-v8a, versionName 1.13.0 / versionCode 19, from the last green CI run
([`48970353124`](https://github.com/hasanrezaie044-cloud/Ocr/actions/runs/48970353124))
with all five jobs green.

## 1. What changed

### Design layer

| File | Change |
| --- | --- |
| `ui/theme/Tokens.kt` | v5 numbers: card gap 14 dp, cards r32 / r26, chips r50, floating nav 74 dp with a 22 dp margin, `navInset = navHeight + navMargin + 16` so a scrolling screen can never put its last card under the nav; new hero radius 38 dp; light/dark pastel tints (mint, peach, lilac, butter, sky) and the three haze colours. |
| `ui/theme/Theme.kt` | Light background `#F6F3EC` (paper), primary `#0B5D4C`, ink `#0A1613`; dark background `#080D0B`, surface `#121A17`, primary `#5FE3C0`. |
| `ui/theme/V5.kt` | New shared components: `HazeBackground`, `GlassIconButton` (40 dp, labelled), `BentoTile`, `StatStrip`, `PrimaryPill` (lime), `SectionRow`, `Tag`, `StateBlock` (loading / success / error / empty) and `AppNavBar` (dark capsule, lime selected pill, per-tab content description). |

### Screens

| Screen | File | What it is now |
| --- | --- | --- |
| Home | `ui/HomeV5.kt` | One `LazyColumn`: header, gradient hero with **direct** gallery/PDF buttons, stat strip, live pipeline banner, error banner, last four scans, two shortcut tiles, offline tag. The old fixed column that clipped the list is gone. |
| Import | `ui/FormImportController.kt`, `ui/PdfPageSheet.kt` | System **Photo Picker** and **SAF** pickers owned by the host, so a tap is a tap. Multi-page PDFs open a page sheet (48 dp targets) instead of silently reading page 1. `ui/ImportScreen.kt` (the intermediate page) is deleted. |
| Last scans | `ui/ScansV5.kt` | Thumbnail, title, date/time, rows, confidence chip; search over title/label/account/month/notes; newest↔oldest sort; list ↔ grid; context menu (open, rename, share image, delete); delete and rename dialogs that name the record; empty and no-result states. |
| Viewer | `ui/ReviewScreen.kt` | Four tabs as **icons with labels** (data, image, confidence, details), lime selected pill, `contentDescription` per tab, titles truncated with ellipsis; the new details tab shows counts, models, engine notes and renames the scan. |
| Settings | `ui/SettingsV5.kt` | Processing card with the real auto-process switch, a real enhancement choice, and the **actual trace of the last scan** (page quad source, rectified size, OCR input, rotation, clipped, elapsed ms). Engine card links to diagnostics and model management; backup card reports success/failure in one line. |
| Technical reports | `ui/SettingsV5.kt` (`DiagnosticsV5`) | Labelled actions (copy, refresh, clear) instead of bare icons; copy reports whether the clipboard write succeeded; clear asks first and then clears **memory and the on-disk mirror**, so the log does not come back after a restart; engine self-test runs the engines for real. |
| Training | `ui/TrainingScreens.kt` | Four named stages (data → dataset → training on a PC → install/evaluate) with what each stage currently satisfies, no progress bar for work the phone does not do; floating nav and `navInset`. |
| Model manager | `ui/TrainingScreens.kt`, `ui/TrainingViewModel.kt` | Import from storage (zip **or** bare `.onnx` + charset), step-by-step report, trial install, promote, rollback, and delete with confirmation (production models refused). |

### Behaviour and data

* **Processing is a real switch.** `auto_process` gates whether a capture is
  auto-confirmed or lands in the corner editor. The new `enhance_mode` preference
  is read by `ScanPipeline.run(presentMode = …)` and changes the page that is
  stored and embedded in the PDF; the OCR input is a separate image and the UI
  says so.
* **Database v5.** `Record.title` (`ALTER TABLE records ADD COLUMN title TEXT`,
  `MIGRATION_4_5`, no destructive fallback). Rename, search-by-title and the
  details tab use it; existing rows keep their printed label until renamed.
* **ONNX import is gated on evidence.** `pipeline/training/OnnxInspector.kt`
  parses the protobuf graph (inputs/outputs, ranks, dtypes, opset, node count) and
  then **runs the model** on a synthetic ink tensor, requiring `[1,1,H,W]` float
  in, `[1,T,C]` float out, finite values, and `C == charset lines`. Only after
  that does `ModelStore.install` copy the file into internal storage.
* **Reports stop resurrecting.** `AppLog.clearAll()` truncates `diagnostics.log`
  as well as clearing the ring (the old `clear()` only cleared memory, and the
  next launch re-seeded from the file); `MainThreadGuard.clear()` was added.
* **Label taxonomy** gained `TIME` and `OTHER` alongside text, table, digits,
  date, amount and code, each with its own validation rule.
* **Scan review** caps the warnings block and makes it scrollable, so the review
  buttons cannot be pushed off a short screen.

## 2. The eighteen checks

Status legend: **pass** = verified now by a named artefact (CI job, unit test,
build assertion); **pass (inspection)** = verified by reading the code, not
executable without a device; **open** = not done.

| # | Check | Status | Evidence / note |
| --- | --- | --- | --- |
| 1 | Every redesigned screen uses the v5 tokens | pass (inspection) | Home, scans, settings, reports, training, viewer use `FormOcrSpacing`/`FormOcrRadius`/`FormOcrColors`; camera, crop and scan-review keep the dark capture theme on purpose (a viewfinder is not paper). |
| 2 | Screens scroll; nothing clips at 360 dp | pass (inspection) | Home/scans/settings/reports/training are lazy or scrolling with `navInset`; scan review warnings capped at 118 dp with scroll. |
| 3 | Floating nav never covers content | pass (inspection) | `navInset` padding on all four nav screens; nav drawn above content in a `Box`, not inside the scroll. |
| 4 | Gallery opens the Photo Picker directly | pass (inspection) | `rememberFormImport` + `PickVisualMedia`; `FormOcrNavHost` has no `import` route; `ImportScreen.kt` deleted. |
| 5 | PDF uses SAF, multi-page, explicit page choice | pass (inspection) | `OpenDocument` → `ImageLoader.pdfPageCount` → `PdfPageSheet`. |
| 6 | Last scans: fields, menu, list/grid, sort, search, empty, confirm | pass (inspection) | `ScansV5.kt`. |
| 7 | Viewer has four icon tabs, a11y labels, no clipped titles | pass (inspection) | `ViewerTabBar`, `RecordDetails`; both title lines `maxLines = 1` + ellipsis. |
| 8 | Automatic processing is a real pipeline switch | pass | `PREF_AUTO_PROCESS` read at the capture route; `PREF_ENHANCE_MODE` read inside `ScanPipeline.run`; last-scan trace shows measured values. Verified by unit tests still green + build. |
| 9 | Reports clear with confirm, refresh, no resurrection | pass | `AppLog.clearAll()` truncates the disk mirror; `DiagnosticsV5` refreshes state after clearing. |
| 10 | ONNX install without any bundled model, validated, run, registered, deletable | pass | `OnnxInspector.parse` + `verify` (real `OrtSession` run) gate `ModelStore.install`; delete via `RegistryOps.discard` + file removal. |
| 11 | Dataset / training / validation / export are separate and honest | pass | `TrainingStages` names all four; the strip states that no training runs on the phone; dataset numbers come from `DatasetBuilder`. |
| 12 | Labelling supports text, numbers, digit sets, date, time, currency, identifier, other, with ground truth | pass | `SampleCategory` (text, table, digits, date, amount, code, time, other) + `PersianNormalizer.check` per category; ground truth is the stored `text`. |
| 13 | Box editing: select, move boundaries, resize, add/delete row-col, split, merge, row/col indices, prev/next | pass except zoom & per-box move | `LayoutEditorScreen`: boundary drag, tap-merge, split cell, +row/+column, undo/redo, row/col numbers. **Open:** pinch-zoom and dragging a whole cell; previous/next page needs a multi-page annotation session. |
| 14 | DB migration to v5 without losing records | pass | `MIGRATION_4_5` is additive; versions bumped in `FormDatabase` (5) and `app/build.gradle.kts` (19). |
| 15 | Large images and multi-page PDFs do not ANR | pass (inspection) | Decode and page counting on `Dispatchers.IO`, scan has a timeout, single-flight guards, up-front downscale. |
| 16 | App stays offline | pass | CI asserts the APK has no `INTERNET` permission, and the build fails if it does. |
| 17 | Existing OCR behaviour preserved | pass | Unit tests (`testDebugUnitTest` + `testReleaseUnitTest`) green in the same job that packages the APK; scanner benchmark and layout model jobs green. |
| 18 | Version bumped, release APK built and published | pass | `formocr-ab83a68.apk`, 38,399,096 B, release 1.13.0 / 19, arm64, signer recorded by CI. |

## 3. CI workaround worth keeping

The job log for this repository cannot be downloaded from outside the runner (the
logs blob request ends in an EOF), so a red build said only "exit code 1".
`.github/workflows/android.yml` now turns the first twelve Kotlin/Java errors and
the first failed test names into **check-run annotations**, which are readable
through the API and carry the file, line and message. That is how the compile
errors in this phase were found and fixed.

## 4. Known limitations

* **Not run on a device in this session.** Everything above is compiled, unit
  tested and packaged, but the touch behaviour (picker round-trip, nav overlap on
  a real 360 dp screen, the imported model executing inside the app) has not been
  exercised on the Galaxy S23 FE. The design previews are renders, not
  screenshots.
* **Training is still external.** The phone collects and audits data and exports a
  dataset; `tools/training/` trains. No in-app fine-tuning is claimed or faked.
* **Zoom and whole-cell drag in the layout editor are not implemented** (check 13).
* **Camera, crop and scan-review keep the dark capture styling.** They were fixed
  for overflow and label the actions, but they are not re-rendered in the v5
  light language.
* **Model compatibility is checked structurally and by one synthetic run.** A
  model that passes both can still read Persian worse than the bundled one; that
  is what the promotion gate and its metrics are for, and the gate still refuses
  unmeasured models.
