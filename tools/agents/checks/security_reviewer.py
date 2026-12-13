"""Independent Code Review agent (security half).

Responsibilities (docs/AGENT-SYSTEM.md §2F): secrets, exported components,
backup policy, release hardening, and dependency sourcing.  It stands in for
GitHub Copilot code review and CodeQL whenever those are unavailable, so it is
deliberately conservative: anything that looks like a credential is reported,
and the allow-list is explicit about why an exception is safe.
"""

from __future__ import annotations

import re
from pathlib import Path

from agentlib import MANIFEST, Finding, StageResult, network_lane, rel

SECRET_PATTERNS: list[tuple[str, re.Pattern[str]]] = [
    ("private-key-block", re.compile(r"-----BEGIN (?:RSA |EC |OPENSSH |PGP )?PRIVATE KEY-----")),
    ("aws-access-key", re.compile(r"\bAKIA[0-9A-Z]{16}\b")),
    ("github-token", re.compile(r"\bgh[pousr]_[A-Za-z0-9]{20,}\b")),
    ("slack-token", re.compile(r"\bxox[abprs]-[A-Za-z0-9-]{10,}\b")),
    ("openai-key", re.compile(r"\bsk-[A-Za-z0-9]{20,}\b")),
    ("google-api-key", re.compile(r"\bAIza[0-9A-Za-z_-]{35}\b")),
    ("generic-assignment", re.compile(r"(?i)\b(api[_-]?key|secret|token|password)\b\s*[:=]\s*\"([^\"\n]{12,})\"")),
]

# The bundled distribution keystore uses a documented placeholder password so a
# CI build is installable without secrets.  It is not a credential for anything
# else, and the file itself is a self-signed key committed on purpose.
ALLOWED_FRAGMENTS = (
    "formocr2026",
    "androiddebugkey",
    "storePassword = \"android\"",
    "keystore/formocr-release.p12",
)

SCAN_SUFFIXES = {".kt", ".kts", ".py", ".yml", ".yaml", ".json", ".properties", ".gradle", ".sh", ".md", ".xml"}
SKIP_DIRS = {".git", "build", ".gradle", "__pycache__", ".venv", "app/src/test/resources/bench"}


def _walk_files(repo: Path):
    for path in repo.rglob("*"):
        if not path.is_file() or path.suffix.lower() not in SCAN_SUFFIXES:
            continue
        parts = set(path.parts)
        if parts & {".git", "build", ".gradle", "__pycache__", ".venv"}:
            continue
        if path.stat().st_size > 2_000_000:
            continue
        yield path


def _secrets(repo: Path) -> list[Finding]:
    out: list[Finding] = []
    for path in _walk_files(repo):
        try:
            text = path.read_text(encoding="utf-8", errors="replace")
        except OSError:
            continue
        for number, line in enumerate(text.splitlines(), start=1):
            for name, rx in SECRET_PATTERNS:
                match = rx.search(line)
                if not match:
                    continue
                if any(fragment in line for fragment in ALLOWED_FRAGMENTS):
                    continue
                out.append(Finding("error", f"SEC-{name}", "possible credential in the tree", rel(path), number))
                break
    return out


def _manifest(repo: Path) -> list[Finding]:
    out: list[Finding] = []
    manifest_path = repo / MANIFEST
    manifest = manifest_path.read_text(encoding="utf-8") if manifest_path.exists() else ""
    if re.search(r'android:name="android\.permission\.INTERNET"', manifest):
        # 1.14.0 ships a single-host lane on purpose, so the permission itself is
        # not the finding; an unpinned or cleartext-permitting one is.
        ok, _hosts, problems = network_lane(repo)
        if not ok:
            for problem in problems:
                out.append(Finding("error", "SEC-INTERNET", problem, MANIFEST))
    if 'android:allowBackup="true"' in manifest:
        out.append(Finding("warn", "SEC-BACKUP", "allowBackup is true; form images and records would leave the device sandbox", "app/src/main/AndroidManifest.xml"))

    # An exported component with no permission is callable by every app on the
    # phone.  The share receiver and the launcher are the only intended ones.
    for block in re.finditer(r"<(activity|service|receiver|provider)\b(.*?)(/>|</\1>)", manifest, re.DOTALL):
        body = block.group(2)
        if 'android:exported="true"' not in body:
            continue
        name = re.search(r'android:name="([^"]+)"', body)
        label = name.group(1) if name else block.group(1)
        guarded = "android:permission=" in body
        expected = label.endswith(("MainActivity", "ShareReceiverActivity"))
        if not guarded and not expected:
            out.append(Finding("warn", "SEC-EXPORTED", f"exported component without a permission: {label}", "app/src/main/AndroidManifest.xml"))
        else:
            out.append(Finding("info", "SEC-EXPORTED", f"exported by design: {label}", "app/src/main/AndroidManifest.xml"))
    return out


def _gradle(repo: Path) -> list[Finding]:
    out: list[Finding] = []
    gradle = (repo / "app/build.gradle.kts").read_text(encoding="utf-8")
    if "isMinifyEnabled = true" not in gradle:
        out.append(Finding("error", "SEC-MINIFY", "release build is not minified", "app/build.gradle.kts"))
    if "isDebuggable" in gradle and "isDebuggable = true" in gradle:
        out.append(Finding("error", "SEC-DEBUGGABLE", "release build marked debuggable", "app/build.gradle.kts"))
    if "fallbackToDestructiveMigration" in gradle:
        out.append(Finding("warn", "SEC-MIGRATION", "destructive Room migration would drop user records", "app/build.gradle.kts"))
    settings = (repo / "settings.gradle.kts").read_text(encoding="utf-8")
    if "jitpack.io" in settings and "includeGroup" not in settings:
        out.append(Finding("warn", "SEC-REPO", "JitPack is reachable for every dependency, not just its own", "settings.gradle.kts"))
    for project in re.findall(r'include\("([^"]+)"\)', (repo / "app/build.gradle.kts").read_text(encoding="utf-8")):
        if project not in gradle:
            out.append(Finding("error", "SEC-MODULE", f"module {project} is compiled but not mentioned in the build file", "app/build.gradle.kts"))
    return out


def _proguard(repo: Path) -> list[Finding]:
    rules = repo / "app/proguard-rules.pro"
    if not rules.exists():
        return [Finding("warn", "SEC-PROGUARD", "no proguard rules file; JNI/ONNX entry points may be stripped", "app/proguard-rules.pro")]
    text = rules.read_text(encoding="utf-8", errors="replace")
    out: list[Finding] = []
    if "onnx" not in text.lower() and "tesseract" not in text.lower():
        out.append(Finding("warn", "SEC-PROGUARD", "no keep rule mentioning onnx/tesseract", "app/proguard-rules.pro"))
    return out


def review(repo: Path) -> StageResult:
    findings: list[Finding] = []
    findings += _secrets(repo)
    findings += _manifest(repo)
    findings += _gradle(repo)
    findings += _proguard(repo)

    status = "fail" if any(f.severity == "error" for f in findings) else ("warn" if any(f.severity == "warn" for f in findings) else "pass")
    return StageResult(
        agent="code-reviewer",
        title="secrets, exported components, release hardening, dependency sourcing",
        status=status,
        findings=findings,
        notes=["static review; a human still owns the final approval of a change"],
    )
