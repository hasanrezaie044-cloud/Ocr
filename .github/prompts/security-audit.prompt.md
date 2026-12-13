---
mode: agent
description: Security and privacy audit of the offline OCR app - secrets, exports, backup, network, storage, intents.
---

# Task: security audit

1. `python3 tools/agents/orchestrator.py --stage code-reviewer` for the mechanical pass.
2. Read `AndroidManifest.xml`: permissions (none beyond camera/storage), exported
   components, `allowBackup`, `usesCleartextTraffic`.
3. Read every `Intent`/`FileProvider`/`content://` path used for sharing and export.
4. Check storage: are form images and records inside the app sandbox? Is anything
   written world-readable?
5. Check logs: no document content or personal data in `AppLog`/`CrashLog` beyond
   what a user needs.
6. Confirm the APK console claim: `aapt2 dump permissions <apk>` shows no INTERNET.
7. Report findings with severity and a concrete fix; nothing is "probably fine".

Deliver: finding list, evidence (file:line, command output), and a verdict.
