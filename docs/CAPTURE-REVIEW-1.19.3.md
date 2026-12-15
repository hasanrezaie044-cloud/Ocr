# 1.19.3 / 64 — quality, row mapping and transparent date policy

## Scope

Camera cleanup, executor/lifecycle management, stabilization, CRNN fallback,
grid detection thresholds and row recovery are unchanged.

## Capture quality

Settings → کیفیت عکس: LOW 1280×720, NORMAL 1920×1080, HIGH 3840×2160 (default).
Preference `form_ocr_prefs/camera_quality` is read on camera Activity creation.
Only ImageCapture target resolution changes; CameraX negotiates the nearest
supported output. The original JPEG's bounds are logged, with no bitmap decode
allocation. Existing software decode/warp safety caps remain in effect (3200px
long edge); requesting 4K does not mean processing unbounded sensor images.

Pinch gestures use CameraX zoom limits. Some devices supply only digital zoom:
stepping physically closer can preserve more detail than digital enlargement.
The hint is positioned above capture controls. Once per second, optional Hough
rule-spacing measurement estimates row pitch at negotiated still resolution;
it neither changes the green-box detector nor assumes forty rows. A measured
estimate below 45px produces a warning before capture, not a forced rejection.
Unknown pitch is not presented as a successful measurement. Real capture quality
and >55px OCR pitch / 40 detected rows must be verified on the actual device/form.

## Row identity

`gridRowIndex` persists the measured data-row identity alongside the existing
full-width Y band. UI rows are sorted top-to-bottom by that band, and display
`UI index (grid identity)`. Eye selects the source key and exact persisted band,
not the sorted UI ordinal or OCR rownum. Row 1's original and displayed Y are
logged with an explicit lower-half warning. RTL affects columns, not row order.
A record change clears the previous Eye selection.

If the learned template count (or the forty-row work-form UI hint) is larger,
missing rows are represented by empty UI-only entries with no geometry and no
Eye action. A count cannot reveal which internal lines were lost: placeholders
are explicitly labelled unlocated, never assigned invented Y coordinates and
never added to database/OCR/export rows. A bad detection covering only a lower
part of the page is not magically recoverable through UI mapping; diagnostics
now expose the measured coordinates rather than masking it.

## Date policy

A bounded page year/month proposal still uses explicit header first, strict
majority fallback. Original per-date OCR confidence <0.7: keep the recognized
reading, mark uncertain/orange, save proposal without applying it. >=0.7: allow
the bounded normalization; mark for verification and preserve original audit.
Days and human corrections never change. Matching dates remain unchanged.

Fields `rawYear`, `correctedYear` (candidate year), `suggestedDate`, and
`ocrConfidence` persist in Room v8 via additive 7→8 migration. Original confidence
is retained independently of later diagnostic confidence reductions. Review
editor shows both years, proposal and source score. PDF/CSV/XLSX use the same
`effectiveText`: human correction first; a nonempty low-confidence date uses raw
OCR; high-confidence applied correction uses normalized. Unresolved fallback
(normalized empty, raw ambiguous) stays empty; its raw audit remains available.
Legacy cells without new score use their saved confidence; their original
recognizer score cannot be reconstructed retrospectively.

## Tests

JVM: quality defaults/round trip, physical-Y ordering versus source identity,
non-highlightable placeholders, confidence threshold, raw CSV export, human edit
priority, unchanged valid date and unresolved fallback remaining empty.
Android instrumentation: additive migration preserves old text, manual edits,
and Y coordinates. Device/instrumentation tests are not run by JVM CI.
