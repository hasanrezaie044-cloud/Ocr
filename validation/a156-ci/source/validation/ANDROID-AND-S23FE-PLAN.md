# Android runtime and Galaxy S23 FE protocol — NOT EXECUTED

## Ownership and isolation prerequisites

Use only the separately authorized private repository and disposable runner/device.
Never push this package into the public Ocr repository. Fixed Arena branch is not
changed. No release tasks, signing secrets, artifacts uploads, or publishing tokens.
Keep original user data/device backups outside the test environment; never migrate
an active user DB. Candidate package is ir.atieh.formocr.safetycandidate. Verify
that package before every install/test. APKs stay private and are not distributed.

## Reproducible build handoff

Unzip the standalone private-source ZIP; verify every member against
PRIVATE-SOURCE-SHA256.json. It contains the exact A145 app sources (no recognition
changes), a manual-only workflow and validation scripts, not production workflows.
An authorized owner can initialize this content in an EMPTY PRIVATE repository.
Set its default branch to the imported branch; confirm only the manual workflow
exists. Do not reuse a repository with publishing hooks. Do not send credentials
through chat. Dispatch with instrumentation=false first. The private-repository
job guard intentionally skips on a public destination.

Record repository/ref/commit, run ID/attempt, workflow SHA, tool versions, SDK
source.properties, Gradle configuration output, all task outcomes, tests XML/counts,
console logs and APK SHA256 (without uploading APK). Use `gh run view <run> --repo
<private-repo> --log` to retrieve exact logs after completion. A build failure must
remain FAIL, not be replaced by parser/stub results. Verify logs against recorded
hash manifest. Unit success alone is not instrumentation success.

## Actual Android instrumentation

Compile and run all three safety suites on an authorized ARM64 device via the
explicit `safety-isolated` runner. Existing suites cover fresh Room persistence,
intentional blank after reopen, immutable guards, evidence import idempotence,
malformed import, source-derived migration fixtures and captured raw text.
They DO NOT cover every requirement below. Collect exact counts and failures;
verify fixture versions1–9 really open via Room10 and validate KSP-generated schema.
Qualify v1 inferred and other source-derived fixtures; also test authentic copied
DBs when authorized. No migration on an original database.

## Runtime case ledger (each requires actual result and evidence)

A. Persistence: UUID-owned file DB; capture Persian date/raw whitespace/null score,
close process, reopen; compare exact raw UTF8/confidence bits/run/engine/crop IDs.
Distinguish native raw from field/final proposals. Force sink failure; no accepted
record publication. Verify synchronous thread context cleanup and cancellation.
B. Review: inspect raw vs suggestion, uncertainty/reasons; manually correct Persian
text/digits/date, explicitly blank a field, reopen, review again, process restart;
assert full ordered history, no rewritten original evidence, unresolved acceptance
refused and reviewed values persisted. Visually inspect RTL, mixed digits, long
strings, scrolling and accessibility at two font scales.
C. Full ZIP restoration: Android BackupArchive + JSON + Room + filesystem, not host
stand-ins. Verify known-good target DB/file hashes; malformed manifest, traversal,
duplicate entries, missing pages, truncated ZIP, oversized expansion, disk-full,
cancellation; interrupt at staged-input, validation, journal, each install, before/
during/after Room commit, recovery, rollback. For each interruption reopen app,
check prior records/files untouched, commit marker agrees with all references,
recover twice, rollback eligible rows, then edit/review a row and verify rollback
refuses. Do not describe force-stop as a full power-loss proof. Archive originals.
D. Every export entry point: CSV, XLSX, table PDF, searchable PDF, hOCR, image-session
PDF and both evidence/full backups. Exercise unresolved draft, partial review,
fully accepted, explicit blank, reopened stale acceptance, dates, Persian text,
leading zeros, row-number corrections. Compare canonical values across outputs.
Render Android PDFs and extract their text separately; visually inspect every
page's draft label, RTL and clipping. Image-only PDFs must say SOURCE IMAGES ONLY;
never treat them as accepted OCR. Round-trip backup; evidence must survive and
imported approval remain quarantined. Test share/storage picker cancellation.
E. Installation/migration: verify package/signature/APK hash and launch; coexistence
with production; fresh install and controlled candidate upgrade, not production
upgrade. Preserve prior test installation before upgrade. Scanner permissions,
rotate/background/restart, scan/import image/PDF, edit, export, backup, restore and
rollback. Record model SHA256, device build/security patch/OneUI/Android version.

## OCR regression protocol (no optimization)

Run A140 reference and A145 candidate on the same authorized held-out source bytes
and settings on the SAME device/toolchain; preserve both results, exact inputs and
model hashes. Do not reuse the exposed five forms as independent accuracy proof.
Separate handwritten Persian, printed Persian, printed Latin. Compare each engine
native output/confidence before fusion, field proposals, full table geometry
(rows/columns/cell boxes), dates original/normalized, hours, kilometer extraction,
all fields/rows/whole records. Include genuine blank dates where GT exists.
Report every mismatch/lost-correct record, not just aggregate means. Missing GT is
unscorable and counted; crops/recaptures/exports are not independent documents.
Track exact match and native score/geometry tolerances declared BEFORE execution;
no new tolerance or threshold tuning after results. Measure latency, storage and
cancellation overhead separately from recognition parity. Investigate mismatches
without altering model/algorithm/preprocessing under this validation task.

## Physical Galaxy S23 FE

Record model identifier and physical-device attestation by operator; generic ARM64
instrumentation is NOT S23 FE proof. Obtain owner consent and copied disposable
inputs. Execute A–E plus warm/cold scans, low-storage/background lifecycle and
physical camera captures. Store test ledger with case ID, expected/actual,
PASS/FAIL/BLOCKED/NOT TESTED, APK/model/input hashes and evidence filenames. No
physical transport exists in current workspace: entire S23 FE gate BLOCKED.

Acceptance requires a real successful Android build first, then explicitly scoped
runtime results; any uncovered case remains NOT TESTED/BLOCKED. No automatic
promotion, release or distribution follows validation.
