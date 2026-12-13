# Training — a Persian reader that learns from this form

This document describes the training system that ships with the app: what it
collects, how a model is trained, how it is measured, and — just as importantly —
what it does **not** do and where the numbers come from.

Everything below has been executed. Where a statement rests on a run, the run is
named; where something is unproven, it says so in the same sentence.

---

## 1. Why this shape

Three recognisers exist in the app, and only one of them could be trained here:

| engine | asset | can it be fine-tuned in this repo? |
|---|---|---|
| digit CRNN | `digits_crnn.onnx` (H=32, W=128, 11 classes) | yes — `tools/training/train_final.py` produced it |
| PP-OCRv5 Arabic rec | `paddle_arabic_ppocrv5.onnx` (48×320) | **no** — inference-only export; fine-tuning needs Paddle's training graph, hundreds of thousands of line images, and a Paddle→ONNX export round trip |
| Tesseract 5 Persian | `fas.traineddata` | no — LSTM fine-tuning needs the Tesseract training toolchain plus a large line corpus, and the shipped asset could not be regenerated here |

So the training centre targets a **new, small model it can actually train and
export itself**: a CRNN (5 convolution blocks → 2-layer BiLSTM → CTC) with two
instances, `text` at 48×320 and `digits` at 32×128. It is the same family as the
shipped digit model, exported with `torch.onnx.export(..., dynamo=False)` so the
app loads it with the ONNX Runtime it already ships.

Two instances, not one, because the user's requirement was explicit: improving
text must not silently damage digits. A promotion is per category and the gate
compares a candidate only against the baseline of the *same* category.

Approximate cost of the new model: **~2 MB** for `text`, less for `digits`,
which is the whole reason this was chosen over a Paddle fine-tune whose output
would have been 10–20 MB and whose training data does not exist.

### What "training" means here

Saving a picture and correcting a cell is **not** training. The chain is:

```
phone: sample collected (image crop + verified text)
  → export zip (manifest + samples.jsonl + PNGs, document-level split)
  → tools/training/train_text.py (real PyTorch run, real CTC loss)
  → model.onnx + charset.txt + model_card.json + evaluation.json
  → import into the app → trial mode → gate → promote (or reject)
  → OcrEngine uses the promoted model instead of the bundled one
```

Every arrow is implemented, and each one has a test that fails if it stops
working (§6).

---

## 2. Collecting samples on the phone

`TrainingViewModel` + `SampleStorage` write to `filesDir/training_samples`:

* `samples/<id>.png` — the cell crop exactly as the recogniser saw it
  (`GrayImage` → PNG, greyscale, no resampling);
* `samples.jsonl` — one JSON object per line: id, category, the text the engine
  produced, the text the human verified, the source document, the row/column.

A sample is only usable when `verified == true`. The UI never marks a sample
verified on its own: the collector taps «به نمونه‌های آموزش» inside the existing
review dialog, which is also where the correction was typed. Samples that were
merely *read* are kept as `verified=false` and are excluded by both the exporter
and the trainer — an automatic transcript teaches the model its own mistakes.

`PerFormDatabase` v4 adds one table (`training_samples`), one migration
(`MIGRATION_3_4`, `CREATE TABLE` only — no destructive path) and no change to
existing tables.

---

## 3. The dataset, and why splitting is by document

`tools/training/dataset.py` reads a zip (or a directory), then:

1. **rejects** unverified rows, rows without an image, rows whose transcription
   is empty after normalisation, and categories that contradict their target;
2. **de-duplicates** on image bytes *and* on (canonical text, document) — the
   same page photographed twice is one page, and the same word twice in one
   document is one example of that word;
3. **splits by document**, 15 % validation / 15 % test, seeded
   (`SPLIT_SEED = 20260714`) so the split is reproducible.

Line crops from one scan are near-duplicates of each other: same paper, same
pen, same lighting, often the same word. A row-level split would put siblings of
a test sample into training and report a number that says nothing about a new
form. If the phone's export already carries a `split`, `dataset.py` **checks**
it and recomputes the split when a document appears on two sides, recording
`warning: … leaked …` in the manifest. With fewer than three documents no test
set is created at all — the run refuses, instead of producing a flattering
number from a single page.

Normalisation is shared: `persian_norm.py` and `PersianNormalizer.kt` both read
`app/src/test/resources/normalization_cases.json`, and the Kotlin unit test and
`python tools/training/persian_norm.py` both assert against it. The file is the
contract — 12 cases, Arabic→Persian letter folding, half-space, Persian and
Arabic-Indic digits, ZWNJ, tatweel, spacing.

