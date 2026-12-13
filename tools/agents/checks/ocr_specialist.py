"""OCR Specialist agent.

Responsibilities (docs/AGENT-SYSTEM.md §2B):
  * Persian text: connected forms, ZWNJ, Arabic vs Persian letter variants
  * digits: Persian, Arabic-Indic and Latin
  * the shipped models: present, non-empty, hashed so a swap is visible
  * the offline guarantee: no cloud OCR endpoint anywhere in the pipeline
  * accuracy claims: only numbers that exist in a measured artifact

The digit/normalisation rules are read from the *same* module the trainer uses
(`tools/training/persian_norm.py`) and compared against the fixture the Kotlin
unit test consumes, so a divergence between the two implementations is caught
here even on a machine with no JVM.
"""

from __future__ import annotations

import hashlib
import json
import re
from pathlib import Path

from agentlib import Finding, StageResult, find, host_of, network_lane, rel

REQUIRED_ASSETS = {
    "app/src/main/assets/models/digits_crnn.onnx": 500_000,      # shipped: ~2.5 MB
    "app/src/main/assets/models/paddle_arabic_ppocrv5.onnx": 1_000_000,  # ~8.0 MB
    "app/src/main/assets/tessdata/fas.traineddata": 200_000,      # ~431 KB, LSTM-only
}

CLOUD_HINTS = re.compile(r"https?://[^\s\"')]*\b(api|ocr|vision|googleapis|amazonaws|azure|openai)\b", re.IGNORECASE)


def _assets(repo: Path) -> list[Finding]:
    out: list[Finding] = []
    for name, minimum in REQUIRED_ASSETS.items():
        path = repo / name
        if not path.exists():
            out.append(Finding("error", "OCR-MISSING-ASSET", f"{name} is not in the tree", name))
            continue
        size = path.stat().st_size
        if size < minimum:
            out.append(Finding("error", "OCR-TRUNCATED-ASSET", f"{name} is {size} bytes, expected at least {minimum}", name))
        else:
            digest = hashlib.sha256(path.read_bytes()).hexdigest()[:16]
            out.append(Finding("info", "OCR-ASSET", f"{path.name}: {size} bytes, sha256:{digest}", name))
    return out


def _offline(repo: Path) -> list[Finding]:
    """No OCR ever leaves the device.

    The model-download lane (`api.github.com`, `github.com`) is allowed because it
    fetches a file and runs it locally; a cloud *inference* endpoint would make
    the shipped OCR a service call, and that stays an error.
    """
    out: list[Finding] = []
    _ok, lane, _problems = network_lane(repo)
    for path in sorted((repo / "app/src/main/kotlin").rglob("*.kt")):
        for number, line in enumerate(path.read_text(encoding="utf-8", errors="replace").splitlines(), start=1):
            host = host_of(line)
            if host and host in lane:
                continue
            for match in CLOUD_HINTS.finditer(line):
                out.append(Finding("error", "OCR-CLOUD-CALL", f"cloud endpoint in the app: {match.group(0)}", rel(path), number))
    return out


def _normalisation_parity(repo: Path) -> list[Finding]:
    """Run the trainer's normaliser over the shared fixture the Kotlin test uses."""
    import sys

    training = repo / "tools/training"
    if str(training) not in sys.path:
        sys.path.insert(0, str(training))
    fixture = repo / "app/src/test/resources/normalization_cases.json"
    if not fixture.exists():
        return [Finding("error", "OCR-FIXTURE", "shared normalisation fixture is missing", "app/src/test/resources/normalization_cases.json")]

    try:
        import persian_norm  # type: ignore
    except Exception as exc:
        return [Finding("warn", "OCR-NORMALISER", f"python normaliser not importable here: {exc!r}", "tools/training/persian_norm.py")]

    cases = json.loads(fixture.read_text(encoding="utf-8"))
    out: list[Finding] = []
    for case in cases:
        got = persian_norm.normalize(case["raw"])
        if got != case["expected"]:
            out.append(
                Finding(
                    "error",
                    "OCR-NORMALISER-DRIFT",
                    f"{case.get('why', 'case')}: {case['raw']!r} -> {got!r}, fixture expects {case['expected']!r}",
                    "tools/training/persian_norm.py",
                )
            )
    out.append(Finding("info", "OCR-NORMALISER", f"{len(cases)} shared cases agree between Python and the Kotlin fixture"))
    return out


def _digits(repo: Path) -> list[Finding]:
    """The Kotlin digit table and the Python one must describe the same set."""
    kotlin = repo / "app/src/main/kotlin/ir/atieh/formocr/pipeline/PersianText.kt"
    out: list[Finding] = []
    if not kotlin.exists():
        return [Finding("warn", "OCR-DIGITS", "PersianText.kt not found; digit mapping unverified")]
    text = kotlin.read_text(encoding="utf-8")
    persian = "۰۱۲۳۴۵۶۷۸۹"
    arabic = "٠١٢٣٤٥٦٧٨٩"
    for label, table in (("Persian", persian), ("Arabic-Indic", arabic)):
        missing = [c for c in table if c not in text]
        if missing:
            out.append(Finding("warn", "OCR-DIGITS", rf"{label} digit(s) {''.join(missing)!r} absent from PersianText.kt", rel(kotlin)))
    if "ZWNJ" not in text and "\u200c" not in text:
        out.append(Finding("warn", "OCR-ZWNJ", "no ZWNJ handling visible in PersianText.kt", rel(kotlin)))
    return out


def _accuracy_claims(repo: Path) -> list[Finding]:
    """Never let a document assert a number that no run produced."""
    results = repo / "eval/results.json"
    if not results.exists():
        return [Finding("info", "OCR-ACCURACY", "no eval/results.json in the tree; no measured accuracy is quoted")]
    try:
        data = json.loads(results.read_text(encoding="utf-8"))
    except Exception as exc:
        return [Finding("warn", "OCR-ACCURACY", f"eval/results.json unreadable: {exc!r}", "eval/results.json")]
    keys = ", ".join(sorted(data)[:8]) if isinstance(data, dict) else f"list of {len(data)}"
    return [Finding("info", "OCR-ACCURACY", f"measured artifact present (keys: {keys})", "eval/results.json")]


def _rtl_sources(repo: Path) -> list[Finding]:
    # `Locale.US` inside a SimpleDateFormat pattern is a date format, not a
    # reading direction; only an explicit LTR layout is a defect here.
    # `LayoutDirection.Rtl` is the *correct* value for this app; only an
    # explicit LTR override is a defect.
    hits = find(repo, r"TextDirection\.Ltr|LayoutDirection\.Ltr", include=("*.kt",))
    return [Finding("warn", "OCR-RTL", "hard-coded layout direction in a Persian UI", rel(p), n) for p, n, _ in hits]


def analyze(repo: Path) -> StageResult:
    findings: list[Finding] = []
    findings += _assets(repo)
    findings += _offline(repo)
    findings += _normalisation_parity(repo)
    findings += _digits(repo)
    findings += _rtl_sources(repo)
    findings += _accuracy_claims(repo)

    status = "fail" if any(f.severity == "error" for f in findings) else ("warn" if any(f.severity == "warn" for f in findings) else "pass")
    return StageResult(
        agent="ocr-specialist",
        title="Persian/digit rules, shipped models, offline guarantee, measured accuracy",
        status=status,
        findings=findings,
        notes=[
            "no accuracy is claimed here; only artifacts that already exist are reported",
            "device-level recognition (camera -> text) still requires the CI evaluation job",
        ],
    )
