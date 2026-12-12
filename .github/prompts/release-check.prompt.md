---
mode: agent
description: Pre-release verification - tests, APK contents, signing, offline guarantee, and the evidence a release claim needs.
---

# Task: release verification

1. Confirm the working tree is the commit to be released (`git rev-parse HEAD`).
2. `./gradlew --no-daemon testDebugUnitTest testReleaseUnitTest assembleRelease`.
3. Inspect the APK: assets, native libraries, ABI list, permissions, signature.
4. Run the agent pipeline: `python3 tools/agents/orchestrator.py --build`.
5. Record what CI produced (run id, artifact name, size, certificate) — a release
   claim needs the run, not the intention.
6. Write the result into `RELEASE-VERIFICATION.md` with the date and the SHA.

Deliver: command output tails, artifact path and size, signing certificate, and a
go / no-go verdict with the blocker named if it is no-go.
