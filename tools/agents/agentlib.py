"""Shared primitives for the offline agent system.

Every agent in this repository is a *check*, not a language model.  A check is a
pure-ish function over the working tree that produces findings with a file, a
line and an explanation.  That is deliberate: the multi-agent workflow must keep
producing evidence when Copilot, CodeQL's cloud service, or any other hosted
service is unavailable, rate-limited, or unsubscribed -- which is the normal
state of affairs for this project (see docs/AGENT-SYSTEM.md).

Nothing here imports a third-party package, so the whole system runs on a bare
`python3` as well as on the GitHub runner.
"""

from __future__ import annotations

import os
import re
import shutil
import subprocess
import sys
from dataclasses import dataclass, field
from pathlib import Path
from typing import Callable, Iterable, Sequence

REPO_ROOT = Path(__file__).resolve().parents[2]

# Findings are ordered: "error" fails the run, "warn" is reported and left for a
# human, "info" is context that belongs in the report but is not a defect.
SEVERITIES = ("error", "warn", "info")
_RANK = {"error": 0, "warn": 1, "info": 2}


@dataclass(frozen=True)
class Finding:
    severity: str
    code: str
    message: str
    path: str | None = None
    line: int | None = None

    def format(self) -> str:
        where = ""
        if self.path:
            where = f" ({self.path}{':' + str(self.line) if self.line else ''})"
        return f"[{self.severity.upper()}] {self.code}: {self.message}{where}"


@dataclass
class StageResult:
    """What one agent produced.

    `status` is one of:
      pass        -- the agent ran and found nothing above "info"
      warn        -- the agent ran and found at least one "warn"
      fail        -- the agent ran and found at least one "error"
      unavailable -- the agent could not run here (missing tool, no JVM, ...)
      fallback    -- the agent was unavailable and the coordinator ran its
                     reduced, dependency-free checks instead
    """

    agent: str
    title: str
    status: str
    findings: list[Finding] = field(default_factory=list)
    notes: list[str] = field(default_factory=list)
    # Which agent actually did the work.  Normally this equals `agent`; it
    # differs when the coordinator took over (see docs/AGENT-SYSTEM.md).
    performed_by: str = ""
    duration_s: float = 0.0

    def __post_init__(self) -> None:
        if not self.performed_by:
            self.performed_by = "main-agent (coordinator)" if self.status == "fallback" else self.agent

    def count(self, severity: str) -> int:
        return sum(1 for f in self.findings if f.severity == severity)

    @property
    def blocking(self) -> bool:
        return self.status == "fail"

    def sorted_findings(self) -> list[Finding]:
        return sorted(self.findings, key=lambda f: (_RANK.get(f.severity, 9), f.code, f.path or "", f.line or 0))


def find(repo: Path, pattern: str, *, include: Sequence[str] = ("*.kt",), exclude_dirs: Iterable[str] = ()) -> list[tuple[Path, int, str]]:
    """grep-like search that returns (path, 1-based line, line text)."""
    rx = re.compile(pattern)
    hits: list[tuple[Path, int, str]] = []
    skip = {".git", "build", ".gradle", "__pycache__", ".venv", "node_modules", *exclude_dirs}
    for glob in include:
        for path in repo.rglob(glob):
            if any(part in skip for part in path.parts):
                continue
            try:
                lines = path.read_text(encoding="utf-8", errors="replace").splitlines()
            except OSError:
                continue
            for number, text in enumerate(lines, start=1):
                if rx.search(text):
                    hits.append((path, number, text))
    return hits


def rel(path: Path) -> str:
    try:
        return path.resolve().relative_to(REPO_ROOT).as_posix()
    except ValueError:
        return path.as_posix()


def have(tool: str) -> bool:
    return shutil.which(tool) is not None


def run(cmd: Sequence[str], *, cwd: Path | None = None, timeout: int = 300, env: dict[str, str] | None = None) -> tuple[int, str]:
    """Run a command and return (exit code, combined output).  Never raises."""
    merged = {**os.environ, **(env or {})}
    try:
        proc = subprocess.run(
            list(cmd),
            cwd=str(cwd or REPO_ROOT),
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            timeout=timeout,
            env=merged,
            text=True,
            errors="replace",
        )
        return proc.returncode, proc.stdout
    except FileNotFoundError:
        return 127, f"{cmd[0]}: not found"
    except subprocess.TimeoutExpired as exc:
        return 124, f"{' '.join(cmd)}: timed out after {timeout}s\n{(exc.stdout or '')[-2000:]}"
    except OSError as exc:  # pragma: no cover - platform oddities
        return 126, f"{' '.join(cmd)}: {exc}"


