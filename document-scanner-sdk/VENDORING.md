# Vendored zynkware document scanner

Source: https://github.com/zynkware/Document-Scanning-Android-SDK
Upstream commit: f6e20370deb5ad30aa5742cf8e9f4838926067d3
License: MIT; original notices are retained in source and upstream README.md.

Only the DocumentScanner library and upstream README are vendored. Demo APK,
GIFs, Gradle wrapper, publishing configuration and nested Git history are excluded.
This is tracked source, not a Git submodule; CI needs no recursive checkout.

Integration changes:
- AGP 8.7.3 / Kotlin 2.0.21 build configuration and namespace, Java 17.
- Replace obsolete Kotlin synthetic properties with uncached view lookups.
- Replace JitPack-only Tiny-OpenCV with official org.opencv:opencv:4.10.0.
- Replace JitPack-only kpermissions with AndroidX Activity Result permissions.
- CameraX 1.4.0 and arm64 only, matching the host app.
- Apply system-bar/display-cutout insets to all fragment roots for Android 16 safe-area controls.
- Capture, corner detection, crop and perspective algorithms remain upstream.

The scanner module has no JitPack dependencies. The host app still uses JitPack
for its existing Tesseract dependency; that OCR engine is outside this migration.
Android 16/device behavior must be tested on hardware; compilation is not proof
of detection quality or device compatibility.

Raw capture fallback (1.17.5): CameraScreenFragment returns the original CameraX
JPEG directly through ScannerResults.originalImageFile. Crop/edit fragments,
Mat conversions and Compressor are bypassed after capture. The host copies the
JPEG unchanged to its private cache and runs its existing page-detection pipeline.

Capture guard (1.17.6): delay manual and auto capture by 500 ms, then sample
saved JPEG luminance on IO. Reject mean brightness >240 or <10 and remain on
camera with a Persian retry toast. The original JPEG is unchanged on success.
