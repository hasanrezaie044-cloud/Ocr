# 1.20.25 (91): hours-only shape-corroborated arbitration

Apply the existing isolated version85/reportPDF/86/87/88/89/90 chain, then this fixes.patch. Inherited worktree experiments are excluded. No main merge, PR, or GitHub Release.

## Change

Keep the version90 candidate policy as the default. For integer **hours only**, add an abstaining detached-glyph challenger:

- Label foreground components with 8-connectivity using the existing ink map. Require a single detached, sufficiently tall glyph. Other components must be measured near-edge rules or tiny specks (<=10% of main-component area). Multiple glyphs or a glyph connected to a rule abstain. No fixed strip, page margin, new geometry transform, or re-drawn digit.
- Copy original grayscale support plus immediate one-pixel antialias neighborhood to a same-size canvas.
- Independently check topology: a single closed upper loop, tall aspect, and a narrow lower descender to the right of the loop. This never produces text by itself.
- Only a default **single1**, with original/cleaned readings limited to single1/9, may be challenged. Require both topology corroboration and an actual single9 model reading from cleaned/detached input, with mean and character confidence >=.50. No confidence inflation; result is always reviewed.
- Preserve a selected original9, including when the cleaned challenger says1. Do not select detached8 solely because its confidence is high. Multi-digit hours (10 included), compact0 marks and unrelated classes stay outside the exception.
- All actual engine calls remain captured automatically. Additional same-size witness images and selection metadata retain the chosen text and reason. Original/cleaned/detached texts remain in notes/history.

No changes to date decisions, header parsing, km geometry, numeric-border cleaner, CellPreparer, model weights, CTC decoder, export, or preview. Version/diagnostic label incremented. Date work remains open; no date-fix claim in91.

## Verification and limits

Local Java17/Kotlin2.1 native-free preprocessing used the actual Gray/ImageOps/Components/CellPreparer/NumericBorderRules/HoursGlyphEvidence source, not a Python approximation. All80 original+cleaned float32 tensors for the40 private version90 hour crops match the recorded Android tensors byte-for-byte. Inference replay uses ORTWeb1.19.2 (not Android ORT); selection uses the actual Kotlin policy. The unchanged isolated-zero rule and integer normalization are included in the comparison.

- Version90 crops: version90-policy baseline37/40 -> new-policy40/40; no previously correct control regresses, including row20; rows3/6/16 corrected on this host replay.
- Retained version89 crops: **version90 code applied to those crops**37/40 -> new-policy38/40; two failures remain (rows6/20). This baseline is NOT the shipped89 phone result36/40. All40 rows included, not just failures.
- These are two preprocessing variants of the same original form, NOT80 independent validation samples or a general accuracy estimate. No new Android-device accuracy claim. Low-resolution one-pixel topology is deliberately abstaining and may not generalize; multi-form validation remains necessary.
- Fifteen new synthetic JVM tests cover rule isolation, input ownership/dimensions, missing/multiple glyphs, compact zero, no-loop/left-tail shapes, touching rules, retained integer10, mandatory row16/20 arbitration scenarios, and no text synthesis or confidence boost.
- Remote CI runs the full release JVM suite, compiles/signs/verifies the Android APK with existing secrets. Private crops/forms/ZIPs and local toolchain files are never uploaded.

Automatic full local diagnostics remain enabled without arming; evidence ZIP export stays manual. Phone retest must retain all40 rows, failures and blanks, not only the three repaired host examples.
