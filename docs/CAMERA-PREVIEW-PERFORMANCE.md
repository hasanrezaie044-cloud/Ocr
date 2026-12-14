# Camera preview performance (1.18.10)

The 1.18.8 commit did not change CameraX settings. Gallery insertion/compression
was already inside Dispatchers.IO; it is not executed during live capture.
Code inspection does not establish why a particular device began stuttering.
It did identify avoidable main-thread work and native-memory pressure:

- The SDK analyzer performed YUV conversion, native contour detection and
  geometry validation on the main executor.
- Some per-frame Mat wrappers, kernels, intermediate contours and returned
  quadrilaterals were not released explicitly.
- Camera teardown unbound only analysis, not the view's other use cases.
- Filter changes rendered and retained full-resolution intermediate pages.

The fix keeps the same detector thresholds/geometry, capture resolution, 500ms
settling delay, brightness guard and OCR/grid code. It changes scheduling and
ownership:

- Single background analysis executor, KEEP_ONLY_LATEST backpressure, detection
  at most 10Hz, at most one queued main-thread overlay publication. UI changes
  and capture timers remain on Main. Every ImageProxy closes in finally.
- Session generation guards prevent stale results after rebinding/detach. Clear
  the analyzer, unbind owned use cases and shut down its executor on detach.
- Native temporaries released when their owning call completes.
- PreviewView explicitly uses FILL_CENTER.
- Camera2-supported OIS preferred; EIS is the fallback. They are not blindly
  enabled together. Unsupported modes are not requested.
- CameraFPS logs sensor capture cadence over 2-second windows (NOT rendered
  display FPS and NOT analysis throughput). Two windows below 20fps trigger a
  one-time 1280x720 preview target on the next safe, idle callback. Still capture
  is unchanged. CameraX can negotiate a nearby device-supported resolution.
- Post-capture filters render on a <=1280px thumbnail in RGB_565. Full-resolution
  filtering happens only for explicit Gallery/OCR actions. Gallery bitmap uses
  full-resolution ARGB, row-sized staging memory and finally/recycle; all gallery
  I/O remains on IO. UI bitmaps are GC-owned, not prematurely recycled while
  Compose could still draw them. Cancellation is propagated.

## Device validation still required

1. Cold launch, auto-capture on/off: pan for 30 seconds. Inspect CameraFPS logs
   and visual smoothness separately; confirm stabilization availability log.
2. Take a scan, try all filters, save to gallery, return to camera. Repeat 10x;
   inspect heap/native allocations and dropped frames with Android Studio.
3. Background/foreground, rotate, toggle flash; no stale overlays, frozen camera
   or executor-thread growth. Check low-FPS fallback occurs at most once/session.
4. Confirm 500ms settle, exposure rejection, manual/auto shutter and full-size
   original JPEG remain functional. Compare OCR results without changing grids.

CI compilation/unit tests cannot establish Samsung FPS or stabilization behavior.
