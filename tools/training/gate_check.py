#!/usr/bin/env python3
"""Refuse a training run that the promotion gate did not accept.

`train_text.py` writes the gate's decision into `model_card.json` (and the full
comparison into `evaluation.json`).  Publishing is only allowed when that decision
says promote — a model without a decision has not been evaluated against anything
and must not replace what is on the phones.

Exit codes: 0 = publish, 1 = refused (with the reasons printed).
"""
from __future__ import annotations

import argparse
import json
import os
import sys


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Check the promotion gate of a training run")
    parser.add_argument("--run", required=True, help="training run directory")
    args = parser.parse_args(argv)

    card_path = os.path.join(args.run, "model_card.json")
    if not os.path.isfile(card_path):
        print(f"REFUSED: no model_card.json in {args.run}", file=sys.stderr)
        return 1
    with open(card_path, encoding="utf-8") as handle:
        card = json.load(handle)
    metrics = {k: v for k, v in (card.get("metrics") or {}).items() if isinstance(v, (int, float))}
    decision = card.get("gate") or {}
    print("metrics:", json.dumps(metrics, ensure_ascii=False))
    print("gate:", json.dumps(decision, ensure_ascii=False))
    if not decision:
        print(
            "REFUSED: the run produced no gate decision (no held-out test rows), "
            "so nothing proves it is better than the model on the phones",
            file=sys.stderr,
        )
        return 1
    if not decision.get("promote"):
        reasons = "; ".join(decision.get("reasons") or ["gate said no"])
        print(f"REFUSED: {reasons}", file=sys.stderr)
        return 1
    print("ACCEPTED:", "; ".join(decision.get("notes") or ["gate accepted the run"]))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
