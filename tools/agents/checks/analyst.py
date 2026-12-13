"""Code Analyst agent.

Responsibilities (docs/AGENT-SYSTEM.md §2A):
  * structural weaknesses -- oversized files, duplicated blocks, dead ends
  * unfinished work -- TODO/FIXME markers, `error("not implemented")` stubs
  * dependency and configuration sanity

Everything here is static: it reads the tree, never builds it.  That is what
makes it usable when no JDK is present and when CI is unavailable.
"""

from __future__ import annotations

import hashlib
import re
from collections import defaultdict
from pathlib import Path

from agentlib import (Finding, MANIFEST, SECURITY_CONFIG, StageResult, kotlin_sources, network_lane,
                      network_uses, rel, strip_strings_and_comments)

# A file this size is not automatically wrong, but at 900+ lines a Compose
# screen stops being reviewable in one pass and tends to accumulate state that
# nobody can see.  Reported as a warning, never as a failure.
BIG_FILE = 900
SHINGLE = 40  # lines; long enough that boilerplate imports never collide


def _unfinished(repo: Path) -> list[Finding]:
    pattern = re.compile(r"\b(TODO|FIXME|XXX|HACK)\b|not implemented|NotImplementedError|TODO\(")
    out: list[Finding] = []
    for path in list(kotlin_sources(repo)) + sorted((repo / "tools").rglob("*.py")):
        code = strip_strings_and_comments(path.read_text(encoding="utf-8", errors="replace"))
        for number, line in enumerate(code.splitlines(), start=1):
            if pattern.search(line):
                out.append(Finding("warn", "ANALYST-UNFINISHED", line.strip()[:120], rel(path), number))
    return out


def _oversized(repo: Path) -> list[Finding]:
    out: list[Finding] = []
    for path in kotlin_sources(repo):
        count = len(path.read_text(encoding="utf-8", errors="replace").splitlines())
        if count >= BIG_FILE:
            out.append(
                Finding(
                    "warn",
                    "ANALYST-LARGE-FILE",
                    f"{count} lines; consider splitting screen, state and drawing code",
                    rel(path),
                )
            )
    return out


def _duplicates(repo: Path) -> list[Finding]:
    """Find long identical code blocks shared by two files.

    Compose screens legitimately look alike, so this reports *exact* duplicated
    runs of SHINGLE consecutive non-trivial lines and leaves the judgement to a
    reviewer.  Same-file repetition is ignored: a `Spacer` sequence repeated
    inside one screen is a style choice, not shared logic.
    """
    index: dict[str, list[tuple[Path, int]]] = defaultdict(list)
    for path in kotlin_sources(repo):
        code = strip_strings_and_comments(path.read_text(encoding="utf-8", errors="replace"))
        lines = [l.strip() for l in code.splitlines()]
        for start in range(0, max(0, len(lines) - SHINGLE)):
            window = [l for l in lines[start : start + SHINGLE] if l]
            if len(window) < SHINGLE // 2:
                continue
            digest = hashlib.sha256("\n".join(window).encode()).hexdigest()[:16]
            index[digest].append((path, start + 1))

    out: list[Finding] = []
    seen: set[tuple[str, str]] = set()
    for places in index.values():
        files = {p for p, _ in places}
        if len(files) < 2:
            continue
        ordered = sorted(places, key=lambda item: rel(item[0]))
        pair = (rel(ordered[0][0]), rel(ordered[1][0]))
        if pair in seen:
            continue
        seen.add(pair)
        out.append(
            Finding(
                "info",
                "ANALYST-DUPLICATE-BLOCK",
                f"{SHINGLE}-line block identical to {pair[1]}:{ordered[1][1]}",
                pair[0],
                ordered[0][1],
            )
        )
    return out


def _dependencies(repo: Path) -> list[Finding]:
    build = repo / "app/build.gradle.kts"
    text = build.read_text(encoding="utf-8")
    out: list[Finding] = []

    coords = re.findall(r'(?:implementation|api|ksp|testImplementation|androidTestImplementation|debugImplementation|coreLibraryDesugaring)\("([^"]+)"\)', text)
    seen: dict[str, str] = {}
    for coord in coords:
        parts = coord.split(":")
        if len(parts) < 3:
            continue
        key, version = f"{parts[0]}:{parts[1]}", parts[2]
        if key in seen and seen[key] != version:
            out.append(Finding("error", "ANALYST-VERSION-CONFLICT", f"{key} pinned to both {seen[key]} and {version}", "app/build.gradle.kts"))
        seen[key] = version

    if 'platform("androidx.compose:compose-bom' in text:
        for coord in coords:
            if coord.startswith("androidx.compose") and coord.count(":") == 1:
                continue
        out.append(Finding("info", "ANALYST-COMPOSE-BOM", f"{len(coords)} declared coordinates; Compose versions come from the BOM", "app/build.gradle.kts"))

    # The project policy is one OCR engine per job and no cloud calls; a new
    # inference runtime is a deliberate decision, not a drive-by dependency.
    runtimes = sorted({p[0] for c in coords if (p := c.split(":"))[0] not in {"androidx.core", "androidx.compose", "androidx.lifecycle", "androidx.camera", "androidx.room", "androidx.navigation", "androidx.documentfile", "androidx.exifinterface", "androidx.activity", "androidx.test"} and p[0] != "junit"})
    out.append(Finding("info", "ANALYST-RUNTIMES", "non-AndroidX dependencies: " + ", ".join(runtimes), "app/build.gradle.kts"))
    return out


def _invariants(repo: Path) -> list[Finding]:
    out: list[Finding] = []
    # The invariant is the *lane*, not the absence of sockets: the app may reach
    # the user's own GitHub repository and nothing else, over TLS.  A tree that
    # asks for INTERNET without that pin (or with a wider one) is the error.
    ok, hosts, problems = network_lane(repo)
    if not ok:
        out.append(Finding("error", "ANALYST-INTERNET", "; ".join(problems), MANIFEST))
    elif hosts:
        out.append(Finding("info", "ANALYST-NETWORK", "network lane pinned to " + ", ".join(hosts), SECURITY_CONFIG))
        outside = [(rel(path), number, host) for path, number, _url, host in network_uses(repo) if host not in hosts]
        for where, number, host in outside:
            out.append(Finding("error", "ANALYST-NETWORK-HOST", f"{host} is outside the pinned lane", where, number))
    gradle = (repo / "app/build.gradle.kts").read_text(encoding="utf-8")
    for expected, why in (
        ('applicationId = "ir.atieh.formocr"', "application id must not change"),
        ("abiFilters += listOf(\"arm64-v8a\")", "only arm64 is shipped"),
        ("isMinifyEnabled = true", "release must stay minified"),
    ):
        if expected not in gradle:
            out.append(Finding("error", "ANALYST-IDENTITY", f"missing invariant: {expected} ({why})", "app/build.gradle.kts"))
    return out


def analyze(repo: Path) -> StageResult:
    findings: list[Finding] = []
    findings += _invariants(repo)
    findings += _unfinished(repo)
    findings += _oversized(repo)
    findings += _duplicates(repo)
    findings += _dependencies(repo)

    status = "fail" if any(f.severity == "error" for f in findings) else ("warn" if any(f.severity == "warn" for f in findings) else "pass")
    files = len(kotlin_sources(repo))
    return StageResult(
        agent="code-analyst",
        title="structure, duplication, dependencies, identity invariants",
        status=status,
        findings=findings,
        notes=[f"{files} Kotlin sources scanned", "static analysis only; no compilation"],
    )