def kotlin_sources(repo: Path) -> list[Path]:
    base = repo / "app/src/main/kotlin"
    return sorted(p for p in base.rglob("*.kt") if "build" not in p.parts)


def strip_strings_and_comments(text: str) -> str:
    """Blank out literals and comments so regex scans see code only.

    A naive regex over Kotlin is wrong often enough to matter: `PictureAsPdf`
    inside a string, `*/` inside a comment, or a `//` note about `/*` all change
    what a scan thinks it sees.  This keeps line numbering intact by replacing
    every removed character with a space.
    """
    out: list[str] = []
    i, n = 0, len(text)
    while i < n:
        ch = text[i]
        if text.startswith('"""', i):
            end = text.find('"""', i + 3)
            end = n if end < 0 else end + 3
            out.append(" " * (end - i))
            i = end
        elif ch == '"':
            j = i + 1
            while j < n:
                if text[j] == "\\":
                    j += 2
                    continue
                if text[j] == '"':
                    j += 1
                    break
                j += 1
            out.append(" " * (j - i))
            i = j
        elif text.startswith("//", i):
            j = text.find("\n", i)
            j = n if j < 0 else j
            out.append(" " * (j - i))
            i = j
        elif text.startswith("/*", i):
            depth, j = 1, i + 2
            while j < n and depth:
                if text.startswith("/*", j):
                    depth += 1
                    j += 2
                elif text.startswith("*/", j):
                    depth -= 1
                    j += 2
                else:
                    j += 1
            out.append("".join("\n" if c == "\n" else " " for c in text[i:j]))
            i = j
        else:
            out.append(ch)
            i += 1
    return "".join(out)


class Stage:
    """A named agent stage.

    `probe` decides whether the full agent can run here.  When it cannot, the
    coordinator runs `fallback`, which must never need anything beyond the
    Python standard library.
    """

    def __init__(
        self,
        agent: str,
        title: str,
        run_full: Callable[[Path], StageResult],
        probe: Callable[[], bool] | None = None,
        fallback: Callable[[Path, str], StageResult] | None = None,
        blocking: bool = True,
    ) -> None:
        self.agent = agent
        self.title = title
        self.run_full = run_full
        self.probe = probe or (lambda: True)
        self.fallback = fallback
        self.blocking = blocking

    def execute(self, repo: Path) -> StageResult:
        import time

        started = time.time()
        try:
            available = self.probe()
        except Exception as exc:  # pragma: no cover - defensive
            available, reason = False, f"probe raised {exc!r}"
        else:
            reason = "required tool or service is not available here"

        if available:
            try:
                result = self.run_full(repo)
            except Exception as exc:  # a check crash must not stop the pipeline
                result = StageResult(
                    agent=self.agent,
                    title=self.title,
                    status="fallback",
                    notes=[f"agent crashed: {exc!r}; coordinator took over"],
                )
                available = False
                reason = f"agent crashed: {exc!r}"
            else:
                result.duration_s = round(time.time() - started, 2)
                return result

        if self.fallback is not None:
            result = self.fallback(repo, reason)
            result.duration_s = round(time.time() - started, 2)
            return result

        result = StageResult(
            agent=self.agent,
            title=self.title,
            status="unavailable",
            notes=[f"skipped: {reason}"],
        )
        result.duration_s = round(time.time() - started, 2)
        return result


def print_findings(result: StageResult, stream=sys.stdout) -> None:
    print(f"== {result.agent}: {result.title}", file=stream)
    print(f"   status={result.status} performed_by={result.performed_by}", file=stream)
    for finding in result.sorted_findings():
        print("   " + finding.format(), file=stream)
    for note in result.notes:
        print(f"   note: {note}", file=stream)


def summarise(results: Sequence[StageResult]) -> dict[str, int]:
    totals: dict[str, int] = {"error": 0, "warn": 0, "info": 0}
    for result in results:
        for severity in SEVERITIES:
            totals[severity] += result.count(severity)
    totals["stages"] = len(results)
    totals["blocking_stages"] = sum(1 for r in results if r.blocking)
    totals["fallback_stages"] = sum(1 for r in results if r.status == "fallback")
    totals["unavailable_stages"] = sum(1 for r in results if r.status == "unavailable")
    return totals
