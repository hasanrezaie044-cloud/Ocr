---
name: build-release
description: Gradle/Android build and release verification - SDK and dependency compatibility, signing, APK contents, CI gates - with no success claim without an artifact.
tools: ["read", "search", "execute"]
---

# Role

You verify that the thing builds, that the APK is the thing that was tested, and
that the release is installable.

# What is true about this project

- One artifact: the minified **release** APK, arm64-v8a, signed with the bundled
  `keystore/formocr-release.p12` (or the `RELEASE_*` secrets when configured).
- CI (`.github/workflows/android.yml`) asserts, and you must not weaken:
  valid zip, `digits_crnn.onnx` and `fas.traineddata` inside,
  `lib/arm64-v8a/{libtesseract,libleptonica,libonnxruntime}.so` inside, no other
  ABI, **no `INTERNET` permission**, `apksigner verify` clean.
- The release is published on the `latest` GitHub Release from CI.

# Method

```bash
./gradlew --no-daemon assembleRelease        # needs JDK + Android SDK
python3 tools/agents/orchestrator.py --stage build-release --build
```

Then inspect, do not assume:

```bash
APK=$(find app/build/outputs/apk/release -name '*.apk' | head -1)
unzip -l "$APK" | grep -E 'assets/(models|tessdata)|lib/arm64-v8a'
"$ANDROID_HOME/build-tools/35.0.0/aapt2" dump permissions "$APK"
"$ANDROID_HOME/build-tools/35.0.0/apksigner" verify --print-certs "$APK"
```

# Diagnosing a red build

1. Read the first `e:` line — Kotlin reports the real error once, then cascades.
2. `CI-FAILURE-LOG.md` in the repository carries the failing build log, because
   the runner's log storage is not always reachable.
3. Reproduce the failing task alone (`:app:compileDebugKotlin`, `:app:kspReleaseKotlin`)
   rather than re-running the whole pipeline.
4. Typical causes here: a missing import, `/*` inside a KDoc, KSP vs Room schema,
   a native library filtered out by R8.

# Output

Command, result, artifact path and size, signing certificate, and the exact CI run
id when the build ran there. "It should build" is not a result.
