            # Scanner benchmark on the repository's real images

            Measured by `RealCaptureBenchmarkTest` on the JVM — no device, no
            model, no network — on the files already in `samples/`.  Regenerate
            with `./gradlew test` (the inputs are decoded from those JPEGs by
            `tools/bench/prepare_images.py`).

                        | image | page | rows | columns | date cells | skeletons | rate | cell height | time | columns found | generic date column |
|---|---|---|---|---|---|---|---|---|---|---|
            | | اسکن 1 | 1537x2157 | 38 | 11 | 38 | 36 | 94% | 54px | 798ms | c0،c1،c2،c3،c4،c5،c6،c7،c8،c9،c10 | c9 (تاریخ) 36/38
| | اسکن 2 | 1700x2397 | 19 | 11 | 19 | 19 | 100% | 53px | 731ms | serial،toll،food،hotel،highway،hours،km،dest،origin،date،rownum | —
| | اسکن 3 | 1700x2373 | 38 | 11 | 38 | 37 | 97% | 52px | 712ms | serial،toll،food،hotel،highway،hours،km،dest،origin،date،rownum | —
| | اسکن 4 | 1104x2066 | 32 | 5 | 32 | 32 | 100% | 66px | 534ms | c0،c1،c2،c3،c4 | c3 (تاریخ) 32/32
| | اسکن ۱ — ورودی OCR (بهبودیافته) | 1537x2157 | 38 | 11 | 38 | 36 | 94% | 54px | 0ms | c0،c1،c2،c3،c4،c5،c6،c7،c8،c9،c10 | c9 (تاریخ) 36/38
| | اسکن ۱ با عرض 1480 px | 1338x1878 | 38 | 11 | 38 | 37 | 97% | 47px | 724ms | c0،c1،c2،c3،c4،c5،c6،c7،c8،c9،c10 | c9 (تاریخ) 37/38
| | اسکن ۱ با عرض 1280 px | 1157x1623 | 38 | 11 | 38 | 26 | 68% | 41px | 607ms | c0،c1،c2،c3،c4،c5،c6،c7،c8،c9،c10 | c9 (تاریخ) 26/38
| | اسکن ۱ با عرض 1088 px | 1575x2209 | 38 | 11 | 38 | 35 | 92% | 55px | 806ms | c0،c1،c2،c3،c4،c5،c6،c7،c8،c9،c10 | c9 (تاریخ) 35/38
| | اسکن ۱ با عرض 772 px | 1694x2400 | 38 | 11 | 38 | 11 | 28% | 53px | 768ms | serial،toll،food،hotel،highway،hours،km،dest،origin،date،rownum | —
| | اسکن ۴ (بزرگ‌شده به ۱۷۰۰px) | 1283x2400 | 32 | 7 | 32 | 32 | 100% | 77px | 629ms | c0،c1،c2،c3،c4،c5،c6 | c5 (تاریخ) 32/32
| | اسکرین‌شات اپ — خط لولهٔ جدید | 1109x2400 | 34 | 5 | 0 | 0 | 0% | 0px | 661ms | highway،hours،km،dest،origin | —
| | همان تصویر — مسیر قدیمی (۱۷۰۰px) | 1700x3680 | 34 | 8 | 34 | 32 | 94% | 90px | 183ms | c0،c1،c2،c3،c4،c5،c6،c7 | c7 (تاریخ) 32/34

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
            * *columns found* — the columns that were placed.  `date`, `origin`,
              … mean the eleven-column template of this form matched; `c0`,
              `c1`, … mean it did not (a page with columns cut off, or an image
              too small for the rules), and the table fell back to the printed
              vertical rules — a generic table with no typed columns.
            * *generic date column* — for a generic table, the column
              `ColumnTyper` re-typed as a date column, with the evidence: how
              many of its cells segment into the 4-2-2 skeleton
              (`DateSkeleton.outline`, which is exactly what
              `CellReaders.looksLikeDate` tests, and what the engine uses to
              type the column when the template did not fit).  The date cells and
              skeletons in that row are counted *after* that promotion, i.e. as
              the engine will read them.