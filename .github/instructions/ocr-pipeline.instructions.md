---
applyTo: ["app/src/main/kotlin/ir/atieh/formocr/pipeline/**", "tools/training/**", "tools/layout/**", "tools/bench/**"]
description: Recognition pipeline, models and Python trainers - the parts where a silent change costs accuracy.
---

# OCR pipeline rules

- Pipeline order is load-bearing: document/corner detection → homography → table
  geometry → row/column splits → per-cell segmentation → recognition → Persian
  normalisation. Do not reorder stages without measuring the effect.
- Persian normalisation (`PersianText.kt`) and `tools/training/persian_norm.py`
  must agree on the shared fixture `app/src/test/resources/normalization_cases.json`.
  A new rule needs a case there first.
- Preserve orthographic ZWNJ; map Arabic Yeh/Kaf/Alef-Maksura to Persian forms;
  accept Persian, Arabic-Indic and Latin digits on input.
- Models (`digits_crnn.onnx`, `paddle_arabic_ppocrv5.onnx`, `fas.traineddata`) are
  not swapped casually: a replacement needs a measured comparison on the reference
  scans and an APK-size delta.
- The pipeline is offline. No network call, no download, no telemetry — ever.
- Training code writes its evidence: `evaluation.json`, a model card, and the gate
  that fails when the model does not beat the geometry baseline.
- Numerical code gets a test with a fixture, not a comment that says it works.
