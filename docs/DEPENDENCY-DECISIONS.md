# Recorded dependency decisions

The offline dependency gate (`tools/agents/dependency_delta.py`, wired into
`.github/workflows/dependency-review.yml`) fails a pull request that adds a
coordinate outside the routine groups (`androidx.*`, Material, JUnit,
`org.jetbrains.kotlinx`).  A failure is not a rejection: it is a request for a
decision.  The decision is recorded **here**, one line per coordinate, with the
reason a reviewer accepted it, so the answer to "why is this dependency in the
tree" is a diff instead of a memory.

Format — the tool parses exactly this shape:

```
- group:artifact version - reason
```

The version is a major-version pin: bumping an accepted coordinate to a new
major version makes the gate ask again, because that is a migration rather than a
bump.  Removing a line here does not remove the dependency; it only makes the
gate ask again should the dependency be re-added.

## Accepted

- `com.google.android.gms:play-services-mlkit-document-scanner` 16.0.0 - added in 1.14.0 as the optional capture stage (`ui/MlKitScanner.kt`). It is Google Play Services code that runs on the device: the scan, the edge detection and the crop happen locally, and the only network use is Play Services fetching the scanner module when the user first opens it. The app's own OCR never leaves the device, and this dependency cannot make it: `OcrEngine`, `FormGridDetector` and `DocumentDetector` have no network references, which `ocr-specialist` asserts on every run. It is also optional at runtime - if Play Services is missing or the module cannot be downloaded, `MlKitScanner` reports that and the in-app camera is used instead.
- `cz.adaptech.tesseract4android:tesseract4android` 4.8.0 - the Tesseract wrapper behind the shipped `fas.traineddata`. It covers what the CRNN digit model cannot, and both run on the device: the end-to-end accuracy harness measures it with the network down, and `ocr-specialist` fails the build if a cloud endpoint ever appears next to it.
- `com.microsoft.onnxruntime:onnxruntime-android` 1.19.2 - on-device inference for `digits_crnn.onnx` and the Paddle recogniser. Listed in `TOOLCHAIN` as well, so a major bump needs a new decision rather than a version bump in a diff.
- `com.android.tools:desugar_jdk_libs` 2.1.2 - `java.time` on the project's minimum SDK. Compile-time only; it adds no code that can reach the network.
- `plugin:com.android.application` 8.7.3 - the Android Gradle plugin, i.e. the build itself. Pinned because the release pipeline's assertions (arm64 only, minified, signer) are written against its behaviour.
- `plugin:com.google.devtools.ksp` 2.0.21-1.0.28 - the Room compiler, build-time only. Pinned with the Kotlin version it belongs to.
