# OCR failure-handling test build 1.20.20 (86)

Base: d0b10ec0ef6ad41d42b90cd4937674c61a829b6a, with the four report-PDF files from the delivered version85 build, then fixes.patch.

Only fixes.patch and the dedicated workflow are build inputs for these OCR changes. The inherited working tree is deliberately not staged wholesale.

Changes:
- km: a no-ink cell remains blank, rather than becoming an inferred zero.
- km/hours: empty OCR with ink remains an uncertain empty reading; explicit zero and isolated compact-zero handling remain available.
- Date: if both whole-cell digit attempts fail, try the line Tesseract when available. Accept only eight digits and allowed separators with existing Jalali validation. Preserve attempts and always require review for fallback results.
- No model, geometry, date skeleton, year/month context, or confidence-threshold changes.

Regression tests cover numeric blanks/failed reads/explicit zeros, fallback sequencing, unavailable engines, unknown characters and invalid dates. The workflow requires these tests and the existing release JVM suite before assembling a signed APK with existing repository secrets. No GitHub Release is published.

This is not evidence that 80->86 or 10->16 recognition errors are fixed. Device accuracy remains unverified. Test with the same scans and inspect blank-vs-zero, date recovery, raw evidence and review flags. Do not uninstall or clear data to work around signing incompatibility.
