            # Scanner benchmark on the repository's real images

            Measured by `RealCaptureBenchmarkTest` on the JVM — no device, no
            model, no network — on the files already in `samples/`.  Regenerate
            with `./gradlew test` (the inputs are prepared from the JPEGs by
            `tools/bench/prepare_images.py`).

            | image | page | rows | columns | date cells | skeletons | rate | cell height | time |
|---|---|---|---|---|---|---|---|---|
| | اسکن 1 | 1693x2400 | 38 | 11 | 38 | 36 | 94% | 53px | 528ms |
| | اسکن 2 | 1700x2397 | 19 | 11 | 19 | 19 | 100% | 53px | 550ms |
| | اسکن 3 | 1700x2373 | 38 | 11 | 38 | 36 | 94% | 52px | 582ms |
| | اسکن 4 | 1104x2066 | 32 | 5 | 0 | 0 | 0% | 0px | 348ms |


            **What the columns mean**

            * *page* — the size the page reached the OCR stage at, after the
              perspective correction of `ScanPipeline`.
            * *rows*, *columns* — what `FormGridDetector` found: the form is
              38 rows by 11 columns.
            * *date cells* — date cells the extractor produced: only cells with
              real paper margins count.
            * *skeletons* — how many of them segment into the ten-slot 4-2-2
              skeleton `DateSkeleton` needs, which is the stage the device log
              named when it read 0 of 38 dates from a camera capture.
            * *cell height* — median date cell height; the device measurement
              that started this work was 171x54 px reading 29/38 dates and
              135x37 px reading 0/38.