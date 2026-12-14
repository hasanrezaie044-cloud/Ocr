# 1.19.2 / 63 — Lab ownership and camera recovery

## Evidence and limits

The reported timeline is not a confirmed HAL or OOM diagnosis. The repeated
`using in-memory page` message is in `addCellSample`: it borrows the review
`Gray` (byte array), not a fresh full-resolution Bitmap. It must NOT recycle or
mutate the review image. Gallery processing does not use CameraX. Native crash
or OOM evidence and the actual failing input are still needed to establish cause.

## Changes

- Lab editor previews have one VM-owned bitmap slot, explicitly recycled on
  replacement, closing the editor, and VM clearing. Closed/replaced load results
  are rejected by generation. History sampling previews are bounded to 1400px,
  recycled on replacement/disposal, including cancelled preview generation.
- Sample writes serialize page access so disk fallbacks cannot decode many full
  pages concurrently. Borrowed review Gray is never recycled; crop references
  leave scope after each operation.
- Camera lifecycle STOP, detachment, and fresh starts invalidate callbacks,
  cancel capture/timer, clear analyzer, detach preview surface, unbind all use
  cases, remove state observers, and shut down the worker. Already-running
  native analysis finishes with ImageProxy.close in finally (no unsafe interrupt).
  Late camera-provider futures cannot rebind a stopped view. A weak active-view
  slot cleans any prior live session before a new view opens.
- Supported OIS-else-EIS remains the default for smooth preview. Configuration
  exceptions discard the partially configured builder; binding/state failures
  retry once with no explicit stabilization options. Persistent errors are logged.
- No quad means auto-capture timer is cancelled, rather than capturing after the
  page disappeared.
- Native deskew requires >=5 candidate horizontal segments and finite angle
  within +/-3 degrees; no-line/unsafe estimates leave the page unchanged.
- Near-full bright extent (>=95% bounding-box area) is not used as an extent
  crop and logs `BrightArea: full frame, skipping crop`. Independent outline /
  lattice detection and the existing full-image fallback remain available.
- A cache-directory foreground marker identifies interrupted process sessions.
  Clean background transitions remove it. It detects crashes *or OS kills*, not
  proof of a crash. Recovery clears any live SDK session; a new process cannot
  retain Java executors/bitmaps from the dead one. No saved scans/models deleted.
- Date correction, CRNN fallback and row recovery unchanged.

## Validation

JVM tests cover deskew thresholds and interrupted/clean session markers.
`LabPageOwnershipTest` is a device test for eleven bitmap replacements and
idempotent close, NOT executed by the JVM CI workflow.

Required Samsung device checks (not reproducible in CI): ten Lab loads then
camera, smooth preview, green detection box, stable auto-capture, back/reopen
and background/foreground, and same-photo gallery import. Test default OIS and
observe any single default-mode retry in persistent diagnostics. Check crash-log
for a stack and Android system crash logs for native/OOM failures if reproduced.
