#!/usr/bin/env python3
"""Print which model a dataset zip should train (`text` or `digits`).

The app writes `manifest.target` (a single recommendation) and, since 1.14.0,
`manifest.targets` (how many verified samples each model would get).  The larger
of the two counts is what the dispatcher trains unless a human overrides it, and
the single `target` field is the fallback for older exports.
"""
from __future__ import annotations

import json
import sys
import zipfile


def target_of(path: str) -> str:
    try:
        with zipfile.ZipFile(path) as archive:
            names = archive.namelist()
            manifest = {}
            if "manifest.json" in names:
                manifest = json.loads(archive.read("manifest.json").decode("utf-8"))
            elif any(name.endswith("manifest.json") for name in names):
                name = next(n for n in names if n.endswith("manifest.json"))
                manifest = json.loads(archive.read(name).decode("utf-8"))
    except Exception as exc:
        print(f"cannot read {path}: {exc}", file=sys.stderr)
        return "text"
    targets = manifest.get("targets") or {}
    counts = {k: int(v) for k, v in targets.items() if isinstance(v, (int, float))}
    if counts:
        best = max(counts, key=counts.get)
        if counts[best] > 0:
            return best
    declared = manifest.get("target")
    return declared if declared in ("text", "digits") else "text"


if __name__ == "__main__":
    print(target_of(sys.argv[1]))
