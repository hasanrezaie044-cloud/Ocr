# Ocr — offline reader for the Atieh Taavon Sepahan work form

An Android application that photographs the printed *کارکرد / ساعت کار* work form
used by **شرکت آتیه تعاون سپاهان** and turns it into a spreadsheet, entirely on the
device. The app has no `INTERNET` permission: the camera, the OCR models and the
export all live in the app.

| | |
|---|---|
| Form | 11 columns × 33 rows, Persian (RTL), printed rulings;
generic ruled tables (positional columns) also work |
| Digits | printed Persian numerals, CRNN + CTC, 653 k parameters |
| Text | مبداء / مقصد only, Tesseract `fas` + a closed vocabulary |
| Output | XLSX, CSV, PDF, and a per-value confidence for review |
| Network | **none** — enforced by the absence of the permission, and checked in CI |
| Install | [Release `latest`](https://github.com/hasanrezaie044-cloud/Ocr/releases/latest) — one signed APK, arm64, ~29 MB |

---

## How the work gets done

Development follows a multi-agent workflow — code analysis, OCR specialisation,
UI/UX, implementation, QA, independent review and build verification — described
in [`AGENTS.md`](AGENTS.md) and [`docs/AGENT-SYSTEM.md`](docs/AGENT-SYSTEM.md).
The agents exist twice: as instructions a model reads (`.github/agents/`,
`.github/instructions/`, `.github/prompts/`) and as executable checks that need
nothing but `python3`:

```bash
python3 tools/agents/orchestrator.py          # analyse, review, report
python3 -m unittest discover -s tools/agents/tests -t .
```

`CodeQL`, `Dependabot`, dependency review and the offline agent pipeline run in
GitHub Actions. Copilot code review is optional: when it is unavailable, the
independent reviewer agent performs the review, and the report says so.

## Installing on a phone

Open the [Release page](https://github.com/hasanrezaie044-cloud/Ocr/releases/latest)
and tap the `.apk`. Nothing needs a GitHub login. The file is signed with the
standard Android debug key, which is enough for Android to install it, and the
first install asks you to allow "install unknown apps" for the browser.

```bash
adb install -r formocr-<sha>.apk
```

`assembleRelease` used to produce an **unsigned** APK, and Android refuses those
with a plain "app not installed". The release build now **falls back to the
debug keystore** when no `RELEASE_*` secrets are configured, so the release APK
is always installable; CI verifies it with `apksigner verify --print-certs`
either way and prints which key signed it. With the four `RELEASE_*` secrets set,
the release APK is signed with your distribution key instead.

arm64 only. Every 64-bit Android phone is arm64; the x86_64 slice existed for
emulators and cost 25 MB of the download.

---

## Accuracy — read this before the number

**329 hand-verified numeric cells** across four captures of one physical
printed form, measured by running the shipped model through the shipped
geometry (border-rule stripping and clip-aware crop widening included; CI
reproduces these numbers). The printed «ردیف» column is derived from the row's
position — the form numbers its rows 1..N — and is reported separately
(142/142), not recognised:

| column | cells | exact string | positional digit accuracy | digit edit rate |
|---|---:|---:|---:|---:|
| کیلومتر (km) | 142 | **97.9 %** | 99.2 % | 0.8 % |
| ساعات (hours) | 64 | **100 %** | 100 % | 0.0 % |
| سری (serial) | 109 | 70.6 % | 85.8 % | 10.4 % |
| عوارض بزرگراه (highway) | 14 | 71.4 % | 93.8 % | 4.5 % |
| ردیف (rownum, derived) | 142 | by construction | — | — |
| **total recognised** | **329** | **88.1 %** | **93.1 %** | **5.1 %** |

The previous greedy decoder scored **289/329 (87.8%)**; prefix beam decoding
scores **290/329 (88.1%)** on this same-document set. This is a small
within-document improvement, not evidence of general accuracy. The digit edit
rate uses Levenshtein edits, so insertions and deletions are counted; positional
digit accuracy is retained separately for comparison with older reports.

*Sample E is the same page photographed again through CamScanner; image-quality
failures that used to zero out the serial column (4/38 exact) now read 22/38,
and the blind "widen every cell" alternative that fixes E but breaks sample A
was rejected — the widen happens only when a non-trivial ink mass sits on a
crop edge (see `EDGE_PAD` in `tools/training/evaluate.py`, mirrored by
`CellExtractor.kt`).*

### What those figures do and do not mean

* **Only one labeled physical document is available.** A, C, D and E are the
  same page shot with different cameras and scanning apps; capture B has no
  verified numeric ground truth. No independent form is available to establish
  generalization.
  The numbers describe these scans; they are not a claim about other forms or
  other print styles or cameras.
* **They are the shipped path.** `tools/training/evaluate.py` uses the same
  ONNX file that is in the APK and the same cell geometry `CellExtractor.kt`
  implements, so the figures describe the product rather than a side
  experiment. CI re-runs it on every push.
* **The weak columns are known and structural.** `highway` amounts are eight
  digits with repeated zeros, which CTC can collapse (`15000000` has been read
  as `50000`). Prefix beam decoding helps some sequences but does not restore a
  leading digit unsupported by the model. `serial` has printed Persian digits
  with residual confusions among visually similar classes. Neither is hidden
  behind an average.
  `rownum` is not recognised at all — it is assigned from row position.
* **Text columns are not in the table.** مبداء/مقصد are read by Tesseract against
  a closed vocabulary of six route names, which is a different problem with a
  different failure mode; see [docs/ACCURACY.md](docs/ACCURACY.md).

Run it yourself:

```bash
pip install numpy opencv-python-headless onnxruntime
python tools/training/evaluate.py --samples samples \
    --model app/src/main/assets/models/digits_crnn.onnx --decoder beam \
    --out eval/results.json
```

---

## Building

CI builds, tests and packages on every push (`.github/workflows/android.yml`)
and publishes a release APK artifact. Locally you need JDK 17 and the Android
SDK 35:

```bash
./gradlew testDebugUnitTest testReleaseUnitTest assembleRelease
```

`assembleRelease` is signed with the standard debug key unless
`RELEASE_KEYSTORE_PATH`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS` and
`RELEASE_KEY_PASSWORD` are set, in which case the release keystore is used.
There is no sideload or debug build anymore — the release APK is the only
installable artifact CI produces (and the only one it publishes).

CI verifies every APK it publishes with `apksigner verify`, and fails if
`libtesseract.so`, `libleptonica.so` or `libonnxruntime.so` are absent for
arm64-v8a, or if any other ABI has crept in. That last check exists because a
build once shipped without a Tesseract library at all and stayed green.

## Layout

```
app/src/main/kotlin/ir/atieh/formocr/
  pipeline/   grid detection, cell extraction, the digit model, Persian text
              (TextEngine = Tesseract4Android, ImageLoader = images and PDFs)
  data/       Room entities, DAO, backup
  export/     XLSX, CSV, PDF writers
  ui/         Compose screens (home, camera, import, review, settings)
app/src/main/assets/    digits_crnn.onnx, tessdata/fas.traineddata
tools/training/         the offline training/evaluation mirror (see docs/EVALUATION.md)
samples/                the four reference scans
```

## Documentation

* [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) — how a photograph becomes a row
* [docs/CAMERA-AND-DETECTION.md](docs/CAMERA-AND-DETECTION.md) — the capture path,
  the three detection stages, the scan modes, and an explicit list of what was
  measured and what was not
* [docs/ACCURACY.md](docs/ACCURACY.md) — what was measured, on what, and why some
  columns are worse
* [docs/EVALUATION.md](docs/EVALUATION.md) — reproducing the figures, and the
  offline training mirror

## Licence and privacy

The form content in `samples/` is the operator's own paperwork. Nothing leaves
the device; there is no analytics, no crash reporting and no network code path.
