            # Scanner benchmark on the repository's real photographs

            Measured by `RealCaptureBenchmarkTest` on the JVM, without a device,
            a model or a network: the page geometry, the grid, and how many date
            cells segment into the 4-2-2 skeleton ([DateSkeleton.outline], which
            needs no recogniser).  Regenerate with `./gradlew test`.

            | path | page found | page size | rows | columns | date cells | skeletons | cell height | time |
|---|---|---|---|---|---|---|---|---|
| | CamScanner (مرجع) | خیر | 1693x2400 | 38 | 11 | 38 | 36 | 53px | 721ms |
| | عکس واقعی — خط لولهٔ جدید | خیر | 1109x2400 | 34 | 5 | 0 | 0 | 0px | 615ms |
| | عکس واقعی — مسیر قدیمی (۱۷۰۰px) | خیر | 1700x3680 | 34 | 8 | 0 | 0 | 0px | 171ms |

            "Skeletons" is the number of date cells whose ink segments into the
            ten slots the date reader needs — the exact stage the device log
            named when it read 0 of 38 dates from a camera capture.