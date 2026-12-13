#!/usr/bin/env python3
"""Turn a finished training run into the two files the phone consumes.

A training run leaves `model.onnx`, `charset.txt`, `model_card.json` and
`evaluation.json` next to each other on a laptop.  The Android app installs a
**zip** and decides whether to offer it by reading a **catalogue**, so this script
produces:

    dist/formocr-<target>-<version>.zip   model.onnx + charset.txt +
                                          model_card.json + README.txt
    dist/model_index.json                 the catalogue the app polls
                                          (one entry per category, newest wins)

The catalogue carries the SHA-256 and the byte size of each zip, because the app
verifies both before it will look at the graph; a model that is not in this file
cannot be installed by the updater at all.

Usage
-----
    python tools/training/package_model.py \
        --run runs/text-v1 --target text --version 2026.12.12-1015 \
        --base-url https://github.com/owner/repo/releases/download/models-latest \
        --out dist
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import shutil
import sys
import time
import zipfile

REQUIRED = ("model.onnx", "charset.txt", "model_card.json")

README = """فرم‌خوان آتیه — بستهٔ مدل OCR
==============================

این بسته با آموزش واقعی روی مجموعهٔ تأییدشده ساخته شده است:

  model.onnx        گراف ورودی [1,1,H,W] و خروجی [1,T,C] (ONNX، opset 17)
  charset.txt       یک توکن در هر خط؛ خط ۰ توکن خالی CTC است
  model_card.json   نسخه، سنجه‌های ارزیابی و جزئیات اجرای آموزش

نصب در برنامه: «مدیریت مدل‌ها ← نصب مدل ONNX» (یا به‌صورت خودکار از راه
به‌روزرسانی مدل). برنامه پیش از نصب، ساختار گراف را می‌خواند، تعداد کلاس‌ها را
با فایل نویسه‌ها می‌سنجد و مدل را یک‌بار با ONNX Runtime روی گوشی اجرا می‌کند.

این بسته یک «مدل» است، نه «مجموعهٔ آموزش». مجموعه (manifest.json و
samples.jsonl و PNGها) مسیر جداگانه‌ای دارد.
"""


def sha256_of(path: str) -> str:
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for block in iter(lambda: handle.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def bundle(run_dir: str, out_dir: str, target: str, version: str) -> tuple[str, dict]:
    missing = [name for name in REQUIRED if not os.path.isfile(os.path.join(run_dir, name))]
    if missing:
        raise SystemExit(f"REFUSED: the run is incomplete, missing {', '.join(missing)}")

    with open(os.path.join(run_dir, "model_card.json"), encoding="utf-8") as handle:
        card = json.load(handle)

    os.makedirs(out_dir, exist_ok=True)
    name = f"formocr-{target}-{version}.zip"
    dest = os.path.join(out_dir, name)
    # Deterministic zip: sorted entries, fixed timestamps, so the SHA-256 of an
    # unchanged run does not change between two CI attempts.
    with zipfile.ZipFile(dest, "w", zipfile.ZIP_DEFLATED) as archive:
        for entry in sorted(REQUIRED):
            info = zipfile.ZipInfo(entry, date_time=(2026, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            with open(os.path.join(run_dir, entry), "rb") as handle:
                archive.writestr(info, handle.read())
        info = zipfile.ZipInfo("README.txt", date_time=(2026, 1, 1, 0, 0, 0))
        archive.writestr(info, README)

    entry = {
        "category": target,
        "version": version,
        "file": name,
        "sha256": sha256_of(dest),
        "size": os.path.getsize(dest),
        "trained_at": int(card.get("trained_at") or int(time.time() * 1000)),
        "samples": int(card.get("samples") or 0),
        "metrics": _flat_metrics(card),
        "notes": card.get("notes", ""),
    }
    return dest, entry


def _flat_metrics(card: dict) -> dict:
    """The app's gate reads flat numbers (`cer`, `test_samples`, …)."""
    metrics = card.get("metrics") or {}
    flat = {k: v for k, v in metrics.items() if isinstance(v, (int, float))}
    validation = metrics.get("validation")
    if isinstance(validation, dict):
        for key, value in validation.items():
            flat.setdefault(f"validation_{key}", value)
    for key in ("digits_exact", "zeros_exact", "dates_exact", "amounts_exact", "text_exact"):
        if key in card and isinstance(card[key], (int, float)):
            flat.setdefault(key, card[key])
    return flat


def update_index(index_path: str, entry: dict, base_url: str, channel: str = "stable") -> dict:
    if os.path.isfile(index_path):
        with open(index_path, encoding="utf-8") as handle:
            catalogue = json.load(handle)
    else:
        catalogue = {"schema": 1, "channel": channel, "models": []}
    entry = dict(entry)
    entry["url"] = f"{base_url.rstrip('/')}/{entry['file']}"
    models = [m for m in catalogue.get("models", []) if m.get("category") != entry["category"]]
    models.append(entry)
    models.sort(key=lambda m: (m.get("category", ""), m.get("version", "")))
    catalogue.update({"schema": 1, "channel": channel, "generated_at": int(time.time() * 1000), "models": models})
    with open(index_path, "w", encoding="utf-8") as handle:
        json.dump(catalogue, handle, ensure_ascii=False, indent=2)
        handle.write("\n")
    return catalogue


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Bundle a training run into an installable model zip")
    parser.add_argument("--run", required=True, help="directory of the training run")
    parser.add_argument("--target", required=True, choices=["text", "digits"])
    parser.add_argument("--version", required=True)
    parser.add_argument("--base-url", required=True, help="release download base URL for the assets")
    parser.add_argument("--out", default="dist")
    parser.add_argument("--channel", default="stable")
    args = parser.parse_args(argv)

    dest, entry = bundle(args.run, args.out, args.target, args.version)
    index_path = os.path.join(args.out, "model_index.json")
    catalogue = update_index(index_path, entry, args.base_url, args.channel)
    print(json.dumps({"bundle": dest, "entry": entry, "index": catalogue}, ensure_ascii=False, indent=2))
    print(f"OK: {dest} ({entry['size']} bytes, sha256 {entry['sha256'][:16]}…)", file=sys.stderr)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
