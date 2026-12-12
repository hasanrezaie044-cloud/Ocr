            # Scanner benchmark on the repository's real images

            Measured by `RealCaptureBenchmarkTest` on the JVM — no device, no
            model, no network — on the files already in `samples/`.  Regenerate
            with `./gradlew test` (the inputs are decoded from those JPEGs by
            `tools/bench/prepare_images.py`).

                        | image | page | rows | columns | date cells | skeletons | rate | cell height | pitch | scale | conf | rules | time | columns found | generic date column |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
            | | اسکن 1 | 1576x2157 | 38 | 11 | 38 | 38 | 100% | 54px | 48.7 | 0.798 | 1.00 | 12 | 1065ms | serial،toll،food،hotel،highway،hours،km،dest،origin،date،rownum | —
| | اسکن 2 | 1700x2397 | 19 | 11 | 19 | 19 | 100% | 53px | 48.2 | 0.790 | 1.00 | 12 | 871ms | serial،toll،food،hotel،highway،hours،km،dest،origin،date،rownum | —
| | اسکن 3 | 1700x2373 | 38 | 11 | 38 | 37 | 97% | 52px | 48.0 | 0.786 | 0.88 | 10 | 879ms | serial،toll،food،hotel،highway،hours،km،dest،origin،date،rownum | —
| | اسکن 4 | 1104x2066 | 32 | 5 | 32 | 32 | 100% | 66px | 59.8 | 0.980 | 0.30 | 4 | 678ms | c0،c1،c2،c3،c4 | c3 (تاریخ) 32/32
| | اسکن ۱ — ورودی OCR (بهبودیافته) | 1576x2157 | 38 | 11 | 38 | 37 | 97% | 54px | 48.7 | 0.798 | 1.00 | 12 | 0ms | serial،toll،food،hotel،highway،hours،km،dest،origin،date،rownum | —
| | اسکن ۱ با عرض 1480 px | 1371x1878 | 38 | 11 | 38 | 38 | 100% | 47px | 42.4 | 0.695 | 1.00 | 12 | 973ms | serial،toll،food،hotel،highway،hours،km،dest،origin،date،rownum | —
| | اسکن ۱ با عرض 1280 px | 1183x1623 | 38 | 11 | 38 | 30 | 78% | 41px | 36.7 | 0.601 | 1.00 | 12 | 861ms | serial،toll،food،hotel،highway،hours،km،dest،origin،date،rownum | —
| | اسکن ۱ با عرض 1088 px | 1611x2209 | 38 | 11 | 38 | 35 | 92% | 55px | 49.9 | 0.817 | 1.00 | 12 | 1039ms | serial،toll،food،hotel،highway،hours،km،dest،origin،date،rownum | —
| | اسکن ۱ با عرض 772 px | 1694x2400 | 38 | 11 | 38 | 11 | 28% | 53px | 48.6 | 0.796 | 1.00 | 12 | 805ms | serial،toll،food،hotel،highway،hours،km،dest،origin،date،rownum | —
| | اسکن ۴ (بزرگ‌شده به ۱۷۰۰px) | 1283x2400 | 32 | 7 | 32 | 32 | 100% | 77px | 69.5 | 1.139 | 0.37 | 5 | 813ms | c0،c1،c2،c3،c4،c5،c6 | c5 (تاریخ) 32/32
| | صفحهٔ گزارش — ۰° | 2130x3007 | 38 | 11 | 38 | 37 | 97% | 68px | 61.5 | 1.008 | 1.00 | 12 | 0ms | serial،toll،food،hotel،highway،hours،km،dest،origin،date،rownum | —
| | صفحهٔ گزارش — ۰° با عرض ۱۷۰۰px | 1700x2400 | 38 | 11 | 38 | 38 | 100% | 54px | 49.1 | 0.804 | 1.00 | 12 | 0ms | serial،toll،food،hotel،highway،hours،km،dest،origin،date،rownum | —
| | صفحهٔ گزارش — ۹۰° | 3007x2130 | 0 | 0 | 0 | 0 | 0% | 0px | 0.0 | 0.000 | 0.00 | 0 | 0ms | — | —
| | صفحهٔ گزارش — ۱۸۰° | 2130x3007 | 38 | 8 | 0 | 0 | 0% | 0px | 61.5 | 1.007 | 0.65 | 6 | 0ms | serial،toll،food،hotel،highway،hours،km،dest | —
| | صفحهٔ گزارش — ۲۷۰° | 3007x2130 | 0 | 0 | 0 | 0 | 0% | 0px | 0.0 | 0.000 | 0.00 | 0 | 0ms | — | —
| | صفحهٔ گزارش — خط لولهٔ کامل | 1790x2448 | 38 | 11 | 38 | 37 | 97% | 61px | 55.3 | 0.907 | 1.00 | 12 | 1287ms | serial،toll،food،hotel،highway،hours،km،dest،origin،date،rownum | —
| | برداشت چرخیدهٔ ۹۰° — خط لولهٔ کامل | 1722x2116 | 38 | 9 | 0 | 0 | 0% | 0px | 44.2 | 0.723 | 0.71 | 7 | 2011ms | serial،toll،food،hotel،highway،hours،km،dest،origin | —
| | برداشت اصلی — خط لولهٔ کامل (صفحه) | 1762x2165 | 38 | 19 | 0 | 0 | 0% | 0px | 36.9 | 0.604 | 0.50 | 5 | 1670ms | c0،c1،c2،c3،c4،c5،c6،c7،c8،c9،c10،c11،c12،c13،c14،c15،c16،c17،c18 | —
| | برداشت اصلی — اصلاح شیب | 1762x2165 | 38 | 19 | 0 | 0 | 0% | 0px | 36.9 | 0.604 | 0.50 | 5 | 0ms | c0،c1،c2،c3،c4،c5،c6،c7،c8،c9،c10،c11،c12،c13،c14،c15،c16،c17،c18 | —
| | برداشت اصلی — اصلاح شیب + سیاه و سفید | 1762x2165 | 38 | 18 | 0 | 0 | 0% | 0px | 36.9 | 0.604 | 0.50 | 5 | 0ms | c0،c1،c2،c3،c4،c5،c6،c7،c8،c9،c10،c11،c12،c13،c14،c15،c16،c17 | —
| | برداشت اصلی — اصلاح شیب + اسکن هوشمند | 1762x2165 | 38 | 19 | 0 | 0 | 0% | 0px | 36.9 | 0.604 | 0.50 | 5 | 0ms | c0،c1،c2،c3،c4،c5،c6،c7،c8،c9،c10،c11،c12،c13،c14،c15،c16،c17،c18 | —
| | برداشت اصلی — اصلاح شیب + شارپ | 1762x2165 | 38 | 19 | 0 | 0 | 0% | 0px | 36.9 | 0.604 | 0.50 | 5 | 0ms | c0،c1،c2،c3،c4،c5،c6،c7،c8،c9،c10،c11،c12،c13،c14،c15،c16،c17،c18 | —
| | برداشت اصلی — اصلاح شیب + ۱٫۴× + سیاه و سفید | 2467x3031 | 38 | 19 | 0 | 0 | 0% | 0px | 51.6 | 0.845 | 0.50 | 4 | 0ms | c0،c1،c2،c3،c4،c5،c6،c7،c8،c9،c10،c11،c12،c13،c14،c15،c16،c17،c18 | —
| | برداشت چرخیدهٔ ۹۰° — کادر با چرخش 90° | 2116x1722 | 0 | 0 | 0 | 0 | 0% | 0px | 0.0 | 0.000 | 0.00 | 0 | 7ms | — | —
| | برداشت چرخیدهٔ ۹۰° — کادر با چرخش 270° | 2116x1722 | 0 | 0 | 0 | 0 | 0% | 0px | 0.0 | 0.000 | 0.00 | 0 | 8ms | — | —
| | اسکرین‌شات اپ — خط لولهٔ جدید | 1109x2400 | 34 | 5 | 0 | 0 | 0% | 0px | 54.4 | 0.891 | 0.62 | 6 | 957ms | highway،hours،km،dest،origin | —
| | همان تصویر — مسیر قدیمی (۱۷۰۰px) | 1700x3680 | 34 | 8 | 34 | 32 | 94% | 90px | 83.4 | 1.366 | 0.40 | 5 | 188ms | c0،c1،c2،c3،c4،c5،c6،c7 | c7 (تاریخ) 32/34

            **What the columns mean**

            * *page* — the size the page reached the OCR stage at, after
              `ScanPipeline`'s perspective correction.
            * *rows*, *columns* — what `FormGridDetector` found.  The form is
              38 rows by 11 columns; on a scan with its left columns cut off,
              fewer is correct.
            * *date cells* — date cells the extractor produced.
            * *pitch*, *scale* — the grid's row pitch in page pixels and the
              template's scale, printed exactly as the device log prints them
              (`pitch=۵۵٫۳، scale=۰٫۹۰۶`).  A grid fitted to the wrong thing
              shows up here first: the report's broken run read the same sheet
              at `pitch=۲۱٫۷، scale=۰٫۳۵۶`.
            * *conf*, *rules* — the detector's confidence (0..1, capped at 0.5
              for a generic table) and the number of printed rules that matched
              the fit.  These two plus the row count are the whole input to
              `OrientationRules.score`, so a row where the upside-down candidate
              would outscore the upright one can be *computed* from this table
              instead of argued about.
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