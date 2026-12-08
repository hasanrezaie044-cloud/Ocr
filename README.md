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

The APK is unsigned unless `RELEASE_KEYSTORE_BASE64`, `RELEASE_KEYSTORE_PASSWORD`,
`RELEASE_KEY_ALIAS` and `RELEASE_KEY_PASSWORD` are set; CI says which it produced
and never echoes a secret.

## Layout

```
app/src/main/kotlin/ir/atieh/formocr/
  pipeline/   grid detection, cell extraction, the digit model, Persian text
  data/       Room entities, DAO, backup
  export/     XLSX, CSV, PDF writers
  ui/         Compose screens (home, camera, import, review, settings)
app/src/main/assets/    digits_crnn.onnx, tessdata/fas.traineddata
tools/training/         the offline training/evaluation mirror (see docs/EVALUATION.md)
samples/                the four reference scans
```

## Documentation

* [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) — how a photograph becomes a row
* [docs/ACCURACY.md](docs/ACCURACY.md) — what was measured, on what, and why some
  columns are worse
* [docs/EVALUATION.md](docs/EVALUATION.md) — reproducing the figures, and the
  offline training mirror

## Licence and privacy

The form content in `samples/` is the operator's own paperwork. Nothing leaves
the device; there is no analytics, no crash reporting and no network code path.
