---
applyTo: [".github/**", "*.gradle.kts", "gradle.properties", "gradle/**", "app/proguard-rules.pro"]
description: CI, Gradle and release configuration - the parts where a mistake ships a broken APK.
---

# CI and build rules

- The build of record is `.github/workflows/android.yml`: unit tests, signed
  release APK, apksigner verification, scanner benchmark, training and layout
  gates, evaluation. Do not delete a step to make a branch green.
- CI asserts the APK contract: OCR assets present, three native libraries for
  arm64-v8a, no other ABI, **no `INTERNET` permission**. Never weaken an assertion.
- `.github/workflows/agents.yml` is the offline agent pipeline and must stay free
  of secrets and external services.
- `.github/workflows/codeql.yml` is optional to the build: it must never be a
  required check for the offline path.
- Dependabot groups updates; AGP/Kotlin/KSP majors are intentionally ignored —
  a toolchain bump is a migration, not a bot PR.
- Signing: bundled `keystore/formocr-release.p12` for in-place updates, `RELEASE_*`
  secrets override it. Secrets are never echoed and never committed.
- Cache the Gradle user home via `gradle/actions/setup-gradle`; do not add a manual
  cache of `app/build`.
- Every workflow declares a `timeout-minutes` and a `concurrency` group.