The zip layout is fixed (and a test round-trips it):

```
manifest.json            schema, source, created, warnings, counts
samples.jsonl            one row per sample
samples/<split>/<id>.png
README.txt
```

At import the app re-validates: schema number, category names, image presence,
and that the counts in `manifest.json` match `samples.jsonl`. A zip that does
not match is refused with a Persian message rather than half-imported.

---

## 4. Training

`tools/training/train_text.py`:

* refuses to run with fewer than 30 training samples (`--min-train`), writing
  `REFUSED.txt` with the reason and **no** model card;
* real PyTorch loop: AdamW, CTC loss, per-epoch validation CER, best checkpoint
  kept by validation CER (not by loss);
* augmentation limited to what a phone actually produces: small rotation,
  scale, contrast, and blur — not the colour/skew games that would only help on
  a synthetic corpus;
* writes, unconditionally, on success: `best.pt`, `model.onnx`, `charset.txt`,
  `model_card.json`, `evaluation.json`, `predictions.jsonl`, `report.md`.

`model_card.json` is the object the app reads:

```json
{"schema": 1, "id": "text-2026…", "category": "text", "name": "…",
 "version": 3, "trained_at": "2026-…", "file": "ocr_models/text-….onnx",
 "charset_file": "…charset.txt", "shape": [48, 320],
 "metrics": {"cer": 0.183, "wer": 0.42, "dates_exact": 0.98,
             "digits_exact": 0.97, "amounts_exact": 0.96,
             "text_exact": 0.61, "test_samples": 214}}
```

### The one real run, and what it proves

The pipeline was executed end to end in this sandbox on a **synthetic** corpus
(`synth_lines.py`, 300 Persian lines over 10 documents, valid Jalali dates):

| run | data | epochs | val CER | test CER | test n |
|---|---|---:|---:|---:|---:|
| `/tmp/run-text2` | 103 train / 40 val / 47 test | 36 | 1.000 → 0.468 | **0.4834** | 47 |
| `/tmp/run-text` | same | 2 | 1.000 | 1.000 | 47 |

Read that honestly: a CRNN went from emitting nothing to reading synthetic
Persian at 52 % character accuracy in 105 seconds on 103 examples. This proves
the machinery — data in, gradients, ONNX out, numbers measured, gate applied —
and it proves **nothing about handwriting on your forms**. A model that is
actually useful needs the phone-collected samples this UI exists to gather, and
the gate in §5 is what stops the synthetic model from ever being promoted into
production. The 2-epoch run is kept in the table because it is the evidence that
a badly trained model is rejected rather than shipped: validation CER 1.0 fails
the ceiling.

---

## 5. Trial, gate, promotion, rollback

`ModelRegistry` (`registry.json` in `filesDir/ocr_models`) holds one card per
model and a `production` pointer per category. Imported models start in
**trial**: they are listed, they can be inspected, they do not touch
recognition.

Promotion is a rule, not a button. `PromotionGate` (Kotlin) and
`metrics.gate` (Python, and `promote.py` on the command line) implement the same
policy:

| rule | value | why |
|---|---|---|
| `minTestSamples` | 30 | fewer than 30 test cells is noise |
| `maxCer` | 0.5 | a model worse than half the characters is not a reader; without this a CER-1.0 model was promoted as "the first model" (observed, fixed) |
| `minCerGain` | 2 % relative | below that the difference is sample noise |
| `maxAccuracyDrop` | 1 point | dates, digits, amounts and exact-match may not regress even if CER improves |

A candidate is promoted only when every rule passes; otherwise the rejection is
shown with the numbers and the reason, in Persian, in the models screen. The
baseline is never deleted: the previous card stays on disk, so «بازگشت» restores
it with one tap, and deleting a model from the list is refused while it is in
production.

Wiring: `OcrEngine` opens the promoted `text` model at startup
(`TrialTextReader`) and uses it **instead of** PaddleOCR — not next to it, since
two recognition graphs resident at once is ~10 MB and twice the tuning pressure
on a mid-range phone. `LineReader` is the shared interface; the fallback chain is
user model → PaddleOCR → Tesseract. Promoting or rolling back calls
`OcrEngine.reloadTextReader()` on a background thread, so the new reader is live
for the next scan instead of after a restart; the reader it replaced is closed
only when the engine closes, because a scan started a second earlier may still
hold it and closing an ONNX session under a running cell read would kill that
scan. Rolling back to a user-model-free state reloads PaddleOCR on demand.

