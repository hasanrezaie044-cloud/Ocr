# 1.20.24 (90): provenance isolation and conservative OCR priorities

Isolated overlay on exact delivered89, excluding inherited worktree experiments.
Apply the existing version85/reportPDF/86/87/88/89 chain, then fixes.patch.

Implemented:
- Explicit source scopes, exact dimension/pixel-hash run linkage; ambiguous aliases or process-restart links remain unresolved instead of assuming latest import.
- Source artifact append-only writes; stored-page reads run without import evidence scope. Original stream success/failure/size/hash recorded separately.
- Preview enhancement no longer submitted as OCR input; selected display mode recorded when source linkage is available.
- Hours-only rule search now includes inset vertical rules (outer16%), requiring >=65% height coverage and >=80% span for each erased column; no fixed strip or halo.
- Hours-only cleaned candidate must agree or clear confidence/per-character/improvement gates; original/cleaned readings retained and reviewed. Gates: >=.90 candidate, >=.10 improvement and all character confidences >=.80, or same-text agreement. These are conservative selection gates, not calibrated correctness probabilities. Km path unchanged.
- Never drop a leading3 from multi-digit date glyph output to fabricate suffix agreement.
- Report issue dates excluded from work-month inference; named work month plus unambiguous year preferred. Bare yyyy/mm legacy context retained, not full yyyy/mm/dd.

Not claimed fixed:
- Structural1/9 date ambiguity and 2/1/3 arbitration need further same-byte glyph validation; no new generic substitution or year/calendar guessing.
- Stronger line/halo cleanup was rejected: private 40-row host replay improved some9s but damaged healthy0s. The separate strict-support inset-rule challenger passed all40 host controls; it does not use the rejected halo extension.
- Host ORTWeb replay is not Android accuracy validation. Original 40-row failures/blanks remain in private review fixtures, never uploaded.
- Same recorded-candidate arbitration alone includes all40 hours: 36/40 before and 36/40 after. Separate same-crop ORTWeb/approximate Python-preparer replay: old geometry36/40 versus strict-support inset geometry37/40; row3 recovered, rows1/6/20 remain wrong, all previously healthy controls retained. This is host evidence only, not exact Kotlin preprocessing or Android accuracy. Full same-byte end-to-end comparison and phone validation remain pending. No measured device accuracy claim.

CI runs release JVM tests and signed release build; no Release, PR, main merge, or private evidence upload. Automatic local diagnostics remain enabled without arming; ZIP export remains manual.
