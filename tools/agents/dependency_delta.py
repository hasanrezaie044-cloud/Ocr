"""Dependency delta gate — the offline stand-in for `dependency-review-action`.

`actions/dependency-review-action` needs the repository's **dependency graph**,
which is a repository setting this project's tooling cannot change.  When it is
off, that check fails with "Dependency review is not supported on this
repository" and a pull request is blocked by a missing entitlement rather than by
a problem in the change.

This script does the part that matters here and needs nothing from GitHub: it
reads the dependency manifests at the base commit and at HEAD, and reports what a
pull request adds, removes or re-versions.  The rules match the project policy:

  * a **new** runtime coordinate is a decision, not a drive-by (fails);
  * a **major** version change of the Android toolchain (AGP, Kotlin, KSP) or of
    either OCR runtime (fails);
  * patch/minor bumps are reported and allowed — CI builds and tests them;
  * removals are reported (a removed engine is a regression to check by hand).

Usage:
    python3 tools/agents/dependency_delta.py --base origin/main
    python3 tools/agents/dependency_delta.py --base "$BASE_SHA" --head HEAD
"""

from __future__ import annotations

import argparse
import os
import re
import subprocess
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from agentlib import REPO_ROOT, run  # noqa: E402

MANIFESTS = ("app/build.gradle.kts", "build.gradle.kts", "settings.gradle.kts", "gradle.properties")

# A new coordinate from one of these groups is routine; anything outside is
# treated as a deliberate decision that a reviewer must see.
TRUSTED_GROUPS = (
    "androidx.",
    "com.google.android.material",
    "junit",
    "org.jetbrains.kotlinx",
)

# A recorded decision lives in version control next to the code it affects: one
# line per coordinate, with the reason a reviewer accepted it.  A pr that adds a
# coordinate outside the trusted groups must either cite an existing line here or
# add one, so the answer to "why is this dependency here" is a diff, not a memory.
DECISIONS = ("docs/DEPENDENCY-DECISIONS.md",)

# `- com.example:thing 1.2.3 - because ...` (the dash before the reason may be an
# ASCII or a Persian one; the reason itself is free text up to the end of line).
DECISION_LINE = re.compile(r"^\s*-\s*`?([A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+)`?\s+v?([0-9][^\s]*)?\s+[-–—]\s*(\S.*)$")

# Dependency coordinates whose major version is a migration, not a bump.
TOOLCHAIN = (
    "com.android.tools.build",
    "org.jetbrains.kotlin",
    "com.google.devtools.ksp",
    "com.microsoft.onnxruntime",
    "cz.adaptech.tesseract4android",
)

CONFIG = re.compile(
    r'(implementation|api|ksp|testImplementation|androidTestImplementation|debugImplementation|coreLibraryDesugaring|classpath)\("([^"]+)"\)'
)
PLUGIN_VERSION = re.compile(r'id\("([^"]+)"\)\s*version\s*"([^"]+)"')


def coordinates(text: str) -> dict[str, str]:
    found: dict[str, str] = {}
    for match in CONFIG.finditer(text):
        parts = match.group(2).split(":")
        if len(parts) >= 3:
            found[f"{parts[0]}:{parts[1]}"] = parts[2]
    for match in PLUGIN_VERSION.finditer(text):
        found[f"plugin:{match.group(1)}"] = match.group(2)
    return found


def read(repo: Path, revision: str, path: str) -> str:
    code, out = run(["git", "show", f"{revision}:{path}"], cwd=repo, timeout=30)
    return out if code == 0 else ""


def classify(old: str, new: str) -> str:
    def numbers(v: str) -> list[int]:
        return [int(n) for n in re.findall(r"\d+", v)]

    a, b = numbers(old), numbers(new)
    if not a or not b:
        return "changed"
    for index in range(min(len(a), len(b))):
        if a[index] != b[index]:
            return {0: "major", 1: "minor", 2: "patch"}.get(index, "patch")
    return "changed"


def decisions(repo: Path) -> dict[str, tuple[str, str]]:
    """`{coordinate: (version, reason)}` from the recorded decisions."""
    out: dict[str, tuple[str, str]] = {}
    for name in DECISIONS:
        path = repo / name
        if not path.exists():
            continue
        for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
            match = DECISION_LINE.match(line)
            if match:
                out[match.group(1)] = (match.group(2) or "", match.group(3).strip())
    return out


def decided(coordinate: str, version: str, recorded: dict[str, tuple[str, str]]) -> str | None:
    """The reason this coordinate was accepted, if it still applies."""
    if coordinate not in recorded:
        return None
    pinned, reason = recorded[coordinate]
    if not pinned:
        return reason
    # A major bump of an accepted coordinate is a new decision, not the old one.
    want, have = pinned.split(".")[0], version.split(".")[0]
    return reason if want == have else None


def trusted(coordinate: str) -> bool:
    return coordinate.startswith(TRUSTED_GROUPS) or coordinate.startswith("plugin:org.jetbrains.kotlin")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--base", required=True, help="revision to compare against (sha or ref)")
    parser.add_argument("--head", default="HEAD")
    parser.add_argument("--repo", default=str(REPO_ROOT))
    parser.add_argument("--allow-new", action="append", default=[], help="coordinate a PR is allowed to add (repeatable)")
    args = parser.parse_args(argv)

    repo = Path(args.repo)
    before: dict[str, str] = {}
    after: dict[str, str] = {}
    for manifest in MANIFESTS:
        before.update(coordinates(read(repo, args.base, manifest)))
        after.update(coordinates(read(repo, args.head, manifest)))

    if not before and not after:
        print("no dependency manifests could be read; nothing to compare")
        return 0

    added = sorted(set(after) - set(before))
    removed = sorted(set(before) - set(after))
    changed = sorted(k for k in set(before) & set(after) if before[k] != after[k])

    violations: list[str] = []
    notes: list[str] = []

    allowed_new = {c for c in args.allow_new}
    recorded = decisions(repo)
    for coordinate in added:
        if trusted(coordinate) or coordinate in allowed_new:
            notes.append(f"added (routine): `{coordinate}` {after[coordinate]}")
            continue
        reason = decided(coordinate, after[coordinate], recorded)
        if reason:
            notes.append(f"added (decided): `{coordinate}` {after[coordinate]} - {reason}")
        else:
            violations.append(f"new dependency `{coordinate}` {after[coordinate]} - needs a reviewer decision")

    for coordinate in removed:
        notes.append(f"removed: `{coordinate}` (was {before[coordinate]}) - check nothing still uses it")

    for coordinate in changed:
        kind = classify(before[coordinate], after[coordinate])
        entry = f"{coordinate}: {before[coordinate]} -> {after[coordinate]} ({kind})"
        if kind == "major" and coordinate.startswith(TOOLCHAIN):
            violations.append(f"toolchain major bump: {entry}")
        else:
            notes.append(entry)

    lines = ["## Dependency delta", "", f"Base `{args.base}` → head `{args.head}`", ""]
    lines.append(f"- {len(added)} added, {len(removed)} removed, {len(changed)} version change(s)")
    if notes:
        lines.append("")
        lines += [f"- {n}" for n in notes]
    if violations:
        lines += ["", "### Requires a decision", ""]
        lines += [f"- ❌ {v}" for v in violations]
    else:
        lines += ["", "No new runtime dependency and no toolchain major bump."]
    report = "\n".join(lines)

    print(report)
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as handle:
            handle.write(report + "\n")

    return 1 if violations else 0


if __name__ == "__main__":
    raise SystemExit(main())
