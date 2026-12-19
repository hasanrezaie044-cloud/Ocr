#!/usr/bin/env bash
# Run ONLY at isolated candidate root. No publishing or release tasks.
set -euo pipefail
mkdir -p validation-evidence
exec > >(tee validation-evidence/build-console.log) 2>&1
trap 'rc=$?; printf "%s\n" "$rc" > validation-evidence/build-exit.txt; find app/build/outputs -type f \( -name "*.apk" -o -name "*.xml" \) -print0 2>/dev/null | sort -z | xargs -0 -r sha256sum > validation-evidence/output-sha256.txt; cat validation-evidence/output-sha256.txt; exit "$rc"' EXIT
[[ "${GITHUB_REPOSITORY_VISIBILITY:-private}" == private ]]
grep -q 'applicationId = "ir.atieh.formocr.safetycandidate"' app/build.gradle.kts
grep -q 'gradle-8.9-bin.zip' gradle/wrapper/gradle-wrapper.properties
java -version 2>&1 | grep '17.0.13'
test -d "$ANDROID_HOME/cmdline-tools/16.0"
test -d "$ANDROID_HOME/platforms/android-35"
grep -q '35.0.0' "$ANDROID_HOME/build-tools/35.0.0/source.properties"
java -version
printf 'commit=%s run=%s attempt=%s\n' "${GITHUB_SHA:-local}" "${GITHUB_RUN_ID:-local}" "${GITHUB_RUN_ATTEMPT:-local}"
sha256sum gradle/wrapper/* app/build.gradle.kts settings.gradle.kts
bash gradlew --no-daemon --console=plain --version
bash gradlew --no-daemon --console=plain --stacktrace help
bash gradlew --no-daemon --console=plain --stacktrace :app:compileDebugKotlin :app:testDebugUnitTest :DocumentScanner:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:assembleDebug :app:assembleDebugAndroidTest
# APK bytes stay on ephemeral runner; hashes and text logs only in Actions console.
cat validation-evidence/output-sha256.txt 2>/dev/null || true
find app/build/outputs -type f -name '*.apk' -exec sha256sum {} \;
