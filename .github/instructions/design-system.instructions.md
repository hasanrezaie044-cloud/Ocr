---
applyTo: ["app/src/main/kotlin/ir/atieh/formocr/ui/theme/**", "app/src/main/res/**", "design/**"]
description: The v3 design system - tokens, palette, typography and the reference renders.
---

# Design system rules

- Tokens are the contract: `FormOcrSpacing`, `FormOcrRadius`, `FormOcrColors`,
  `OverlayColors`, `ReviewColors`. A screen that hard-codes a radius or an opaque
  colour is drifted, and `tools/agents/checks/ui_designer.py` will say so.
- Radius scale: 18 chips/rows, 22 small cards, 28 cards and dialogs, 50 pills.
- Font: Shabnam, four weights, wired through `FormOcrFont` (alias `PersianFont`).
  No other family is bundled.
- Status colour carries meaning: confident/corrected/uncertain/blank in
  `ReviewColors`; ready/detecting/caution/danger over a camera frame in
  `OverlayColors`. Do not repurpose one for decoration.
- `design/android-spec.md` describes the current implementation; `design/ui-preview/`
  holds the renders. When code and picture disagree, fix whichever is wrong in the
  same change.
- Dark theme is mandatory: every surface added must have a `values-night`
  counterpart or come from the scheme.
