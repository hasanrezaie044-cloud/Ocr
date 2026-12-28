# 1.20.23 (89): automatic, full-page local OCR diagnostics

## Scope

Diagnostics-only overlay on the exact delivered 1.20.22 (88). No recognition rules, confidence thresholds, numeric cleanup, date decisions, model weights, CTC decoding, or geometry algorithms are changed. Version88 accuracy regressions are intentionally NOT fixed in this build. Inherited working-tree experiments are excluded by the dedicated isolated CI workflow.

Build chain: delivered version85 + report-PDF overlay, 86 fixes.patch, 87 diagnostics.patch, 88 fixes.patch, then this diagnostics.patch. Signing uses the existing repository secrets; artifact only, no Release or main merge.

## User flow

Capture with the scanner or import from Gallery, wait for OCR, open Settings / diagnostic reports and choose Save OCR evidence ZIP. No arming, permission dialog, repeat import, or keeping the app process alive is required. Export is manual; no automatic upload. The ZIP contains private form images/text: share only with intended recipients. Clear local OCR evidence removes retained observations, not exported ZIPs; future scans continue to record automatically.

## Evidence

- All extracted rows and columns, including km and hours20, not the old selected-cell allowlist.
- Original encoded Gallery/share/scanner source when available within limits; MIME, dimensions, decoder budget, orientation and decoded lossless color PNG witnesses (bitmap config, color space, alpha, density).
- Preparation input, rectified, display-corrected and OCR-choice grayscale images, corner detector RGB tensor/heatmap/model SHA, preparation notes.
- OCR input frame, upright and deskewed frame, grid bounds and per-cell rectangles/crops. PGM is lossless uint8 grayscale, not a JPEG approximation.
- Actual Tesseract image before setImage; language, linked version, PSM, whitelist, confidence, output and failure stage.
- Actual digit CRNN, Paddle and installed user-text tensors before inference; tensor shape/type/normalization, engine/model identity, timestamps, raw outputs, selected text/confidence, errors. Digit per-character confidence retained. Binary floats are IEEE754 big-endian.
- Date glyph arbitration witnesses and per-cell raw/normalized/review/confidence before page reconciliation. Separate final fields and geometry/meta after reconciliation.
- Export-time device/engine status plus bounded rolling app, crash and UI-stall logs (explicitly marked as potentially including earlier runs).
- Run status, logs, exceptions/cancellation, IO-failure and omitted-file counters, explicit completeness flag. Interrupted attempts remain identifiable by started-without-result files and interrupted runs by running-or-interrupted status.
- Export streams files into ZIP and includes SHA256SUMS; no whole-archive memory allocation. Stored under Android noBackupFilesDir (not cloud Auto Backup), survives process restart.

## Honest limits

Not literally every byte on the device: no live camera preview/raw sensor/YUV, model weights, unrelated files, credentials or signing keys. At most 10 OCR pages, 128 MiB per OCR run, 512 MiB retained OCR history, plus the last 3 source witnesses (128 MiB/source, 32 MiB/artifact). Oldest history is pruned. Quota/IO omissions are explicit; incomplete capture must never be treated as complete. Source and OCR stages have chronological IDs: manual recrop/retry may break one-to-one source association, so compare hashes/pixels, never infer exact frame identity from order alone. Manual post-OCR edits are not engine output and are not recorded as such. Some decoder failures can occur before any usable pixels exist.

## Verification

JVM tests cover automatic collection without arming, all-column selection, hour20/km, exact immutable pixels and tensors, input-before-failure, ownership isolation, active-export/deletion rejection, checksums, history retention, reinitialization, source-only export, source IO failures, clear-and-auto-record, and final-field separation. Remote CI compiles Android release code, runs the full release JVM suite, signs and verifies the APK. Device performance/completeness remains to be tested on the user's phone; JVM passes do not establish device accuracy or capture overhead.
