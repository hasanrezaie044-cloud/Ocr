"""Build and Release agent.

Responsibilities (docs/AGENT-SYSTEM.md §2G): SDK/dependency compatibility, the
signing contract, and honest reporting of artifacts.

This agent has two halves:

  * invariants -- always runnable, checks AGP/Kotlin/compileSdk/minSdk against
    the values the project shipped and were tested with;
  * evidence -- reads what CI actually produced.  A green claim in a document is
    not evidence; a run record or an APK on disk is.  When neither exists the
    agent says so instead of guessing.
"""

from __future__ import annotations

import json
import re
from pathlib import Path

from agentlib import Finding, StageResult, have, rel, run

EXPECTED = {
    "compileSdk": "35",
    "minSdk": "26",
    "targetSdk": "35",
    "agp": "8.7.3",
    "kotlin": "2.0.21",
    "jvmTarget": "17",
}


def _toolchain(repo: Path) -> list[Finding]:
    out: list[Finding] = []
    gradle = (repo / "app/build.gradle.kts").read_text(encoding="utf-8")
    root = (repo / "build.gradle.kts").read_text(encoding="utf-8")

    for key, value in (("compileSdk", EXPECTED["compileSdk"]), ("minSdk", EXPECTED["minSdk"]), ("targetSdk", EXPECTED["targetSdk"])):
        match = re.search(rf"{key}\s*=\s*(\d+)", gradle)
        if not match:
            out.append(Finding("error", "BUILD-SDK", f"{key} not declared", "app/build.gradle.kts"))
        elif match.group(1) != value:
            out.append(Finding("warn", "BUILD-SDK", f"{key} is {match.group(1)}, tested value was {value}", "app/build.gradle.kts"))

    match = re.search(r'com\.android\.application"\)\s*version\s*"([^"]+)"', root)
    if match and match.group(1) != EXPECTED["agp"]:
        out.append(Finding("warn", "BUILD-AGP", f"AGP {match.group(1)} differs from the tested {EXPECTED['agp']}", "build.gradle.kts"))
    match = re.search(r'kotlin\.android"\)\s*version\s*"([^"]+)"', root)
    if match and match.group(1) != EXPECTED["kotlin"]:
        out.append(Finding("warn", "BUILD-KOTLIN", f"Kotlin {match.group(1)} differs from the tested {EXPECTED['kotlin']}", "build.gradle.kts"))
    if f'jvmTarget = "{EXPECTED["jvmTarget"]}"' not in gradle:
        out.append(Finding("warn", "BUILD-JVM", "jvmTarget is not 17", "app/build.gradle.kts"))

    wrapper = repo / "gradle/wrapper/gradle-wrapper.properties"
    if wrapper.exists():
        found = re.search(r"gradle-([0-9.]+)-(all|bin)\.zip", wrapper.read_text(encoding="utf-8"))
        if found:
            out.append(Finding("info", "BUILD-WRAPPER", f"Gradle {found.group(1)}"))
    return out


def _signing(repo: Path) -> list[Finding]:
    out: list[Finding] = []
    gradle = (repo / "app/build.gradle.kts").read_text(encoding="utf-8")
    bundled = repo / "keystore/formocr-release.p12"
    if bundled.exists():
        out.append(Finding("info", "BUILD-SIGNING", f"bundled distribution key present ({bundled.stat().st_size} bytes); updates install in place"))
    elif "debug.keystore" not in gradle:
        out.append(Finding("warn", "BUILD-SIGNING", "no bundled key and no debug fallback: the release APK may be unsigned"))
    workflow = (repo / ".github/workflows/android.yml").read_text(encoding="utf-8")
    for gate, why in (
        ("apksigner", "the APK signature is verified in CI"),
        ("assets/tessdata/fas.traineddata", "the Persian traineddata must be inside the APK"),
        ("lib/arm64-v8a", "the native OCR libraries must be inside the APK"),
        ("android.permission.INTERNET", "CI asserts the app cannot reach the network"),
    ):
        if gate not in workflow:
            out.append(Finding("warn", "BUILD-GATE", f"CI no longer checks: {why}", ".github/workflows/android.yml"))
    return out


def _evidence(repo: Path) -> tuple[list[Finding], bool]:
    out: list[Finding] = []
    apks = sorted(p for p in (repo / "app/build/outputs/apk").rglob("*.apk")) if (repo / "app/build").exists() else []
    verification = repo / "RELEASE-VERIFICATION.md"
    has_record = verification.exists() and verification.stat().st_size > 0
    if apks:
        for apk in apks:
            out.append(Finding("info", "BUILD-APK", f"{rel(apk)} ({apk.stat().st_size} bytes)"))
    if has_record:
        first = [l for l in verification.read_text(encoding="utf-8").splitlines() if l.strip()][:1]
        out.append(Finding("info", "BUILD-EVIDENCE", f"RELEASE-VERIFICATION.md present: {first[0][:100] if first else ''}"))
    if not apks and not has_record:
        out.append(Finding("warn", "BUILD-NO-EVIDENCE", "no APK and no verification record in this checkout; the build was not verified here"))
    return out, bool(apks)


def _gradle_build(repo: Path) -> list[Finding]:
    if not have("java"):
        return [Finding("warn", "BUILD-NO-JDK", "no JDK here; assembleRelease was left to CI")]
    code, output = run(["./gradlew", "--no-daemon", "-q", "assembleRelease"], timeout=1700)
    if code != 0:
        return [Finding("error", "BUILD-ASSEMBLE", "assembleRelease failed: " + "\n".join(output.strip().splitlines()[-4:])[:400])]
    return [Finding("info", "BUILD-ASSEMBLE", "assembleRelease succeeded")]


def verify(repo: Path, run_build: bool = False) -> StageResult:
    findings: list[Finding] = []
    findings += _toolchain(repo)
    findings += _signing(repo)
    evidence, has_apk = _evidence(repo)
    findings += evidence
    if run_build:
        findings += _gradle_build(repo)

    status = "fail" if any(f.severity == "error" for f in findings) else ("warn" if any(f.severity == "warn" for f in findings) else "pass")
    if has_apk:
        notes = ["build executed here" if run_build else "APK present in this checkout"]
    elif (repo / "RELEASE-VERIFICATION.md").exists():
        notes = ["CI verification record present; no APK is kept in the tree (binaries are release artifacts)"]
    else:
        notes = ["no build evidence in this checkout; run the CI workflow before claiming a build"]
    return StageResult(agent="build-release", title="toolchain, signing, CI gates, artifact evidence", status=status, findings=findings, notes=notes)
