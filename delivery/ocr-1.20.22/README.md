# 1.20.22 (88): evidence-based hours/date safeguards

Build chain: delivered version85 + report PDF, version86 fixes.patch, version87 diagnostics.patch, then this fixes.patch. The dedicated workflow excludes unrelated inherited working-tree changes. Signed with the existing repository secrets; artifact only, no GitHub Release.

Changes:
- Hours only: a geometry-only challenger removes long near-edge rule evidence using coverage and span. No fixed margin is cut. Both original and cleaned model readings remain in the field note; existing raw is the selected model reading. Any rule-challenger value requires review, even when confidence is high. Original image and input remain unchanged. km and other numeric columns retain their existing recognition path.
- Date: unconfirmed Tesseract-three disagreement no longer silently chooses the other CRNN digit for that preparation. The existing strict three-confirmation rule is retained. Alternatives/fallbacks may recover a date; otherwise it remains empty, never a guessed 3.
- Line date fallback: boundary brackets are allowed only around an already complete explicit YYYY/MM/DD with valid existing ranges. Raw and all attempts are preserved; fallback remains review-only. Internal unknowns, letters, extra digits and invalid dates remain rejected.
- Opt-in diagnostic ZIP remains available, now reporting version88. No model, grid, crop geometry, CTC decoder, month/year context or general date-component merging changes.

Private phone evidence was not committed. Host WASM tests on the four actual captured hours cells showed baseline [9,1,1,1] for rows [1,3,6,16] and rule challenger [9,1,9,9]. These are development cases, not independent accuracy validation or full Android-pipeline tests. The remaining row3 reading needs review. General fixed-margin cropping was rejected because it regressed the healthy control. Whole-cell line fallback should accept the captured complete date plus boundary bracket, but the device must be retested. Six failed date skeletons have not all been repaired; ambiguous-three abstention can increase empty outputs.

New JVM tests cover immutable/unchanged images, zero marks, fragmented rules, interior strokes, three conflicts and strict boundary-noise parsing. Compare the same Gallery image again and review the resulting hours/date values. If collecting another ZIP, explicitly arm before importing; private evidence is never uploaded automatically.