---

## 6. What is tested

`tools/training/test_pipeline.py` — 22 tests, all executed in this sandbox:

* fast 18 (`-m "not slow"`, no torch needed): normalisation parity with the
  Android fixture and idempotence, per-category validity rules, rejection of
  unverified/imageless rows, duplicate removal, document-level split integrity,
  recovery from a leaky manifest split, the "one document cannot make a test
  set" rule, target separation between text and digit models, zip round trip,
  CER/WER micro-averaging, edit distance on Persian text, per-category metrics,
  and six gate cases (too few samples, unusable CER, first usable model, real
  gain required, regression in dates blocked);
* slow 4 (`-m slow`, real training): model forward shape and CTC targets, ONNX
  export with the exact `[1,1,H,W]` interface the app loads, a **one-epoch
  end-to-end run** that asserts all five artifacts exist and the card carries a
  measured `cer`, and a run with `--min-train 500` that asserts exit code 2,
  `REFUSED.txt`, and *no* `model_card.json`.

Kotlin side: `JsonTest`, `PersianNormalizerTest` (same fixture),
`DatasetBuilderTest` (leakage, dedupe, refusal), `ModelRegistryTest`
(round trip, promotion, ceiling, rollback). CI runs them with the rest of the
suite; `training-fast` and `training-train` jobs run the Python halves.

---

## 7. Limits — stated plainly

* **No accuracy claim for your handwriting exists yet.** The system starts with
  zero samples. Until enough verified cells exist, the app keeps its bundled
  recognisers, and no percentage appears anywhere.
* **Text and digits are separate models**; a text model cannot improve digit
  reading, and the gate blocks a text model that makes digits worse.
* **Tesseract and PP-OCRv5 are not trained here.** They remain inference-only
  assets. `docs/PADDLEOCR.md` explains the PP-OCRv5 path and why a fine-tune is
  out of scope.
* **The synthetic corpus is a pipeline test**, not data. It contains no
  handwriting, and its numbers must never be quoted as accuracy.
* **The APK grows by the size of the imported model**, not by a fixed amount: a
  trained `text` model is ~2 MB, stored in app files, not in the APK. Nothing
  GPU-shaped is bundled, and ORT runs with 2 intra-op threads.

## 8. Reproducing

```bash
cd tools/training
python -m pytest -q -m "not slow"      # 18 tests, no torch
python persian_norm.py                 # 12/12 shared cases
python synth_lines.py --out /tmp/syn --docs 10 --lines-per-doc 30
python dataset.py /tmp/syn             # split summary, leak check
python train_text.py --dataset /tmp/syn --target text \
       --out /tmp/run --epochs 36 --batch 8
python promote.py --candidate /tmp/run/model_card.json   # exit 0 promote, 3 blocked
```

On a phone: **مرکز آموزش OCR** on the home screen → collect samples while
reviewing → export zip → train on a computer → import `model.onnx` +
`charset.txt` + `model_card.json` (packed as a zip) → trial → promote.

---

## 9. The two lanes, and why they are separate (1.15.0)

Until 1.14.0 a model reached the phone by hand: export the dataset, carry the zip
to a computer, train, zip the model, copy it over. That is three manual steps too
many, and one of them went wrong in production — an exported **dataset** was
imported into the **ONNX installer** and produced
`IllegalStateException: No .onnx file found in package`.

The fix is not a better error message. It is two lanes that cannot be confused,
because each one inspects the file's *content* before it does anything:

| | dataset lane | model lane |
|---|---|---|
| a zip that is… | `manifest.json` + `samples.jsonl` (+ `samples/`) | at least one `.onnx` |
| where it goes | `training/inbox/<sha256[:32]>.zip` in the user's repo | app files, via the model registry |
| what it changes | nothing on the phone | the active model, after verification |
| what reads it | `DatasetPackage` (phone), `dataset.py` (trainer) | `OnnxInspector` (phone), `verify_onnx.py` (CI) |
| what can go wrong | small split, leaked document, missing image | wrong graph, wrong class count, truncated download |

`DatasetPackage.sniff` reads only the zip's central directory, so a 3 MB dataset
is classified without inflating a single entry, and the model manager refuses a
dataset **by name** before it unpacks anything.

### 9.1 Dataset lane
1. The user labels cells and verifies them; samples stay in `filesDir` until the
   user presses «بارگذاری مجموعه».
