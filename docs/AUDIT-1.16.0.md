# Audit — 1.16.0

A focused audit, not a twelve-phase sweep of every file. It records what was
inspected, what was found, what was fixed in this version, and what is left with
a named owner (the repository owner, or a device). Findings are ordered by what
they cost if left alone.

## SEC-1 — CRITICAL — the release keystore and its password are in the repository

`keystore/formocr-release.p12` is committed, and `app/build.gradle.kts` falls back
to the literal password `formocr2026` when `RELEASE_KEYSTORE_PASSWORD` is absent.

Consequence: anyone who can read this repository can build an APK signed with the
certificate installed phones already trust, and publish it as an update.

Why it is not fixed by deleting the key: Android refuses to install an update
signed by a different certificate. Removing or rotating the *key* would strand
every installed copy (uninstall required). Rotating only the *password* keeps the
certificate and therefore keeps updates working:

```bash
keytool -importkeystore -srckeystore keystore/formocr-release.p12 -srcstoretype PKCS12 \
        -destkeystore formocr-release.p12 -deststoretype PKCS12 \
        -srcstorepass formocr2026 -deststorepass "<new>" 
```

then add `RELEASE_KEYSTORE_PASSWORD` / `RELEASE_KEY_ALIAS` as repository secrets,
commit the re-encrypted file, and delete the literal default. This needs the
repository owner (secrets), so 1.16.0 does what it can: the build now emits a
`::warning::` annotation whenever it signs with the built-in password, so the risk
appears in every CI log instead of sitting quietly in the build file.

## BLK-1 — was: a dataset zip was installed as an ONNX model (fixed 1.15.0)

`IllegalStateException: No .onnx file found in package` when importing an exported
dataset. Fixed by content sniffing in both lanes (`DatasetPackage.sniff`) and a
refusal that names the lane. Tests: `DatasetPackageTest`.

## BLK-2 — was: every model update was refused (fixed 1.15.0)

`Entry.problems()` read `size` inside `buildList {}` — the list's own size, zero —
so `size <= 0` was true for every catalogue entry and `ModelUpdater.check()`
refused everything. One word of scoping; found by `ModelIndexTest`.

## BLK-3 — was: exported datasets could not be read back (fixed 1.15.0)

The exporter wrote pretty-printed objects into `samples.jsonl` while both readers
split on newlines, so every 1.14 export read as empty. Fixed with
`Json.writeCompact` + `Json.parseMany` (and the same in `dataset.py`), keeping the
old shape loadable.

## BLK-4 — was: the scanner reported its own sentence as the diagnosis (fixed 1.16.0)

1.15.0 threw `IllegalStateException("scanner cancelled or aborted (code …)")` for
every non-OK result and then classified that sentence as `UNKNOWN`, so the device
log named the app rather than the fault. Fixed in `MlKitScanner.kt`: an abort that
arrives inside 1.5 s is `SCANNER_ABORTED`, a later cancel is the user's decision,
a launch while the activity is not RESUMED is `SCANNER_NOT_READY`, and a
re-entrancy guard stops the second tap from producing a phantom failure. See
`docs/SCANNER.md` §11.

## MAJ-1 — no instrumentation tests exist

There is no `androidTest` source set and no emulator in CI. Camera capture, the
scanner activity, Room migrations and Compose interaction are therefore covered
only by JVM tests (pure logic) and by the APK build. Every claim about the camera
or the scanner in the reports says so.

## MAJ-2 — table detection needs printed rules

`FormGridDetector` measures printed horizontal and vertical rules. A form with no
rules, or a photograph where they are lost to shadow, falls back to the layout
scorer and then to a uniform grid. The workspace therefore offers three free
regions as a first-class mode rather than as an apology — and never fabricates a
grid and calls it detected.

## MAJ-3 — recognition accuracy on real handwriting is unmeasured

The digit CRNN in the APK is the one trained earlier; the held-out numbers in
`docs/ACCURACY.md` come from the reference scans, not from handwriting. No number
in the 1.16.0 report claims otherwise. The workspace is the instrument that will
produce that data: each correction keeps the prediction, so accuracy becomes
measurable (`prediction == text` is a hit) as soon as real corrections exist.

## MAJ-4 — the training chain has never run end to end

`ocr-train.yml` and `ocr-model-publish.yml` are schema-valid but unreachable from
a side branch, because GitHub resolves `workflow_dispatch` file names against the
default branch. Documented in `docs/TRAINING.md` §9.6.

## MIN-1 — deprecated APIs

`Icons.Filled.ArrowBack/ArrowForward/List`, `Divider`, `setTargetResolution`,
`LocalLifecycleOwner`. Cosmetic; the replacements are mechanical.

## MIN-2 — `TrainingDao` grew three nullable columns

Migration 5 → 6 is additive (`ALTER TABLE … ADD COLUMN`), nullable, and covered by
the entity's defaults, so 1.15.0 rows keep their meaning. There is no instrumented
migration test to prove it on a device (MAJ-1).

## What was verified, not assumed

- Unit tests, JVM: `DatasetPackageTest`, `ModelIndexTest`, `MlKitScannerTest`,
  `DatasetBuilderTest` and the rest of the suite — green.
- The training tools, Python: `tools/training` fast suite — green.
- The APK builds, is signed, and its certificate is printed by CI.
- Anything about a camera, a scanner activity or a physical phone: **not run**.
