#!/usr/bin/env python3
"""The promotion gate as a command.

Reads a candidate's ``model_card.json`` and, optionally, a baseline's, and prints
whether the candidate may replace it.  The same rule is implemented on the device
(``PromotionGate.kt``) and the app refuses to activate a model the phone's copy of
this rule rejects — running it here first just makes the decision auditable in CI
before anything is installed.

Exit codes: 0 = promote, 3 = blocked, 2 = unusable input.
"""
from __future__ import annotations

import argparse
import json
import os
import sys

import metrics as M


def load_metrics(path: str) -> dict:
    with open(path, encoding="utf-8") as f:
        card = json.load(f)
    # A card stores the numbers under "metrics"; a raw evaluation file does not.
    return card.get("metrics", card)


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description="Decide whether a trained model may replace the current one")
    ap.add_argument("--candidate", required=True, help="model_card.json or evaluation.json of the new model")
    ap.add_argument("--baseline", default=None, help="model_card.json of the model in production")
    ap.add_argument("--min-cer-gain", type=float, default=0.02)
    ap.add_argument("--max-accuracy-drop", type=float, default=0.01)
    ap.add_argument("--min-test-samples", type=int, default=30)
    ap.add_argument("--max-cer", type=float, default=0.5)
    ap.add_argument("--out", default=None)
    args = ap.parse_args(argv)

    for p in [args.candidate] + ([args.baseline] if args.baseline else []):
        if not os.path.exists(p):
            print(f"[gate] missing file: {p}")
            return 2

    candidate = load_metrics(args.candidate)
    baseline = load_metrics(args.baseline) if args.baseline else None
    decision = M.gate(
        candidate,
        baseline,
        min_cer_gain=args.min_cer_gain,
        max_accuracy_drop=args.max_accuracy_drop,
        min_test_samples=args.min_test_samples,
        max_cer=args.max_cer,
    )
    print(f"[gate] promote={decision['promote']}")
    for r in decision["reasons"]:
        print(f"[gate] blocked: {r}")
    for n in decision["notes"]:
        print(f"[gate] note: {n}")
    if args.out:
        with open(args.out, "w", encoding="utf-8") as f:
            json.dump({"candidate": candidate, "baseline": baseline, "decision": decision},
                      f, ensure_ascii=False, indent=2)
    return 0 if decision["promote"] else 3


if __name__ == "__main__":
    sys.exit(main())
