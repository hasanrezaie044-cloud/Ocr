---
mode: agent
description: Audit a Compose screen against the v3 design system and fix real defects without breaking the workflow.
---

# Task: UI review of a screen

1. Read the screen, `ui/theme/Tokens.kt`, `ui/theme/FormOcrComponents.kt`, and the
   matching render in `design/ui-preview/`.
2. Run `python3 tools/agents/orchestrator.py --stage ui-ux-designer` for the
   mechanical checks (hard-coded colours, small targets, unlabelled icons).
3. Check by hand: RTL ordering, 360 dp width, longest Persian string, largest type
   scale, dark theme, and every callback doing something real.
4. Fix defects with tokens and existing components; do not invent a new look.
5. List what you could not verify without a device.

Deliver: findings, the diff summary, and the checklist results.
