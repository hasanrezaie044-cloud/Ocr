---
applyTo: "app/src/main/kotlin/**/*.kt"
description: House rules for every Kotlin and Compose file in the OCR app.
---

# Kotlin / Compose rules

- Kotlin 2.0.21, JVM 17, Compose BOM 2024.10.01. Do not raise these to satisfy a library.
- Screens are `@Composable` functions in `ui/`; heavy work belongs in a view model
  or a `remember`ed pipeline object, never in the composable body.
- Take spacing, radius and colour from `ui/theme/Tokens.kt` and the Material
  scheme. A new literal `Color(0xFF…)` in a screen is a design-system bug; a
  translucent scrim over the camera is the only routine exception.
- Compose state: `rememberSaveable` for anything that must survive rotation,
  `collectAsStateWithLifecycle()` for flows.
- CameraX 1.4.0. The analyser works on `Gray` frames; converting to `Bitmap` on the
  analysis thread is how ANRs are born.
- Room: schema changes need a migration. `fallbackToDestructiveMigration` is banned.
- Comments explain *why*, especially where a bug was fixed — this codebase keeps
  the history that a diff cannot show.
- **Never** write `/*` inside a KDoc/comment: Kotlin block comments nest and the
  file stops compiling with "Unclosed comment".
- No `system.exit`, no `Thread.sleep` in a composable, no `runBlocking` on the main thread.
- Text is Persian (`MaterialTheme.typography`, Shabnam), numerals via
  `PersianText.toPersianDigits`, and layout direction comes from `MainActivity`.
- Keep files reviewable: past ~900 lines a screen should be split.