2. `DatasetExporter` writes `manifest.json` (schema 1, `target`, per-model
   `targets`, counts, categories), `README.txt`, `samples.jsonl`
   (one compact object per line) and `samples/<split>/<id>.png`.
3. `DatasetPackage.read` re-reads that zip on the phone and reports what the
   trainer will see — before anything is uploaded. Problems are shown in Persian
   and nothing is sent.
4. `DatasetUploader` hashes the zip, checks `training/inbox/<hash>.zip`, PUTs it
   through the Contents API (a 422 means "already there", which is the
   deduplication), then dispatches `ocr-train.yml` with the path and the digest.
5. The local samples are **never** deleted: not on success, not on failure, not
   on retry.

### 9.2 Model lane
1. `ocr-model-publish.yml` uploads `formocr-<target>-<version>.zip` and
   `model_index.json` to the moving release tag `models-latest`.
2. The phone polls that catalogue (`ModelUpdater.check`), compares versions, and
   offers an update. Nothing installs on its own.
3. Install is an ordered chain and every step can refuse:
   size → SHA-256 → flat unpack (zip-slip safe) → `OnnxInspector.verify` (graph
   contract + a real forward pass with ONNX Runtime) → install as *trial* →
   promotion gate → `reloadTextReader()`.
4. If the reader cannot load the new model, the previous one is restored and the
   message says which model is active. A trial model that the gate blocks stays
   installed-but-inactive, so the production model is untouched.

### 9.3 What the user configures
Settings → «همگام‌سازی آموزش (اختیاری)»: owner, repository, branch, and a
fine-grained token with

| scope | why |
|---|---|
| Contents: read/write | write the dataset to `training/inbox`, read the release catalogue |
| Actions: read/write | dispatch the training workflow |
| Metadata: read | mandatory for any fine-grained token |

The token is encrypted with an AES-256-GCM key held in the Android Keystore
(alias `formocr-github-token`), never logged, never written in plain text, and
removable with one button. **No token is ever compiled into the APK.** A public
repository needs no token to *read* the catalogue, so model updates work before
any token is entered.

### 9.4 The workflows

| workflow | trigger | does |
|---|---|---|
| `ocr-dataset-validate.yml` | push to `training/inbox/**.zip`, or dispatch | reads the zip with the trainer's own reader, runs the fast pipeline tests, keeps the report |
| `ocr-train.yml` | dispatch (from the app) | validate → train → evaluate (ONNX Runtime + gate) → publish |
| `ocr-model-publish.yml` | called by `ocr-train`, or dispatch | verifies again, bundles, updates the catalogue, uploads the release assets |

A dataset that cannot be trained on, an export that ONNX Runtime rejects, or a
run the gate blocks all end red with **no release**: the phones keep the model
they have, and the job summary says which check refused it.

### 9.5 Network, precisely

| what | when | host |
|---|---|---|
| dataset upload | only when the user presses the upload button | `api.github.com` |
| workflow dispatch | same moment | `api.github.com` |
| catalogue / model download | manual or periodic check, over the user's connection | `api.github.com`, `github.com`, `*.githubusercontent.com` |

Recognition, scanning, review, exports and the whole OCR pipeline open no socket;
CI asserts that `pipeline/` contains no network code, that cleartext HTTP is
refused, and that `network_security_config.xml` names only GitHub. With no
repository configured, the app never touches the network at all.

### 9.6 Verified, and not

Executed in CI on 2026-12-12: `ocr-dataset-validate` (runs 48986323865 and
48986384215, green on a real 40-line export and on a deletion), the end-to-end
zip → train → ONNX → verify → bundle step inside the training job, `verify_onnx.py`
against the shipped `digits_crnn.onnx` (11 classes, 2 ms per inference), and
`package_model.py` producing a catalogue that the app's parser accepts.

**`ocr-train.yml` and `ocr-model-publish.yml` have not been executed.** They pass
the workflow JSON schema and `action-validator`, but a GitHub habit makes them
unreachable from a side branch: `workflow_dispatch` resolves a *file name* against
the **default branch**, so `POST /actions/workflows/ocr-train.yml/dispatches`
answers 404 until these files are on `main`. Merge the branch and the button (and
the app) work; until then the training chain is untested as a whole, and this
document does not pretend otherwise.

**Not verified:** a real upload from a phone to a real repository, and a real
model download onto a device. Both need a device and a GitHub account with a
token; the code paths are covered by unit tests and by the runs above, but "it
works on my phone" has not been written here because it has not happened.
