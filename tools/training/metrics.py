"""Recognition metrics: CER, WER and per-category exact match.

Everything here is plain Python on strings, so it is testable without torch or a
device, and the numbers in an evaluation report can always be recomputed from the
predictions file that produced them.
"""
from __future__ import annotations

from dataclasses import dataclass


@dataclass
class Pair:
    reference: str
    hypothesis: str
    category: str = "text"


def edit_distance(a: str, b: str) -> int:
    """Levenshtein distance over code points (one Arabic letter = one edit)."""
    if a == b:
        return 0
    if not a:
        return len(b)
    if not b:
        return len(a)
    prev = list(range(len(b) + 1))
    for i, ca in enumerate(a, start=1):
        cur = [i]
        for j, cb in enumerate(b, start=1):
            cur.append(min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (ca != cb)))
        prev = cur
    return prev[-1]


def canonical_digit_truth(value, preserve_leading_zeros: bool = False) -> str:
    """Canonicalize numeric truth while optionally retaining identifier padding."""
    digits = []
    for char in str(value):
        code = ord(char)
        if "0" <= char <= "9":
            digits.append(char)
        elif 0x0660 <= code <= 0x0669:
            digits.append(chr(ord("0") + code - 0x0660))
        elif 0x06F0 <= code <= 0x06F9:
            digits.append(chr(ord("0") + code - 0x06F0))
    result = "".join(digits)
    if not preserve_leading_zeros and result:
        result = str(int(result))
    return result


def cer(pairs: list[Pair]) -> float:
    """Sum of edit distances over sum of reference lengths (micro-average)."""
    total_chars = sum(len(p.reference) for p in pairs)
    if total_chars == 0:
        return 0.0 if not pairs else 1.0
    errors = sum(edit_distance(p.reference, p.hypothesis) for p in pairs)
    return errors / total_chars


def wer(pairs: list[Pair]) -> float:
    total_words = 0
    errors = 0
    for p in pairs:
        ref = p.reference.split()
        hyp = p.hypothesis.split()
        total_words += max(1, len(ref))
        errors += edit_distance_tokens(ref, hyp)
    return 0.0 if total_words == 0 else errors / total_words


def edit_distance_tokens(a: list[str], b: list[str]) -> int:
    if a == b:
        return 0
    prev = list(range(len(b) + 1))
    for i, ca in enumerate(a, start=1):
        cur = [i]
        for j, cb in enumerate(b, start=1):
            cur.append(min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (ca != cb)))
        prev = cur
    return prev[-1]


def exact(pairs: list[Pair]) -> float:
    if not pairs:
        return 0.0
    return sum(1 for p in pairs if p.reference == p.hypothesis) / len(pairs)


def evaluate(pairs: list[Pair], test_samples_needed: int = 30) -> dict:
    """The numbers a model card carries, plus the size of the evidence behind them."""
    by_cat: dict[str, list[Pair]] = {}
    for p in pairs:
        by_cat.setdefault(p.category, []).append(p)
    out = {
        "cer": round(cer(pairs), 6),
        "wer": round(wer(pairs), 6),
        "exact": round(exact(pairs), 6),
        "test_samples": len(pairs),
        "min_test_samples": test_samples_needed,
        "per_category": {
            cat: {
                "n": len(rows),
                "cer": round(cer(rows), 6),
                "exact": round(exact(rows), 6),
            }
            for cat, rows in sorted(by_cat.items())
        },
    }
    for cat, key in (
        ("digits", "digits_exact"),
        ("date", "dates_exact"),
        ("amount", "amounts_exact"),
        ("text", "text_exact"),
        ("code", "codes_exact"),
        ("table", "text_exact"),
    ):
        rows = by_cat.get(cat)
        if rows:
            out[key] = round(exact(rows), 6)
    return out


def gate(
    candidate: dict,
    baseline: dict | None,
    min_cer_gain: float = 0.02,
    max_accuracy_drop: float = 0.01,
    min_test_samples: int = 30,
    max_cer: float = 0.5,
) -> dict:
    """The promotion rule, identical to ``PromotionGate.kt`` on the device.

    A candidate is promoted only when it is measurably better on held-out data
    *and* nothing else got worse.  The reasons are returned, not just a boolean,
    because "rejected" without a reason is indistinguishable from a bug.
    """
    reasons: list[str] = []
    notes: list[str] = []
    if int(candidate.get("test_samples", 0)) < min_test_samples:
        reasons.append(
            f"test data too small: {candidate.get('test_samples', 0)} < {min_test_samples}"
        )
    if "cer" not in candidate:
        reasons.append("candidate has no CER")
    elif float(candidate["cer"]) > max_cer:
        reasons.append(
            f"candidate CER {float(candidate['cer']):.4f} is worse than the usable ceiling "
            f"{max_cer:.2f}: this model is not a candidate yet"
        )
    if reasons:
        return {"promote": False, "reasons": reasons, "notes": notes}
    if baseline is None:
        notes.append("no baseline for this model: this becomes the reference")
        return {"promote": True, "reasons": reasons, "notes": notes}

    base_cer = float(baseline.get("cer", 0.0))
    cand_cer = float(candidate["cer"])
    gain = 0.0 if base_cer <= 0 else (base_cer - cand_cer) / base_cer
    if gain < min_cer_gain:
        reasons.append(
            f"CER gain {gain:.4f} < required {min_cer_gain:.4f} "
            f"(baseline {base_cer:.4f}, candidate {cand_cer:.4f})"
        )
    for key in ("digits_exact", "dates_exact", "amounts_exact", "text_exact", "codes_exact"):
        if key in candidate and key in baseline:
            if float(candidate[key]) < float(baseline[key]) - max_accuracy_drop:
                reasons.append(
                    f"{key} regressed: {float(baseline[key]):.4f} -> {float(candidate[key]):.4f}"
                )
    if "wer" in candidate and "wer" in baseline:
        if float(candidate["wer"]) > float(baseline["wer"]) + max_accuracy_drop:
            reasons.append(
                f"WER regressed: {float(baseline['wer']):.4f} -> {float(candidate['wer']):.4f}"
            )
    if not reasons:
        notes.append(f"CER {base_cer:.4f} -> {cand_cer:.4f} with no regression")
    return {"promote": not reasons, "reasons": reasons, "notes": notes}
