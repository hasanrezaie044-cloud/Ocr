---
applyTo: ["app/src/test/**", "app/src/androidTest/**", "tools/**/tests/**", "app/src/test/resources/**"]
description: How tests are written and what makes a result trustworthy in this repository.
---

# Test rules

- A test states a behaviour and fails for a reason a reader can understand; a test
  that only exercises a getter is noise.
- Fixtures are shared when two implementations must agree: the normalisation cases
  are consumed by both Kotlin and Python on purpose.
- Bitmap/IO tests belong in `androidTest`; the JVM unit suite must not need the
  Android framework beyond what `unitTests.isReturnDefaultValues` supplies.
- Never weaken an assertion, delete a case, or mark a test `@Ignore` to get a
  green build. If a test is wrong, say why in the commit.
- Deterministic: fixed seeds, no wall-clock dependence, no ordering assumptions.
- Report results as they are: command, exit code, and the first real failure line.
  "Should pass" is not a test result.
