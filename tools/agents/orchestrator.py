"""Coordinator for the offline multi-agent workflow.

Usage
-----
    python3 tools/agents/orchestrator.py                 # every agent, no build
    python3 tools/agents/orchestrator.py --build         # also run assembleRelease
    python3 tools/agents/orchestrator.py --stage ocr     # one agent
    python3 tools/agents/orchestrator.py --json out.json --report-dir /tmp/reports

Exit codes
----------
    0  every blocking agent passed (warnings and informational notes allowed)
    1  at least one blocking agent found an error
    2  the coordinator itself failed (bad arguments, unwritable report dir)

The workflow is ordered as the project rule requires: analyse, OCR, UI, test,
review, build.  Any agent that cannot run here is replaced by the coordinator's
reduced check set -- recorded as `status=fallback` with the agent id and the
reason, so a report never claims work that did not happen.
"""

from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import platform
import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
sys.path.insert(0, str(HERE / "checks"))

from agentlib import REPO_ROOT, Stage, StageResult, print_findings, summarise  # noqa: E402
from checks import analyst, build_release, ocr_specialist, qa, security_reviewer, ui_designer  # noqa: E402


def _pytest_available() -> bool:
    try:
        import pytest  # noqa: F401
    except Exception:
        return False
    return True


def _java_available() -> bool:
    from agentlib import have

    return have("java")


def _qa_fallback(repo: Path, reason: str) -> StageResult:
    """What the coordinator can still do with no test runner: inventory + drift."""
    findings = qa._test_inventory(repo)  # noqa: SLF001 - same package by design
    findings.append(
        qa.Finding("warn", "QA-NOT-EXECUTED", f"tests were not executed here ({reason}); the CI `build` job is the runner of record")
    )
    return StageResult(
        agent="qa-testing",
        title="unit tests, training tests, agent self-tests",
        status="fallback",
        findings=findings,
        notes=[f"fallback reason: {reason}", "static inventory only; no test was executed"],
    )


def build_stages(run_build: bool) -> list[Stage]:
    return [
        Stage("code-analyst", "structure, duplication, dependencies, identity", analyst.analyze),
        Stage("ocr-specialist", "Persian rules, digits, models, offline guarantee", ocr_specialist.analyze),
        Stage("ui-ux-designer", "RTL, tokens, touch targets, labels", ui_designer.analyze),
        Stage(
            "qa-testing",
            "unit tests, training tests, agent self-tests",
            qa.test,
            probe=lambda: _pytest_available() or _java_available(),
            fallback=_qa_fallback,
        ),
        Stage("code-reviewer", "secrets, exported components, hardening", security_reviewer.review),
        Stage("build-release", "toolchain, signing, CI gates, artifacts", lambda repo: build_release.verify(repo, run_build=run_build)),
    ]


def _git(repo: Path, *args: str) -> str:
    try:
        out = subprocess.run(["git", *args], cwd=repo, capture_output=True, text=True, timeout=20)
        return out.stdout.strip()
    except Exception:
        return ""


def _environment() -> dict[str, str]:
    return {
        "python": platform.python_version(),
        "platform": platform.platform(),
        "ci": os.environ.get("GITHUB_ACTIONS", "false"),
        "run_id": os.environ.get("GITHUB_RUN_ID", "-"),
        "sha": os.environ.get("GITHUB_SHA", "")[:12] or _git(REPO_ROOT, "rev-parse", "--short", "HEAD"),
        "ref": os.environ.get("GITHUB_REF_NAME", "") or _git(REPO_ROOT, "rev-parse", "--abbrev-ref", "HEAD"),
    }


