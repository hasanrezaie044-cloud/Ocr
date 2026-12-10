            # Scanner benchmark on the repository's real images

            Measured by `RealCaptureBenchmarkTest` on the JVM — no device, no
            model, no network — on the files already in `samples/`.  Regenerate
            with `./gradlew test` (the inputs are decoded from those JPEGs by
            `tools/bench/prepare_images.py`).

                        | image | page | rows | columns | date cells | skeletons | rate | cell height | time | columns found |
|---|---|---|---|---|---|---|---|---|---|
            | | اسکن 1 | 1693x2400 | 38 | 11 | 38 | 36 | 94% | 53px | 813ms | serial،toll،food،hotel،highway،hours،km،dest،origin،date،rownum
| | اسکن 2 | 1700x2397 | 19 | 11 | 19 | 19 | 100% | 53px | 727ms | serial،toll،food،hotel،highway،hours،km،dest،origin،date،rownum
| | اسکن 3 | 1700x2373 | 38 | 11 | 38 | 36 | 94% | 52px | 762ms | serial،toll،food،hotel،highway،hours،km،dest،origin،date،rownum
| | اسکن 4 | 1104x2066 | 32 | 5 | 0 | 0 | 0% | 0px | 644ms | c0،c1،c2،c3،c4
| | اسکن ۴ (بزرگ‌شده به ۱۷۰۰px) | 1283x2400 | 32 | 7 | 0 | 0 | 0% | 0px | 638ms | c0،c1،c2،c3،c4،c5،c6
| | اسکرین‌شات اپ — خط لولهٔ جدید | 1109x2400 | 34 | 5 | 0 | 0 | 0% | 0px | 676ms | highway،hours،km،dest،origin
| | همان تصویر — مسیر قدیمی (۱۷۰۰px) | 1700x3680 | 34 | 8 | 0 | 0 | 0% | 0px | 203ms | c0،c1،c2،c3،c4،c5،c6،c7

            **What the columns mean**

            * *page* — the size the page reached the OCR stage at, after
              `ScanPipeline`'s perspective correction.
            * *rows*, *columns* — what `FormGridDetector` found.  The form is
              38 rows by 11 columns; on a scan with its left columns cut off,
              fewer is correct.
            * *date cells* — date cells the extractor produced.
            * *skeletons* — how many of them segment into the ten-slot 4-2-2
              skeleton `DateSkeleton` needs.  This is the stage the device log
              named when it read 0 of 38 dates from a camera capture; the device
              measurement that started this work was 171x54 px cells reading
              29/38 dates and 135x37 px cells reading 0/38.
            * *columns found* — the columns the template fit actually placed,
              which is what decides whether a date column exists at all.