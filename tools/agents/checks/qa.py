"""QA and Testing agent.

Responsibilities (docs/AGENT-SYSTEM.md §2E): run what can run, and say plainly
what could not.  Two tiers exist on purpose:

  * Kotlin unit tests need the Android toolchain.  They run in CI (the `build`
    job of .github/workflows/android.yml) and locally only when a JDK and the
    Gradle wrapper cache are present.
  * The training/evaluation tests are plain Python.  They run everywhere, and
    they are the ones that guard Persian normalisation.

The agent never invents a result: a missing toolchain becomes
`status="unavailable"` with the reason, which the coordinator then reports.
"""

from __future__ import annotations

from pathlib import Path

from agentlib import Finding, StageResult, have, rel, run

GWT = "./gradlew"


def _test_inventory(repo: Path) -> list[Finding]:
    out: list[Finding] = []
    kotlin_tests = sorted((repo / "app/src/test/kotlin").rglob("*Test.kt"))
    android_tests = sorted((repo / "app/src/androidTest/kotlin").rglob("*Test.kt"))
    python_tests = sorted(p for p in (repo / "tools").rglob("test_*.py"))
    out.append(Finding("info", "QA-INVENTORY", f"{len(kotlin_tests)} Kotlin unit tests, {len(android_tests)} instrumentation tests, {len(python_tests)} Python test modules"))
    if not kotlin_tests:
        out.append(Finding("warn", "QA-NO-TESTS", "no Kotlin unit tests found"))
    # A tool added without a test is a claim without evidence.
    for tool in sorted(p for p in (repo / "tools/agents/checks").glob("*.py") if not p.name.startswith("__")):
        stem = tool.stem
        covered = any(stem in p.read_text(encoding="utf-8", errors="replace") for p in python_tests)
        if not covered:
            out.append(Finding("warn", "QA-UNCOVERED-TOOL", f"{rel(tool)} has no test mention", rel(tool)))
    return out


def _python_tests(repo: Path) -> tuple[list[Finding], str]:
    out: list[Finding] = []
    training = repo / "tools/training"
    if not training.exists():
        return out, "training tool chain absent"
    code, output = run(["python3", "-m", "pytest", "-q", "-m", "not slow", "--maxfail=3"], cwd=training, timeout=600)
    if code == 127:
        return [Finding("warn", "QA-PYTEST-MISSING", "pytest is not installed here; training tests were not executed")], "pytest unavailable"
    out.append(Finding("info" if code == 0 else "error", "QA-PYTHON-TESTS", f"pytest exit {code}"))
    tail = "\n".join(output.strip().splitlines()[-3:])
    out.append(Finding("info", "QA-PYTHON-TAIL", tail.replace("\n", " | ")[:300]))
    return out, f"pytest exit {code}"


def _agent_tests(repo: Path) -> list[Finding]:
    code, output = run(["python3", "-m", "unittest", "discover", "-s", "tools/agents/tests", "-t", "."], timeout=300)
    return [Finding("error" if code else "info", "QA-AGENT-TESTS", f"agent-system self tests exit {code}: " + output.strip().splitlines()[-1] if output.strip() else f"exit {code}")]


def _kotlin_tests(repo: Path) -> tuple[list[Finding], bool, str]:
    if not have("java"):
        return [Finding("warn", "QA-NO-JDK", "no JDK here, so Kotlin unit tests were not executed; CI runs them")], False, "no JDK"
    code, output = run([GWT, "--no-daemon", "-q", "testDebugUnitTest"], timeout=1500)
    if code != 0:
        tail = "\n".join(output.strip().splitlines()[-5:])
        return [Finding("error", "QA-KOTLIN-TESTS", f"gradle exit {code}: {tail[:400]}")], True, f"gradle exit {code}"
    return [Finding("info", "QA-KOTLIN-TESTS", "testDebugUnitTest passed")], True, "gradle exit 0"


def test(repo: Path) -> StageResult:
    findings = _test_inventory(repo)
    python_findings, python_note = _python_tests(repo)
    findings += python_findings
    findings += _agent_tests(repo)
    kotlin_findings, kotlin_ran, kotlin_note = _kotlin_tests(repo)
    findings += kotlin_findings

    errors = [f for f in findings if f.severity == "error"]
    warns = [f for f in findings if f.severity == "warn"]
    status = "fail" if errors else ("warn" if warns else "pass")
    return StageResult(
        agent="qa-testing",
        title="unit tests, training tests, agent self-tests",
        status=status,
        findings=findings,
        notes=[f"python: {python_note}", f"kotlin: {kotlin_note}", "kotlin executed" if kotlin_ran else "kotlin deferred to CI"],
    )
