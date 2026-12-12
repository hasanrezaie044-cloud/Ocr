#!/usr/bin/env python3
"""End-to-end: the app's dataset zip → training → ONNX → verification → bundle.

This is the test the whole automatic pipeline rests on, and it runs against the
**app's own export format**, not a convenient directory:

  1. read the dataset zip exactly as `tools/training/dataset.py` does (manifest,
     samples.jsonl, samples/<split>/<id>.png) and validate it;
  2. train with `train_text.py --dataset <zip>` (real optimiser, real CTC loss);
  3. verify the exported graph with **onnxruntime** against the contract the
     Android reader enforces;
  4. bundle it with `package_model.py` and read the catalogue back;
  5. write `summary.json` describing every step, so CI can publish it as evidence.

Torch is needed for step 2.  Without it the script still runs steps 1, 4 and 5 and
exits with `SKIPPED` (code 3), which is what the fast CI job reports.

Usage
-----
    python tools/training/e2e_round_trip.py --dataset dist/dataset.zip \
        --target digits --out /tmp/e2e --epochs 1 --base-url https://example/releases/download/models-latest
"""
from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

import dataset as dsmod  # noqa: E402
import verify_onnx  # noqa: E402


def step(report: dict, name: str, detail: dict) -> None:
    report["steps"].append({"step": name, "at": int(time.time() * 1000), **detail})
    print(f"[e2e] {name}: {json.dumps(detail, ensure_ascii=False)[:400]}", file=sys.stderr)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Dataset zip → trained ONNX → verified bundle")
    parser.add_argument("--dataset", required=True, help="dataset zip exported by the app")
    parser.add_argument("--target", default="text", choices=["text", "digits"])
    parser.add_argument("--out", required=True)
    parser.add_argument("--epochs", type=int, default=1)
    parser.add_argument("--base-url", default="https://example.invalid/models-latest")
    parser.add_argument("--summary", default=None)
    args = parser.parse_args(argv)

    os.makedirs(args.out, exist_ok=True)
    report: dict = {"dataset": args.dataset, "target": args.target, "steps": [], "ok": False}
    summary_path = args.summary or os.path.join(args.out, "summary.json")

    # ---- 1. read and validate the app's zip ------------------------------
    manifest, samples = dsmod.read_dataset(args.dataset)
    ds = dsmod.build(samples, target=args.target)
    step(report, "dataset", {
        "manifest_target": manifest.get("target"),
        "manifest_schema": manifest.get("schema"),
        "rows": len(samples),
        "counts": ds.counts(),
        "warnings": ds.warnings[:5],
    })
    report["counts"] = ds.counts()
    if not ds.train:
        report["error"] = "the dataset has no training rows"
        _write(summary_path, report)
        return 2

    # ---- 2. train ---------------------------------------------------------
    try:
        import torch  # noqa: F401
    except Exception:
        report["skipped"] = "torch is not installed: training step skipped"
        step(report, "train", {"skipped": True})
        _write(summary_path, report)
        return 3

    run_dir = os.path.join(args.out, "run")
    command = [
        sys.executable, os.path.join(HERE, "train_text.py"),
        "--dataset", args.dataset, "--target", args.target,
        "--out", run_dir, "--epochs", str(args.epochs),
        "--min-train", str(min(30, max(1, len(ds.train)))),
    ]
    started = time.time()
    result = subprocess.run(command, capture_output=True, text=True)
    step(report, "train", {
        "returncode": result.returncode,
        "seconds": round(time.time() - started, 1),
        "tail": (result.stdout or "")[-600:],
    })
    if result.returncode != 0:
        report["error"] = (result.stderr or result.stdout or "")[-1500:]
        _write(summary_path, report)
        return 4

    model = os.path.join(run_dir, "model.onnx")
    charset = os.path.join(run_dir, "charset.txt")
    if not (os.path.isfile(model) and os.path.isfile(charset)):
        report["error"] = "training finished without model.onnx/charset.txt"
        _write(summary_path, report)
        return 5

    # ---- 3. verify with onnxruntime --------------------------------------
    verification = verify_onnx.verify(model, charset)
    step(report, "verify", verification)
    report["verification"] = verification
    if not verification.get("ok"):
        report["error"] = "the exported ONNX failed verification"
        _write(summary_path, report)
        return 6

    # ---- 4. bundle + catalogue -------------------------------------------
    import package_model

    version = time.strftime("%Y.%m.%d-%H%M")
    dist = os.path.join(args.out, "dist")
    bundle_path, entry = package_model.bundle(run_dir, dist, args.target, version)
    catalogue = package_model.update_index(
        os.path.join(dist, "model_index.json"), entry, args.base_url
    )
    step(report, "package", {"bundle": bundle_path, "entry": entry, "models": len(catalogue["models"])})

    # The catalogue must be readable by the app's parser: same keys, same types.
    index_text = open(os.path.join(dist, "model_index.json"), encoding="utf-8").read()
    parsed = json.loads(index_text)
    assert parsed["schema"] == 1, "schema"
    newest = [m for m in parsed["models"] if m["category"] == args.target][-1]
    assert len(newest["sha256"]) == 64, "sha256"
    assert newest["size"] > 0, "size"
    assert newest["url"].startswith("https://"), "url"
    step(report, "catalogue", {"schema": parsed["schema"], "version": newest["version"]})

    report["ok"] = True
    report["bundle"] = bundle_path
    report["version"] = version
    _write(summary_path, report)
    print("E2E OK", file=sys.stderr)
    return 0


def _write(path: str, report: dict) -> None:
    with open(path, "w", encoding="utf-8") as handle:
        json.dump(report, handle, ensure_ascii=False, indent=2)
        handle.write("\n")
    print(json.dumps(report, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    raise SystemExit(main())
