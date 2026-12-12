---
mode: agent
description: Measure whether a recognition change actually helped, using the reference scans and the CI evaluation, never a guess.
---

# Task: OCR regression measurement

1. Identify what changed (normalisation rule, segmentation, model, preprocessing).
2. Run the shared fixture: `python3 tools/training/persian_norm.py` and the agent
   stage `python3 tools/agents/orchestrator.py --stage ocr-specialist`.
3. Run the reference evaluation: `python tools/training/evaluate.py --samples samples
   --model app/src/main/assets/models/digits_crnn.onnx --out eval/results.json`
   (or point at the CI `evaluate` job artifact).
4. Compare against the previous `eval/results.json`: per-field accuracy, digit
   accuracy, text accuracy, and the count of cells needing review.
5. If the number got worse, revert — do not explain it away.
6. If a model file changed, report the APK-size delta.

Deliver: before/after table, the exact commands, the artifact paths, and a verdict
(improved / unchanged / regressed). No claim without one of those artifacts.
