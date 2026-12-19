#!/usr/bin/env bash
set -euo pipefail
mkdir -p validation-evidence
exec > >(tee validation-evidence/runtime-console.log) 2>&1
trap 'rc=$?; echo "$rc" > validation-evidence/runtime-exit.txt; find app/build/outputs/androidTest-results app/build/reports/androidTests -type f -print0 2>/dev/null | sort -z | xargs -0 -r sha256sum > validation-evidence/runtime-results-sha256.txt; cat validation-evidence/runtime-results-sha256.txt; exit "$rc"' EXIT
# Dedicated DISPOSABLE runner/device only. No uninstall/clear of user packages.
test -n "${ANDROID_SERIAL:-}"
grep -q 'applicationId = "ir.atieh.formocr.safetycandidate"' app/build.gradle.kts
adb -s "$ANDROID_SERIAL" get-state | grep '^device$'
adb -s "$ANDROID_SERIAL" shell getprop ro.product.cpu.abi | grep '^arm64-v8a'
adb -s "$ANDROID_SERIAL" shell getprop ro.build.version.sdk
adb -s "$ANDROID_SERIAL" shell getprop ro.build.fingerprint
bash gradlew --no-daemon --console=plain --stacktrace :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.package=ir.atieh.formocr.safety
# Existing suites prove only their assertions; not full native OCR/UI/export parity.
