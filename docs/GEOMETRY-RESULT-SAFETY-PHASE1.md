# Geometry + Result Safety — Phase 1

Baseline: `f6cf977`, branch `arena/32144e4c-ocr`.
Earlier untracked design/audit deliverables are not part of this patch.

## Corrections

- `GeometryRunSnapshot`: immutable serialized geometry, exact dimensions/pixel SHA-256,
  deterministic geometry revision and preparation provenance. Access returns a fresh
  validated geometry; transformed/different frames cannot acquire confirmation.
  Every automatic result also captures an immutable output-geometry snapshot; its
  frame/revision is checked before storage and recorded in existing engine notes.
- `TableGeometry`: rejects non-finite line/quad/cell-confidence values, invalid source
  dimensions and malformed quad length. Existing v1 serialization remains unchanged.
- `TableGeometryStore`: optional backwards-compatible `exactFrame` metadata, preserved
  in export/import. Legacy and similar fingerprints are typed template candidates;
  only exact frame identity grants an executable snapshot.
- `TrainingViewModel`: newly confirmed annotations save exact frame identity.
- `OcrEngine`: exact confirmed geometry keeps the exact input frame: no redetection
  warp, deskew, expansion or orientation change before consumption. No width/height-only
  confirmed-geometry rescaling. Unbound geometry arguments are candidates, not authority.
  Outcome exposes preparation provenance, including caller assertion, successful
  engine rectification and failed engine rectification.
- `OcrRunOwnership`: unique run identities, batch-page advancement, invalidation,
  owner-only release and native-session lease retention until cancelled work unwinds.
- `AppState`: tracks OCR/preparation/import jobs, rethrows coroutine cancellation,
  checks run identity after work, guards UI publication and executes DAO persistence
  inside a cancellation-aware Room transaction with ownership checks before/after writes.
  Pending render/rotation changes cannot publish stale render results. Batch pages have
  separate run identities without opening the shared native-session lease between pages.

## Before / after

| Before | After |
|---|---|
| Similar fingerprint could grant confirmation | Similarity returns a template candidate only |
| Confirmed lines scaled onto a deskewed/rotated frame | Exact frame is preserved; mismatches use normal detection |
| Caller-owned geometry arrays | Snapshot stores independent serialized values |
| NaN could evade comparisons | Explicit finite validation |
| OCR launch not tracked by scanJob | OCR job is owned and cancellable |
| Abort immediately opened busy flag | Abort invalidates results; lease ends when work unwinds |
| Old finally could clear shared flag | Only current owner can release its lease |
| Broad error handling could consume cancellation | Cancellation propagates at orchestration boundaries |
| Record writes lacked explicit run checks | Ownership/activity checked within Room transaction |

Cancellation does not forcibly interrupt synchronous native inference. It prevents
publication and subsequent writes and retains the lease while that call returns.
A transaction already committed while the run was current is a completed operation;
cancellation is not a retroactive delete. Image files and Room are not one filesystem/
database transaction; an interrupted pre-commit JPEG write may leave an unreferenced
file. This slice does not claim a crash-safe cross-resource storage transaction.

## Tests

- `GeometryRunSafetyTest`: all three non-finite categories, snapshot isolation, changed
  pixels/rotation/dimensions, revision identity, exact valid lattice preservation with
  11 columns/3 headers/38 data rows, legacy serialization and exact backup metadata,
  candidate-versus-exact routing.
- `GeometryResultSnapshotTest`: all-run output identity, post-result mutation,
  deterministic map ordering and non-finite output rectangles.
- `OcrRunOwnershipTest`: unique identities, old-owner release, page identities,
  invalidation, cancellation propagation and late non-cancellable work rejection.
- `OcrRunTransactionTest` (instrumentation): unchanged Room v8 schema/DAO, cancellation
  rollback and preservation of pre-existing raw text/manual corrections.

Local verification:
- `git diff --check`: passed.
- Protected-file comparison against baseline: passed (models/assets, manifest, schema,
  DAO/entities, recognition wrappers, extraction, preprocessing, scanner SDK unchanged).
- Layout Python tests: 12 passed.
- Training Python tests: 41 passed; 4 slow tests skipped locally (torch unavailable).
- Agent suite: 25 passed, 1 failed: existing unrecorded `org.json:json:20240303`
  dependency decision. The same specific test fails on baseline source as well.
- No local Java/Android SDK toolchain: Android tests and APK build use existing CI.
- Initial CI `49506751804`: all five jobs passed; 1,062 tests, zero failures/errors,
  and signed Release APK produced. Counts are in CI-generated RELEASE-VERIFICATION.md.
  Instrumentation Kotlin compiled but did not execute. Final-source verification is
  recorded after the follow-up CI completes. Direct Azure artifact download failed
  with EOF; no claim is made of locally inspecting those HTML reports.

No device validation was performed. Instrumentation compilation is not execution.

## Scope preservation

No recognition/model files, thresholds, preprocessing policy, crop dimensions/insets,
physical-row logic, column/header policy, zero/date policy, camera implementation,
model-management architecture, Room schema, dependencies or permissions were changed.
No Phase 2 extraction/recognition changes were started.
