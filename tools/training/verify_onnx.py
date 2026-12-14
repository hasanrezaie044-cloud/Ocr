#!/usr/bin/env python3
"""Verify a trained ONNX model the way the app's installer will.

The Android app refuses a model unless `OnnxInspector` can (a) read the graph,
(b) match the reader's contract — input `[1, 1, H, W]` float32, output
`[1, T, C]` float32 with `C == len(charset)` — and (c) actually run it and
produce finite logits.  This script performs the same three checks with
**onnxruntime** on the training machine so that a broken export fails in CI
instead of on a user's phone.

Usage
-----
    python tools/training/verify_onnx.py \
        --model runs/text-v1/model.onnx \
        --charset runs/text-v1/charset.txt \
        --report runs/text-v1/verify.json

Exit code 0 means "the phone will be able to load and run this", 1 means no, and
the reason is printed and written into the report.
"""
from __future__ import annotations

import argparse
import json
import math
from pathlib import Path
import sys
import time

EXPECTED_INPUT_RANK = 4
EXPECTED_OUTPUT_RANK = 3


def verify(model_path: str, charset_path: str | None, infer: bool = True) -> dict:
    report: dict = {"model": model_path, "ok": False, "problems": [], "notes": []}
    for label, path in (("model", model_path), ("charset", charset_path)):
        if path is not None and not Path(path).is_file():
            report["problems"].append(f"{label} file is missing: {path}; check training artifact upload/download paths")
    if report["problems"]:
        return report
    try:
        import onnxruntime as ort
    except Exception as exc:  # pragma: no cover - CI installs it
        report["problems"].append(f"onnxruntime is not available: {exc}")
        return report

    try:
        session = ort.InferenceSession(model_path, providers=["CPUExecutionProvider"])
    except Exception as exc:
        report["problems"].append(f"the graph does not open: {exc}")
        return report

    inputs = session.get_inputs()
    outputs = session.get_outputs()
    if not inputs or not outputs:
        report["problems"].append("the graph has no inputs or no outputs")
        return report

    inp, out = inputs[0], outputs[0]
    report["input"] = {"name": inp.name, "shape": list(inp.shape), "type": inp.type}
    report["output"] = {"name": out.name, "shape": list(out.shape), "type": out.type}

    if len(inp.shape) != EXPECTED_INPUT_RANK:
        report["problems"].append(f"input rank is {len(inp.shape)}, expected {EXPECTED_INPUT_RANK}")
    elif inp.shape[1] != 1:
        report["problems"].append(f"input channel is {inp.shape[1]}, expected 1 (grayscale ink)")
    if "float" not in inp.type:
        report["problems"].append(f"input type is {inp.type}, expected float32")

    if len(out.shape) != EXPECTED_OUTPUT_RANK:
        report["problems"].append(f"output rank is {len(out.shape)}, expected {EXPECTED_OUTPUT_RANK}")
    if "float" not in out.type:
        report["problems"].append(f"output type is {out.type}, expected float32")

    height = inp.shape[2] if len(inp.shape) == 4 and isinstance(inp.shape[2], int) else 48
    width = inp.shape[3] if len(inp.shape) == 4 and isinstance(inp.shape[3], int) else 320
    if not isinstance(inp.shape[2], int):
        report["notes"].append("input height is symbolic; 48 assumed for the trial run")
    if not isinstance(inp.shape[3], int):
        report["notes"].append("input width is symbolic; 320 assumed for the trial run")

    classes = None
    if infer and not report["problems"]:
        import numpy as np

        # Same synthetic ink as the app's inspector: one soft vertical stroke.
        pixels = np.zeros((1, 1, height, width), dtype=np.float32)
        bar = width // 3
        pixels[0, 0, :, bar:bar + max(1, width // 12)] = 1.0
        started = time.time()
        try:
            result = session.run([out.name], {inp.name: pixels})[0]
        except Exception as exc:
            report["problems"].append(f"the trial run failed: {exc}")
            return report
        report["latency_ms"] = int((time.time() - started) * 1000)
        if result.ndim != EXPECTED_OUTPUT_RANK:
            report["problems"].append(f"output has {result.ndim} dimensions at run time")
            return report
        frames, classes = int(result.shape[1]), int(result.shape[2])
        report["frames"], report["classes"] = frames, classes
        if frames < 1:
            report["problems"].append("the model produced no time frames")
        if not np.all(np.isfinite(result)):
            report["problems"].append("the output contains NaN or infinity")
        span = float(result.max() - result.min())
        report["logit_span"] = round(span, 6)
        if span <= 0.0:
            report["problems"].append("every logit is identical: the graph does not depend on its input")

    if charset_path:
        with open(charset_path, encoding="utf-8") as handle:
            charset = [line.rstrip("\n") for line in handle]
        charset = [c for c in charset if c != ""] or charset
        report["charset_size"] = len(charset)
        if len(charset) < 3:
            report["problems"].append(f"charset has {len(charset)} entries; that cannot spell anything")
        if charset and charset[0] != "<blank>":
            # Not fatal: the app decodes index 0 as the CTC blank whatever the
            # token says, but a shifted file is a strong smell of a broken export.
            report["notes"].append(f"charset[0] is {charset[0]!r}, expected '<blank>' for CTC")
        if classes is not None and classes != len(charset):
            report["problems"].append(
                f"output has {classes} classes but the charset has {len(charset)} tokens; "
                "recognition would be silently garbled"
            )
    else:
        report["notes"].append("no charset given: the class count could not be checked")

    report["ok"] = not report["problems"]
    return report


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Verify an ONNX model against the app's contract")
    parser.add_argument("--model", required=True)
    parser.add_argument("--charset", default=None)
    parser.add_argument("--report", default=None, help="write the JSON report here")
    parser.add_argument("--no-infer", action="store_true", help="structure only, no trial run")
    args = parser.parse_args(argv)

    report = verify(args.model, args.charset, infer=not args.no_infer)
    text = json.dumps(report, ensure_ascii=False, indent=2)
    print(text)
    if args.report:
        Path(args.report).parent.mkdir(parents=True, exist_ok=True)
        with open(args.report, "w", encoding="utf-8") as handle:
            handle.write(text + "\n")
    if report["ok"]:
        print("VERIFIED: the app can load and run this model", file=sys.stderr)
        return 0
    for problem in report["problems"]:
        print(f"REFUSED: {problem}", file=sys.stderr)
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