def _render_markdown(results: list[StageResult], env: dict[str, str], when: str) -> str:
    totals = summarise(results)
    lines: list[str] = []
    lines.append("# Agent run report")
    lines.append("")
    lines.append(f"- When: `{when}`")
    lines.append(f"- Ref: `{env['ref']}` @ `{env['sha']}`")
    lines.append(f"- Python {env['python']}, CI: `{env['ci']}`" + (f", run `{env['run_id']}`" if env["ci"] == "true" else ""))
    lines.append(
        f"- Totals: {totals['error']} error, {totals['warn']} warn, {totals['info']} info "
        f"across {totals['stages']} agents ({totals['fallback_stages']} fallback, {totals['unavailable_stages']} unavailable)"
    )
    lines.append("")
    lines.append("| # | Agent | Responsibility | Status | Performed by | E | W | I |")
    lines.append("|---|---|---|---|---|---|---|---|")
    badges = {"pass": "✅ pass", "warn": "⚠️ warn", "fail": "❌ fail", "fallback": "↩️ fallback", "unavailable": "⏭️ unavailable"}
    for i, result in enumerate(results, start=1):
        lines.append(
            f"| {i} | `{result.agent}` | {result.title} | {badges.get(result.status, result.status)} | "
            f"{result.performed_by} | {result.count('error')} | {result.count('warn')} | {result.count('info')} |"
        )
    lines.append("")

    for result in results:
        findings = result.sorted_findings()
        lines.append(f"## `{result.agent}` — {result.status}")
        lines.append("")
        if result.notes:
            for note in result.notes:
                lines.append(f"- {note}")
            lines.append("")
        shown = [f for f in findings if f.severity != "info"] or findings[:10]
        if not shown:
            lines.append("_No findings._")
        else:
            for finding in shown[:40]:
                where = f" — `{finding.path}`" + (f":{finding.line}" if finding.line else "") if finding.path else ""
                lines.append(f"- **{finding.severity}** `{finding.code}`: {finding.message}{where}")
        hidden = len(findings) - len(shown)
        if hidden > 0:
            lines.append(f"- _… {hidden} more informational finding(s) in the JSON report_")
        lines.append("")
    return "\n".join(lines) + "\n"


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Run the offline multi-agent workflow.")
    parser.add_argument("--stage", action="append", default=None, help="run only these agent ids (repeatable)")
    parser.add_argument("--build", action="store_true", help="also run ./gradlew assembleRelease when a JDK exists")
    parser.add_argument("--json", dest="json_path", default=None, help="write the machine-readable report here")
    parser.add_argument("--report-dir", default=str(REPO_ROOT / "agents/reports"), help="where to write latest.md")
    parser.add_argument("--quiet", action="store_true", help="do not echo findings to stdout")
    args = parser.parse_args(argv)

    try:
        stages = build_stages(args.build)
        if args.stage:
            wanted = {s.strip() for s in args.stage}
            unknown = wanted - {s.agent for s in stages}
            if unknown:
                print(f"unknown agent(s): {', '.join(sorted(unknown))}", file=sys.stderr)
                return 2
            stages = [s for s in stages if s.agent in wanted]

        results = [stage.execute(REPO_ROOT) for stage in stages]
        env = _environment()
        when = dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%d %H:%M:%SZ")

        if not args.quiet:
            for result in results:
                print_findings(result)
            totals = summarise(results)
            print(
                f"\n{totals['error']} error / {totals['warn']} warn / {totals['info']} info "
                f"across {totals['stages']} agents "
                f"({totals['fallback_stages']} fallback, {totals['unavailable_stages']} unavailable)"
            )

        payload = {
            "when": when,
            "environment": env,
            "totals": summarise(results),
            "stages": [
                {
                    "agent": r.agent,
                    "title": r.title,
                    "status": r.status,
                    "performed_by": r.performed_by,
                    "duration_s": r.duration_s,
                    "notes": r.notes,
                    "findings": [f.__dict__ for f in r.sorted_findings()],
                }
                for r in results
            ],
        }

        report_dir = Path(args.report_dir)
        report_dir.mkdir(parents=True, exist_ok=True)
        stamp = when.replace(":", "").replace("-", "").replace(" ", "-")
        (report_dir / "latest.md").write_text(_render_markdown(results, env, when), encoding="utf-8")
        (report_dir / f"run-{stamp}.json").write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")
        if args.json_path:
            Path(args.json_path).write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")

        summary_file = os.environ.get("GITHUB_STEP_SUMMARY")
        if summary_file:
            with open(summary_file, "a", encoding="utf-8") as handle:
                handle.write(_render_markdown(results, env, when))

        rotation = sorted(report_dir.glob("run-*.json"))
        for old in rotation[:-20]:
            old.unlink(missing_ok=True)

        return 1 if any(r.blocking for r in results) else 0
    except Exception as exc:  # pragma: no cover - coordinator-level failure
        print(f"coordinator failed: {exc!r}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
