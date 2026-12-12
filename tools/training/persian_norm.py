"""Persian transcript normalisation — the Python side of a two-language policy.

The Android collector normalises with ``PersianNormalizer.kt`` and the trainer
normalises here.  If the two disagree by one character, every transcript in the
dataset is silently half-wrong and no metric can notice.  They are therefore
pinned to the same fixture, ``app/src/test/resources/normalization_cases.json``,
which both test suites read.

Policy (see the Kotlin file for the reasoning):

* NFC first;
* Arabic ``ي``/``ى`` -> Persian ``ی``, Arabic ``ك`` -> Persian ``ک``;
* Arabic-Indic digits ``٠-٩`` -> Persian ``۰-۹``; Latin digits untouched;
* tatweel ``ـ`` and ZWJ removed; bidi control characters removed;
* half-space ZWNJ **preserved** (it is orthographic in Persian);
* punctuation preserved; whitespace runs collapsed; ends trimmed.
"""
from __future__ import annotations

import json
import os
import unicodedata

PERSIAN_DIGITS = "۰۱۲۳۴۵۶۷۸۹"
LATIN_DIGITS = "0123456789"
ARABIC_INDIC = "٠١٢٣٤٥٦٧٨٩"
TATWEEL = "\u0640"
ZWJ = "\u200d"
BIDI = {
    "\u200e", "\u200f", "\u202a", "\u202b", "\u202c", "\u202d", "\u202e",
    "\u2066", "\u2067", "\u2068", "\u2069", "\u061c",
}
CATEGORIES = ("text", "table", "digits", "date", "amount", "code")
CATEGORY_TARGET = {
    "text": "text",
    "table": "text",
    "digits": "digits",
    "date": "digits",
    "amount": "digits",
    "code": "digits",
}


def normalize(raw: str) -> str:
    """Idempotent normalisation of one transcript."""
    if not raw:
        return ""
    s = unicodedata.normalize("NFC", raw)
    out = []
    for ch in s:
        if ch in ("\u064a", "\u0649"):      # Arabic Yeh / Alef Maksura
            out.append("\u06cc")
        elif ch == "\u0643":                 # Arabic Kaf
            out.append("\u06a9")
        elif ch in ARABIC_INDIC:             # ٠-٩ -> ۰-۹
            out.append(PERSIAN_DIGITS[ARABIC_INDIC.index(ch)])
        elif ch in (TATWEEL, ZWJ):
            continue
        elif ch in BIDI:
            continue
        elif ch in ("\n", "\r", "\t"):
            out.append(" ")
        elif ord(ch) < 0x20:
            continue
        else:
            out.append(ch)
    # Collapse whitespace runs; ZWNJ is not whitespace and survives.
    collapsed = []
    last_space = False
    for ch in out:
        space = ch in (" ", "\u00a0")
        if space:
            if not last_space:
                collapsed.append(" ")
        else:
            collapsed.append(ch)
        last_space = space
    return "".join(collapsed).strip()


def to_latin_digits(s: str) -> str:
    return "".join(LATIN_DIGITS[PERSIAN_DIGITS.index(c)] if c in PERSIAN_DIGITS else c for c in s)


def to_persian_digits(s: str) -> str:
    return "".join(PERSIAN_DIGITS[LATIN_DIGITS.index(c)] if c in LATIN_DIGITS else c for c in s)


def check(raw: str, category: str) -> tuple[bool, str, str | None]:
    """Validate a transcript for a category.

    Returns ``(ok, canonical_text, problem)`` with the problem in Persian, so the
    message can be shown in the app unchanged if it is ever surfaced there.
    """
    n = normalize(raw)
    if not n:
        return False, n, "متن خالی است"
    if category not in CATEGORIES:
        return False, n, "دستهٔ ناشناخته"
    if category in ("digits", "amount"):
        canonical = to_persian_digits(to_latin_digits(n))
        if len(canonical) > 18:
            return False, canonical, "بیش از ۱۸ رقم"
        if any(c not in PERSIAN_DIGITS for c in canonical):
            return False, canonical, "برای ارقام فقط رقم مجاز است"
        return True, canonical, None
    if category == "date":
        canonical = to_persian_digits(to_latin_digits(n)).replace("-", "/").replace(".", "/")
        parts = canonical.split("/")
        if len(parts) != 3 or [len(p) for p in parts] != [4, 2, 2]:
            return False, canonical, "قالب تاریخ باید ۴-۲-۲ باشد (مثلاً ۱۴۰۵/۰۷/۱۴)"
        try:
            month = int(to_latin_digits(parts[1]))
            day = int(to_latin_digits(parts[2]))
        except ValueError:
            return False, canonical, "تاریخ عددی نیست"
        if not 1 <= month <= 12:
            return False, canonical, "ماه بیرون از ۱ تا ۱۲"
        if not 1 <= day <= 31:
            return False, canonical, "روز بیرون از ۱ تا ۳۱"
        return True, canonical, None
    if category == "code":
        canonical = to_persian_digits(n)
        if len(canonical) > 32:
            return False, canonical, "بیش از ۳۲ نویسه"
        if any(not (c.isalnum() or c in "-/") for c in canonical):
            return False, canonical, "کد فقط رقم، حرف، خط تیره و اسلش دارد"
        return True, canonical, None
    # text / table
    if len(n) > 200:
        return False, n, "بیش از ۲۰۰ نویسه"
    if not any(ch.isalpha() for ch in n):
        return False, n, "دست‌کم یک حرف لازم است"
    return True, n, None


def fixture_path() -> str:
    here = os.path.dirname(os.path.abspath(__file__))
    return os.path.join(here, "..", "..", "app", "src", "test", "resources",
                        "normalization_cases.json")


def load_fixture() -> list[dict]:
    with open(fixture_path(), encoding="utf-8") as f:
        return json.load(f)


if __name__ == "__main__":  # tiny self-check, used by CI before pytest
    cases = load_fixture()
    bad = [c for c in cases if normalize(c["raw"]) != c["expected"]]
    for c in bad:
        print("MISMATCH", repr(c["raw"]), "->", repr(normalize(c["raw"])),
              "expected", repr(c["expected"]))
    print(f"{len(cases) - len(bad)}/{len(cases)} normalisation cases match")
    raise SystemExit(1 if bad else 0)
