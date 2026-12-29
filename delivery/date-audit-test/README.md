# Experimental APK of the locally tested working-tree date fixes

Not delivered93, not a production update. Known OCR errors remain.
User authorized branch-only Push and experimental Actions build; no merge/release.

- Exact working `app/` inputs reconstructed from d0b10ec plus source.patch; all
  app inputs SHA-verified against manifest.json before packaging overrides.
- The patch includes required inherited PDF/cell-source baseline differences,
  not just the latest date edits. It does not publish unrelated local changes.
- Packaging only: ir.atieh.formocr.dateaudit, code95, 1.20.29-date-audit,
  label FormOCR Date Audit (Test), arm64-v8a. Runs alongside the production app,
  with separate data. Does not migrate or replace the existing installed app.
- Real Gradle release JUnit suite, Android instrumentation compilation, release
  assembly, supplied-secret signing verification and asset byte checks required.
- Artifact only, no GitHub Release. Native device/full-page accuracy not claimed.
- Existing local app files remain edited and preserved; this delivery patch is
  used so that unrelated inherited dirty changes need not be committed/pushed.

## Build-only dependency correction
The first real Android compile found an inherited unresolved KmCropGuard reference.
Its exact a89e62d committed implementation is restored in the isolated build only;
the local deletion is preserved. This additional source is pinned in buildSupport.
No new KM policy is designed or inferred, and Android tests will be rerun.

## Real Gradle test portability fix
The second build compiled main/instrumentation code and ran 649 real JUnit tests.
Two inherited schema-reflection assertions mistakenly included Compose's static
$stable field. Instance schema checks now exclude static/synthetic metadata while
still checking every real field. A new control ensures captured Gray fields cannot
be hidden by the filter. No production extraction/geometry code changed.
