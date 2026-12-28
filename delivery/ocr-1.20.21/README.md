# 1.20.21 (87): opt-in exact-input evidence

Diagnostic-only overlay on the delivered 1.20.20: no changes to model, sampling, parsing, thresholds, date trust table or OCR decisions. A dedicated isolated signed workflow applies the existing version86 patch followed by diagnostics.patch; inherited unrelated edits are excluded.

In Settings / Technical diagnostics, explicitly arm the next recognition page, then import the same image from Gallery again without restarting the process. After recognition finishes, return and save ZIP evidence. Arming replaces only the previous local diagnostic capture. Clear cancels arming and deletes the local capture, not user-exported ZIPs.

Private data warning: the ZIP contains actual form fragments and model tensors. No automatic upload. Capture is off by default, in-memory arming only, one page, selected hours rows 1/3/6/16 and date rows 3/4/5/16/26/28/31/39. Local app cache is capped at 32 MiB and 512 model calls; the OS may evict cache. If processing fails before the recognition stage, rearm and retry. Diagnostic IO adds overhead when armed.

Evidence: final extracted grayscale PGM cells; geometry; exact float32 big-endian [1,1,32,128] model inputs; raw float32 big-endian logits with frame/class dimensions; raw decoded text/per-character confidence; per-cell values before page reconciliation; date glyph decisions including observed Tesseract digit before the three-filter; active model identity and SHA-256; manifest and per-file SHA256SUMS. No whole page, keys, databases or backups are included. Cell capture thread-local contexts are closed in finally blocks. A final marker indicates normal completion of the recognition-loop scope, not device accuracy or successful end-to-end scan persistence.

Export only after OCR finishes. This build is for collecting evidence, not an accuracy fix. Compare the displayed results against version86 before sending the private ZIP in chat. Do not publish the ZIP in the public repository.
