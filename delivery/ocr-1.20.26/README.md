# FormOCR 1.20.26 (92): guarded last-resort date retry

Incremental patch applied **after** delivered 1.20.25 (91) and all its predecessor delivery patches. Build workflow: `.github/workflows/ocr-dates-release.yml`. The inherited main working tree is not the release source.

## Scope and guards

- Original structural decode and the complete original whole-cell digit/line fallback chain run first. Existing valid answers return unchanged.
- Original unconfirmed Tesseract `3` conflicts are observed through a per-read callback (no global mutable state); they block this new retry. The digit trust table and confirmation criteria are unchanged.
- Only then run the existing geometry-only `NumericBorderRules.clean`, and only if pixels changed. Retry the unchanged structural decoder once. No calendar/row inference or digit guessing.
- Recovered dates always require review at LOW confidence, with prior raw attempts, source, new trace and glyph detail in the field note. Original failed outputs retain their existing raw text.
- No model, km/hour algorithm, reconciliation or header-year policy changes. Version metadata advances to 92.

## Evidence before Android build

Actual Kotlin DateReader (class extracted verbatim for the host harness), DateSkeleton and preprocessing replayed on 80 original date crops from phone reports 89 and 91. Baseline reproduced **all 80 phone date outputs**, with **867/867 engine calls supplied by exact recorded inputs/outputs**.

Candidate replay: 867 recorded calls plus 19 new host ONNX Runtime 1.19.2 calls and 16 new host Tesseract 5.5.1 calls. Same bundled model assets. All previous nonblank results and their replay evidence unchanged. On report91, only rows28 and31 changed: blank → `1405/08/17` and `1405/08/20`, both match reviewed truth. Report91 host result: **28 correct / 12 blank / 0 wrong**, versus phone91 baseline **26 / 14 / 0**. Report89 unchanged (including its three existing incorrect nonblank dates); this retry intentionally does not overwrite existing answers.

These are the same form's variants, **not independent accuracy data**. They are host replay results, **not Android device validation**. A white-padding stability probe abstained on rows28/31: this remains a known sensitivity, not a claim of robust generalisation. All new answers are review-required.

Rejected: relaxing primary-2/Tesseract-3 confirmation produced wrong days13/23 on rows22/34. That relaxation is not in this patch. Row2 remains blank due to its observed original conflict even though a cleaned host reading looks correct.

Eight new unit tests cover gate precedence, preservation of the original image, changed/unchanged pixels, decoder failure, unavailable engines, and strict 2/3 confirmation. Existing date, hours, border and fallback tests remain required by CI.

## Device acceptance

Install as an update without uninstalling or clearing data. Use exactly the same original gallery image and export the complete diagnostic ZIP. Verify all26 previously correct dates and all40 hours/km are preserved, inspect rows28/31 against the source, and confirm rows2/22/34 do not bypass original conflicts. No claim that the entire form is correct.

Private evidence and host harnesses remain outside Git under ignored `.cache/date92/` and `google_drive/`. No scan crops or private OCR payloads are published by this delivery.
