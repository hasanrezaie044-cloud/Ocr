"""UI/UX Designer agent.

Responsibilities (docs/AGENT-SYSTEM.md §2C): Persian RTL, typography tokens,
touch targets, accessibility, and interfaces that actually respond.

The design system lives in `ui/theme/Tokens.kt`; this agent enforces that the
screens use it instead of inventing colours and sizes.  It never edits the OCR
engine -- a redesign task must not touch `pipeline/`.
"""

from __future__ import annotations

import re
from pathlib import Path

from agentlib import Finding, StageResult, rel

UI_DIR = Path("app/src/main/kotlin/ir/atieh/formocr/ui")
TOKEN_FILE = UI_DIR / "theme/Tokens.kt"

# Anything below 48dp is below the Android touch-target floor.
MIN_TOUCH_DP = 48
TOO_SMALL = re.compile(r"(?:Modifier\.)?size\((\d{1,2})\.dp\)")

# Strings that must never appear untranslated in a Persian screen.
ASCII_TEXT = re.compile(r'Text\(\s*"([ -~]{3,})"')
PERSIAN_RANGE = re.compile(r"[\u0600-\u06FF]")


def _hardcoded_colors(repo: Path) -> list[Finding]:
    out: list[Finding] = []
    for path in sorted((repo / UI_DIR).rglob("*.kt")):
        if path.parent.name == "theme":
            # Theme.kt *is* the palette; colours there are the definition, not drift.
            continue
        for number, line in enumerate(path.read_text(encoding="utf-8", errors="replace").splitlines(), start=1):
            for match in re.finditer(r"Color\(0x([0-9A-Fa-f]{8})\)", line):
                argb = match.group(1).upper()
                # Translucent tints and pure black/white are overlay technique,
                # not palette drift: a scrim over a live camera frame has to be
                # a colour value, and there is nothing to tokenise.
                if argb[:2] != "FF" or argb in {"FFFFFFFF", "FF000000"}:
                    continue
                out.append(Finding("warn", "UI-HARDCODED-COLOR", line.strip()[:100], rel(path), number))
                break
    return out


def _touch_targets(repo: Path) -> list[Finding]:
    out: list[Finding] = []
    for path in sorted((repo / UI_DIR).rglob("*.kt")):
        lines = path.read_text(encoding="utf-8", errors="replace").splitlines()
        for number, line in enumerate(lines, start=1):
            if "clickable" not in line and "IconButton(" not in line:
                continue
            window = " ".join(lines[max(0, number - 3) : number + 3])
            for match in TOO_SMALL.finditer(window):
                if int(match.group(1)) < MIN_TOUCH_DP:
                    out.append(
                        Finding(
                            "warn",
                            "UI-SMALL-TARGET",
                            f"{match.group(1)}dp control near a clickable region (floor is {MIN_TOUCH_DP}dp)",
                            rel(path),
                            number,
                        )
                    )
                    break
    return out


def _icons(repo: Path) -> list[Finding]:
    """An icon that carries meaning must be described for TalkBack."""
    out: list[Finding] = []
    for path in sorted((repo / UI_DIR).rglob("*.kt")):
        text = path.read_text(encoding="utf-8", errors="replace")
        for index, block in enumerate(re.finditer(r"Icon\(\s*([^)]{0,200}?)\)", text, re.DOTALL)):
            body = block.group(1)
            if "contentDescription = null" in body:
                line = text[: block.start()].count("\n") + 1
                # Decorative icons inside a labelled row are fine; a lone icon
                # that is the whole control is not.  Heuristic: complain only
                # when the icon is wrapped in an IconButton.
                prefix = text[max(0, block.start() - 120) : block.start()]
                if "IconButton(" in prefix:
                    out.append(Finding("warn", "UI-ICON-LABEL", "IconButton with a null contentDescription", rel(path), line))
    return out


def _untranslated(repo: Path) -> list[Finding]:
    out: list[Finding] = []
    for path in sorted((repo / UI_DIR).rglob("*.kt")):
        for number, line in enumerate(path.read_text(encoding="utf-8", errors="replace").splitlines(), start=1):
            match = ASCII_TEXT.search(line)
            if match and not PERSIAN_RANGE.search(line) and not match.group(1).startswith(("http", "%", "•")):
                out.append(Finding("info", "UI-TEXT", f"latin label {match.group(1)!r} in a Persian screen", rel(path), number))
    return out


def _tokens_used(repo: Path) -> list[Finding]:
    """Screens should pull spacing from tokens; count the drift, not every `.dp`."""
    out: list[Finding] = []
    token_users = 0
    for path in sorted((repo / UI_DIR).rglob("*.kt")):
        text = path.read_text(encoding="utf-8", errors="replace")
        if "FormOcrSpacing." in text or "FormOcrRadius." in text or "MaterialTheme.shapes" in text:
            token_users += 1
        if "RoundedCornerShape(" in text and "FormOcrRadius" not in text and "MaterialTheme.shapes" not in text:
            out.append(Finding("info", "UI-SHAPE-LITERAL", "corner radius not taken from the token set", rel(path)))
    out.append(Finding("info", "UI-TOKENS", f"{token_users} UI files consume the v3 token set"))
    return out


def analyze(repo: Path) -> StageResult:
    findings: list[Finding] = []
    findings += _hardcoded_colors(repo)
    findings += _touch_targets(repo)
    findings += _icons(repo)
    findings += _untranslated(repo)
    findings += _tokens_used(repo)

    status = "fail" if any(f.severity == "error" for f in findings) else ("warn" if any(f.severity == "warn" for f in findings) else "pass")
    return StageResult(
        agent="ui-ux-designer",
        title="RTL, tokens, touch targets, icon labels, untranslated text",
        status=status,
        findings=findings,
        notes=["visual review against design/ui-preview is still a human/agent judgement call"],
    )
