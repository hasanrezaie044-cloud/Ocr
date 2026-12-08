# Ocr — offline reader for the Atieh Taavon Sepahan work form

An Android application that photographs the printed *کارکرد / ساعت کار* work form
used by **شرکت آتیه تعاون سپاهان** and turns it into a spreadsheet, entirely on the
device. The app has no `INTERNET` permission: the camera, the OCR models and the
export all live in the app.

| | |
|---|---|
| Form | 11 columns × 33 rows, Persian (RTL), printed rulings |
| Digits | hand-written Persian numerals, CRNN + CTC, 653 k parameters |
| Text | مبداء / مقصد only, Tesseract `fas` + a closed vocabulary |
| Output | XLSX, CSV, PDF, and a per-value confidence for review |
| Network | **none** — enforced by the absence of the permission, and checked in CI |
| Install | [Release `latest`](https://github.com/hasanrezaie044-cloud/Ocr/releases/latest) — one signed APK, arm64, ~29 MB |

---

## Installing on a phone

Open the [Release page](https://github.com/hasanrezaie044-cloud/Ocr/releases/latest)
and tap the `.apk`. Nothing needs a GitHub login. The file is signed with the
standard Android debug key, which is enough for Android to install it, and the
first install asks you to allow "install unknown apps" for the browser.

```bash
adb install -r formocr-<sha>.apk
```

`assembleRelease` alone produces an **unsigned** APK, and Android refuses those
with a plain "app not installed". That is why the published file is built from
the `sideload` variant: release code (R8 and resource shrinking) signed with the
debug key, so it installs without a keystore secret.

arm64 only. Every 64-bit Android phone is arm64; the x86_64 slice existed for
emulators and cost 25 MB of the download.

---

## Accuracy — read this before the number

**332 hand-verified numeric cells** across the four supplied reference scans,
measured by running the shipped model through the shipped geometry:

| column | cells | exact string | per digit |
|---|---:|---:|---:|
| کیلومتر (km) | 104 | **97.1 %** | 98.8 % |
| ساعات (hours) | 46 | **100 %** | 100 % |
| سری (serial) | 71 | 71.8 % | 87.0 % |
| ردیف (rownum) | 104 | 54.8 % | 64.6 % |
| عوارض بزرگراه (highway) | 7 | 28.6 % | 83.9 % |
| **all numeric** | **332** | **77.4 %** | **87.0 %** |

### What those figures do and do not mean

* **The dataset is four photographs, and two of them are the same page.**
  C and D are two shots of one document, so this is really *three* sessions.
  The numbers describe these scans; they are not a claim about other forms,
  other pens or other cameras.
* **They are the shipped path.** `tools/training/evaluate.py` uses the same
  ONNX file that is in the APK and the same cell geometry `CellExtractor.kt`
  implements, so the figures describe the product rather than a side
  experiment. CI re-runs it on every push.
* **The weak columns are known and structural.** `rownum` is the smallest cell
  on the sheet, where a thick stroke fills most of the box. `highway` amounts
  are eight digits with leading zeros, which CTC can collapse (`15000000` reads
  as `50000`). Neither is hidden behind an average.
* **Text columns are not in the table.** مبداء/مقصد are read by Tesseract against
  a closed vocabulary of six route names, which is a different problem with a
  different failure mode; see [docs/ACCURACY.md](docs/ACCURACY.md).

Run it yourself:

```bash
pip install numpy opencv-python-headless onnxruntime
python tools/training/evaluate.py --samples samples \
    --model app/src/main/assets/models/digits_crnn.onnx --out eval/results.json
```

---

## Building

CI builds, tests and packages on every push (`.github/workflows/android.yml`)
and publishes a release APK artifact. Locally you need JDK 17 and the Android
SDK 35:

```bash
./gradlew testDebugUnitTest assembleRelease
```

`assembleRelease` is unsigned unless `RELEASE_KEYSTORE_PATH`,
`RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS` and `RELEASE_KEY_PASSWORD` are
set. The installable build is `assembleSideload`, which always uses the standard
debug key and needs no secret.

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
