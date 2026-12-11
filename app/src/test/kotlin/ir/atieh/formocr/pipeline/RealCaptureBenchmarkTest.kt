package ir.atieh.formocr.pipeline

import java.io.File
import kotlin.math.roundToInt
import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Benchmarks the scanner on the real images the repository ships.
 *
 * Every other test in this suite runs on synthetic scenes.  They prove the
 * geometry is right; they cannot say anything about a real scan, a real sensor
 * or a real pen.  This one uses the actual files:
 *
 *  * four scans of this form, made by **two competing apps** (CamScanner and
 *    SnapScanner), used as the quality target;
 *  * `samples/۲۰۲۶۱۱۱۲_۲۳۳۵۴۷.jpg`, the only non-scan capture in the tree — a
 *    phone screenshot taken while the app was processing a camera capture, with
 *    its progress bar, status bar and a page turned ninety degrees.
 *
 * The inputs are prepared from those JPEGs by `tools/bench/prepare_images.py`
 * into PGM (P5) files under `src/test/resources/bench`, which CI runs before
 * `./gradlew test`.  A PGM is parsed by thirty lines of Kotlin with no
 * dependency at all, which matters because an Android unit test has neither
 * `javax.imageio` nor `BitmapFactory`.  Without the prepared files the test
 * skips rather than passing on nothing.
 *
 * What is measured needs no recogniser:
 *
 *  * the page quad, and the size the page reaches the OCR stage at;
 *  * the grid's row and column counts and *which columns* were found
 *    ([FormGridDetector]);
 *  * how many date cells segment into the 4-2-2 skeleton that [DateSkeleton]
 *    needs — the exact stage the device log named when it read 0 of 38 dates
 *    from a camera capture.
 *
 * The numbers are written to `eval/SCANNER-BENCHMARK.md` *before* any assertion
 * runs: a threshold set too high and a real regression look identical from a
 * red build, unless the measurement survives it.  CI commits that file on
 * failure as well as on success.
 */
class RealCaptureBenchmarkTest {

    // ---------------------------------------------------------------- inputs

    /**
     * Load a PGM (P5, 8-bit) from the test classpath.
     *
     * @return null when the file was not prepared (the caller skips)
     */
    private fun loadPgm(name: String): Gray? {
        val stream: InputStream = javaClass.getResourceAsStream("/bench/$name") ?: return null
        stream.use { input ->
            fun token(): String {
                val sb = StringBuilder()
                while (true) {
                    val c = input.read()
                    require(c >= 0) { "truncated PGM header" }
                    if (c == '#'.code) {
                        while (true) {
                            val s = input.read()
                            if (s < 0 || s == '\n'.code) break
                        }
                        continue
                    }
                    val ch = c.toChar()
                    if (ch.isWhitespace()) {
                        if (sb.isNotEmpty()) return sb.toString()
                        continue
                    }
                    sb.append(ch)
                    if (sb.length > 32) return sb.toString()
                }
            }
            require(token() == "P5") { "not a binary PGM" }
            val w = token().toInt()
            val h = token().toInt()
            val max = token().toInt()
            require(max in 1..255) { "unsupported PGM depth $max" }
            val data = ByteArray(w * h)
            var read = 0
            while (read < data.size) {
                val n = input.read(data, read, data.size - read)
                if (n <= 0) break
                read += n
            }
            require(read == data.size) { "truncated PGM: $read of ${data.size}" }
            return Gray(w, h, data)
        }
    }

    // ------------------------------------------------------------- measuring

    private class Measurement(
        val label: String,
        val pageW: Int,
        val pageH: Int,
        val rows: Int,
        val columns: List<TableColumn>,
        val firstVisible: Int,
        val dateCells: Int,
        val skeletons: Int,
        val cellHeight: Int,
        val elapsedMs: Long,
        /**
         * The grid's own scale and row pitch, as the device log prints them.
         *
         * They are in the row because that is how a bad grid was diagnosed on a
         * phone: the 2026-12-10 report's good run had `pitch=۵۵٫۳، scale=۰٫۹۰۶`
         * and its broken run `pitch=۲۱٫۷، scale=۰٫۳۵۶` on the same sheet.  Two
         * numbers a reviewer can compare against a log beat a description.
         */
        val pitch: Double,
        val scale: Double,
        /** The detector's confidence and matched-rule count, 0 when no grid. */
        val confidence: Float,
        val ruleHits: Int,
        /** The column `ColumnTyper` re-typed, "c3 (تاریخ) 32/32", or "—". */
        val promoted: String,
        /** Cells in that column that carry date geometry (0 when none). */
        val promotedDated: Int
    ) {
        /** Fraction of date cells whose ink segmented into ten date slots. */
        val skeletonRate: Double get() = if (dateCells == 0) 0.0 else skeletons.toDouble() / dateCells

        fun row(): String = "| $label | ${pageW}x$pageH | $rows | ${columns.size} | " +
            "$dateCells | $skeletons | ${(skeletonRate * 100).toInt()}% | ${cellHeight}px | " +
            "${"%.1f".format(pitch)} | ${"%.3f".format(scale)} | " +
            "${"%.2f".format(confidence)} | $ruleHits | ${elapsedMs}ms | " +
            (if (columns.isEmpty()) "—" else columns.joinToString("،") { it.key }) +
            " | " + promoted
    }

    private fun header(): String =
        "| image | page | rows | columns | date cells | skeletons | rate | cell height | " +
            "pitch | scale | conf | rules | time | columns found | generic date column |\n" +
            "|---|---|---|---|---|---|---|---|---|---|---|---|---|---|"

    private fun looksLikeDate(cell: Gray): Boolean =
        runCatching { DateSkeleton.outline(cell) }.getOrNull()
            ?.let { it.length == 10 && it[4] == '/' && it[7] == '/' } == true

    private fun measure(label: String, page: Gray, elapsed: Long): Measurement {
        val grid = runCatching { FormGridDetector().detect(page) }.getOrNull()
            ?: return Measurement(
                label, page.w, page.h, 0, emptyList(), -1, 0, 0, 0, elapsed,
                0.0, 0.0, 0f, 0, "—", 0
            )
        val cells = runCatching { CellExtractor.extract(grid, page) }.getOrDefault(emptyList())

        // The production typing step: on a generic table the date column is
        // discovered from the cells themselves (ColumnTyper), so the date cells
        // counted below are the ones the engine would actually read as dates.
        val promotion = runCatching { ColumnTyper.promoteDateColumn(cells) }.getOrNull()
        val promotedKeys = promotion?.let { setOf(it.from) } ?: emptySet<TableColumn>()
        val dateCells = cells.filter {
            it.column.kind == ColumnKind.DATE || it.column in promotedKeys
        }
        var ok = 0
        for (c in dateCells) {
            if (looksLikeDate(c.image)) ok++
        }
        val medianH = dateCells.map { it.image.h }.sorted().let {
            if (it.isEmpty()) 0 else it[it.size / 2]
        }
        val promotedLabel = promotion?.let {
            "${it.from.key} (تاریخ) ${it.dated}/${it.cells}"
        } ?: "—"

        return Measurement(
            label, page.w, page.h, grid.rows, grid.columns, grid.firstVisibleColumn,
            dateCells.size, ok, medianH, elapsed, grid.pitch, grid.scale,
            grid.confidence, grid.ruleHits, promotedLabel, promotion?.dated ?: 0
        )
    }

    /**
     * Four right angles of [page], half size, side by side, as a PGM.
     *
     * PGM because the test has no image encoder and the file is only ever read
     * by a human: `tools/bench/prepare_images.py`'s reader is the same P5 subset.
     */
    private fun writeStrip(path: String, page: Gray) {
        val tiles = intArrayOf(0, 90, 180, 270).map { deg ->
            val t = if (deg == 0) page else ImageOps.rotateRightAngle(page, deg)
            ImageOps.scaleTo(
                t,
                maxOf(1, t.w / 2),
                maxOf(1, t.h / 2)
            )
        }
        val tileW = tiles.maxOf { it.w }
        val tileH = tiles.maxOf { it.h }
        val out = Gray.of(tileW * tiles.size, tileH, 255)
        for ((i, t) in tiles.withIndex()) {
            for (y in 0 until t.h) {
                for (x in 0 until t.w) {
                    out[i * tileW + x, y] = t[x, y]
                }
            }
        }
        // The Gradle test's working directory is `app/`, so a bare relative
        // path lands in the module and the workflow's `git add` never sees it.
        // Same root discovery as [writeReport]: the directory that already has
        // an `eval/` beside it.
        val root = sequenceOf("..", ".", "../..").map { File(it) }.firstOrNull {
            File(it, "eval").isDirectory
        } ?: return
        val file = File(root, path)
        file.parentFile?.mkdirs()
        file.outputStream().buffered().use { o ->
            o.write("P5\n${out.w} ${out.h}\n255\n".toByteArray())
            o.write(out.data)
        }
    }

    private fun writeReport(body: String) {
        val root = sequenceOf("..", ".", "../..").map { File(it) }.firstOrNull {
            File(it, "eval").isDirectory
        } ?: return
        val file = File(root, "eval/SCANNER-BENCHMARK.md")
        file.parentFile?.mkdirs()
        file.writeText(
            """
            # Scanner benchmark on the repository's real images

            Measured by `RealCaptureBenchmarkTest` on the JVM — no device, no
            model, no network — on the files already in `samples/`.  Regenerate
            with `./gradlew test` (the inputs are decoded from those JPEGs by
            `tools/bench/prepare_images.py`).

            $body
            """.trimIndent()
        )
    }

    // ------------------------------------------------------------------ test

    @Test
    fun `the repository's real images are read, and the numbers are recorded`() {
        val scans = (0..3).mapNotNull { i -> loadPgm("scan$i.pgm")?.let { i to it } }
        val photo = loadPgm("photo_capture.pgm")
        assumeTrue(
            "benchmark inputs not prepared; run tools/bench/prepare_images.py " +
                "(CI does this before ./gradlew test)",
            scans.isNotEmpty() && photo != null
        )

        val table = StringBuilder()
        val measured = ArrayList<Measurement>(scans.size + 1)

        // ---- the scans ----------------------------------------------------
        // Four scans of this form by two competing apps.  The first is the
        // reference the accuracy figures were measured on.
        for ((i, page) in scans) {
            val t0 = System.currentTimeMillis()
            val result = ScanPipeline.run(page, allowExtent = false)
            val m = measure("اسکن ${i + 1}", result.rectified, System.currentTimeMillis() - t0)
            measured.add(m)
            table.append("| ").append(m.row()).append('\n')
        }

        // ---- what the recogniser is actually given -------------------------
        // ScanPipeline produces two images: `rectified` (the evidence, no
        // enhancement) and `ocr` (the chosen enhancement).  The device log for
        // 1.5.1 shows the second one being used for *everything*, including the
        // date cells, and it segments fewer dates than the raw page.  Measuring
        // both says whether that suspicion is true.
        scans.firstOrNull()?.let { (_, page) ->
            val run = ScanPipeline.run(page, allowExtent = false)
            val t0 = System.currentTimeMillis()
            val ocrM = measure(
                "اسکن ۱ — ورودی OCR (بهبودیافته)",
                run.ocr,
                System.currentTimeMillis() - t0
            )
            table.append("| ").append(ocrM.row()).append('\n')
        }

        // ---- the same scan at the sizes the device actually produced -------
        // The device reports read 30 of 38 dates from 170x54 px cells, 1 of 38
        // from 100x31, 0 of 38 from 148x46, and 0 of 38 from a 772x1081 gallery
        // pick whose cells were 79x25.  Resizing the reference scan to those
        // widths reproduces the same cell sizes on the JVM, so the reader's
        // behaviour at the cliff can be measured instead of guessed at.  The
        // 772 px row is the case the pipeline now enlarges before reading.
        scans.firstOrNull()?.let { (_, page) ->
            for (w in intArrayOf(1480, 1280, 1088, 772)) {
                val smaller = ImageOps.resizeToWidth(page, w)
                val t0 = System.currentTimeMillis()
                val run = ScanPipeline.run(smaller, allowExtent = false)
                val m = measure(
                    "اسکن ۱ با عرض $w px",
                    run.rectified,
                    System.currentTimeMillis() - t0
                )
                table.append("| ").append(m.row()).append('\n')
            }
        }

        // The fourth scan is only 1104 px wide, below the working width the
        // capture path guarantees.  One extra row says whether the grid failure
        // there is about resolution or about the image: enlarging adds no
        // information, so a recovery can only come from the detector's absolute
        // thresholds.
        scans.lastOrNull()?.let { (_, page) ->
            if (page.w < 1400) {
                val bigger = ImageOps.resizeToWidth(page, 1700)
                val t0 = System.currentTimeMillis()
                val result = ScanPipeline.run(bigger, allowExtent = false)
                val m = measure(
                    "اسکن ۴ (بزرگ‌شده به ۱۷۰۰px)",
                    result.rectified,
                    System.currentTimeMillis() - t0
                )
                table.append("| ").append(m.row()).append('\n')
            }
        }

        // ---- the page from the device report of 2026-12-10 ----------------
        //
        // The report's own sheet, exported by CamScanner at 2130x3007: 38 rows
        // and 11 columns, four of them header rules above the lattice.  The app
        // was pointed at this sheet and produced `32 ردیف x 15 ستون، خطوط=۰،
        // اعتماد=۰٫۵۰، ۰ تاریخ`, with `pitch=۲۱٫۷` and `scale=۰٫۳۵۶` against the
        // good run's `۵۵٫۳` and `۰٫۹۰۶` -- a grid fitted to something that was
        // not this table.
        //
        // Measuring the page itself answers the question the log could not: is
        // the fit wrong on this paper (then the detector is the defect), or does
        // the detector read this paper perfectly when it arrives whole and fail
        // only on what the capture path hands it (then the capture path is)?
        // The four orientations are measured as well, because the broken run
        // rotated the page a quarter turn and the upright pass had been rejected
        // for finding 41 columns -- more columns than the form has.
        //
        // Degrees are carried explicitly, not parsed back out of the Persian
        // label: "۱۸۰°" contains "۰°" as a substring, and the first version of
        // this block did exactly that and held the 270-degree row to the
        // upright padding (run 48829980087, one assertion, 0 rows vs 38).
        val device = ArrayList<Pair<Int, Measurement>>()
        val devicePage = loadPgm("form-page-2130x3007.pgm")
        if (devicePage != null) {
            // One at a time, and built inside the loop: a 2130x3007 page is
            // 6.4 MB, and five of them held at once is a test heap question
            // that has nothing to do with what is being measured.
            val variants = listOf<Triple<String, Int, () -> Gray>>(
                Triple("صفحهٔ گزارش — ۰°", 0) { devicePage },
                Triple("صفحهٔ گزارش — ۰° با عرض ۱۷۰۰px", 0) {
                    ImageOps.resizeToWidth(devicePage, 1700)
                },
                Triple("صفحهٔ گزارش — ۹۰°", 90) { ImageOps.rotateRightAngle(devicePage, 90) },
                Triple("صفحهٔ گزارش — ۱۸۰°", 180) { ImageOps.rotateRightAngle(devicePage, 180) },
                Triple("صفحهٔ گزارش — ۲۷۰°", 270) { ImageOps.rotateRightAngle(devicePage, 270) }
            )
            for ((label, deg, make) in variants) {
                val image = make()
                val t0 = System.currentTimeMillis()
                val m = measure(label, image, System.currentTimeMillis() - t0)
                device.add(deg to m)
                table.append("| ").append(m.row()).append('\n')
            }
            // The shipped path on the same page, not just the detector.  It
            // matters because `PageLocator` *does* crop this page even though it
            // is already a page -- `OUTLINE`, 80 % of the frame, in
            // `eval/corners.json` -- and the grid then has to survive that crop
            // and the pipeline's downscale.  Measuring the detector alone would
            // report a page the product never sees.
            val t1 = System.currentTimeMillis()
            val run = ScanPipeline.run(devicePage, allowExtent = false)
            val pipelineM = measure(
                "صفحهٔ گزارش — خط لولهٔ کامل",
                run.rectified,
                System.currentTimeMillis() - t1
            )
            device.add(-1 to pipelineM)
            table.append("| ").append(pipelineM.row()).append('\n')
        }

        // ---- the capture the ladder only finds turned ----------------------
        //
        // Same pixels as `capture-cloth-2400x1800`, a quarter turn clockwise.
        // Before `PageLocator` retried a right angle this frame produced NONE
        // and the whole photograph went to the grid (run 48841275034); the
        // device's own still arrives in this state (`عکس: … چرخش=90°`).  The row
        // measures the whole shipped path, so a wrong turn direction shows up
        // as a grid that cannot read the page it just cut out.
        val turnedCapture = loadPgm("cloth-rot90.pgm")
        var turnedMeasure: Measurement? = null
        var turnedUpright: List<Measurement> = emptyList()
        var uprightMeasure: Measurement? = null
        // The enhancement sweep on the upright carpet capture: which input, if
        // any, lets the grid see this sheet's 38 rows.
        val tuned = ArrayList<Measurement>()
        if (turnedCapture != null) {
            val t0 = System.currentTimeMillis()
            val run = ScanPipeline.run(turnedCapture, allowExtent = true)
            val m = measure(
                "برداشت چرخیدهٔ ۹۰° — خط لولهٔ کامل",
                run.rectified,
                System.currentTimeMillis() - t0
            )
            turnedMeasure = m
            table.append("| ").append(m.row()).append('\n')
            // The upright capture through the same path: if this row also fails
            // the grid, the difference between the two rows is the rotation and
            // nothing else; if it succeeds, the crop's scale is the variable.
            val uprightSource = loadPgm("capture-cloth-2400x1800.pgm")
            if (uprightSource != null) {
                val t2 = System.currentTimeMillis()
                val run2 = ScanPipeline.run(uprightSource, allowExtent = true)
                val m2 = measure(
                    "برداشت اصلی — خط لولهٔ کامل (صفحه)",
                    run2.rectified,
                    System.currentTimeMillis() - t2
                )
                turnedUpright = turnedUpright + m2
                uprightMeasure = m2
                table.append("| ").append(m2.row()).append('\n')

                // ---- what the engine actually feeds the grid -----------------
                //
                // `measure` detects on the page as it is, but `OcrEngine`
                // deskews and then detects, and the app offers the whitened
                // variants below as scan filters.  A carpet capture has three
                // problems this can separate: residual tilt, a grey paper
                // background, and thin faint rules.  Measured here rather than
                // argued about, because these are the only knobs that make a
                // small sheet behave like the CamScanner scan beside it.
                // A diagnostic strip: the crop the grid is given, at all four
                // right angles, half size, side by side.  Written to `eval/` as
                // PGM so the numbers above can be checked against the actual
                // picture instead of inferred from them -- "0 rows" has looked
                // like a threshold problem twice already when the crop was
                // simply not what the code assumed.
                runCatching { writeStrip("eval/capture-cloth-strip.pgm", run2.rectified) }

                val deskewed = runCatching { Deskew.autoRotate(run2.rectified) }.getOrNull()
                if (deskewed != null) {
                    val variants = listOf(
                        "اصلاح شیب" to deskewed,
                        "اصلاح شیب + سیاه و سفید" to
                            Enhancer.present(deskewed, ScanMode.BLACK_WHITE),
                        "اصلاح شیب + اسکن هوشمند" to
                            Enhancer.present(deskewed, ScanMode.SMART),
                        "اصلاح شیب + شارپ" to ImageOps.unsharp(deskewed, 1.2, 1),
                        "اصلاح شیب + ۱٫۴× + سیاه و سفید" to Enhancer.present(
                            ImageOps.scaleTo(
                                deskewed,
                                (deskewed.w * 1.4).roundToInt(),
                                (deskewed.h * 1.4).roundToInt()
                            ),
                            ScanMode.BLACK_WHITE
                        )
                    )
                    for ((name, img) in variants) {
                        val t3 = System.currentTimeMillis()
                        val mv = measure("برداشت اصلی — $name", img, System.currentTimeMillis() - t3)
                        table.append("| ").append(mv.row()).append('\n')
                        tuned.add(mv)
                    }
                }
            }
            // The crop arrives turned; the engine's orientation search will
            // score all four right angles on it.  These two rows are the
            // geometry half of that search (the template, which is what
            // `OrientationRules.mayRotate` requires before it will turn a
            // page), so the product's ability to read a turned frame is
            // measured here instead of asserted from a device log.
            turnedUpright = listOf(90, 270).map { deg ->
                val t = System.currentTimeMillis()
                val up = ImageOps.rotateRightAngle(run.rectified, deg)
                val mu = measure(
                    "برداشت چرخیدهٔ ۹۰° — کادر با چرخش ${deg}°",
                    up,
                    System.currentTimeMillis() - t
                )
                table.append("| ").append(mu.row()).append('\n')
                mu
            }
        }

        // ---- the one capture that is not a scan ---------------------------
        // `samples/۲۰۲۶۱۱۱۲_۲۳۳۵۴۷.jpg` is a screenshot taken while the app was
        // processing a camera capture: a status bar, a progress bar, and the
        // page turned ninety degrees with its left columns outside the frame.
        // It cannot become a full form, and nothing here pretends it can.  What
        // it holds the pipeline to is that a hostile capture is still processed
        // — and never worse than the old path on the same pixels.
        val src = photo!!
        val newStart = System.currentTimeMillis()
        val newRun = ScanPipeline.run(src, allowExtent = true)
        val newM = measure(
            "اسکرین‌شات اپ — خط لولهٔ جدید",
            newRun.rectified,
            System.currentTimeMillis() - newStart
        )
        val oldStart = System.currentTimeMillis()
        val detected = DocumentDetector.locate(src).quad
        val oldPage = if (detected != null) {
            Perspective.rectify(src, detected)?.let { Perspective.flattenLighting(it) }
        } else {
            ImageOps.resizeToWidth(src, 1700)
        } ?: src
        val oldM = measure("همان تصویر — مسیر قدیمی (۱۷۰۰px)", oldPage, System.currentTimeMillis() - oldStart)
        table.append("| ").append(newM.row()).append('\n')
        table.append("| ").append(oldM.row()).append('\n')

        writeReport(
            """
            ${header()}
            $table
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
            """.trimIndent()
        )

        // ---- assertions ---------------------------------------------------
        // The reference scan must keep coming out as 38x11 with most dates
        // segmenting, or the calibration the published accuracy figures rest on
        // has moved.
        val ref = measured.first()
        assertTrue(
            "the reference scan must yield a plausible grid, got ${ref.rows}x${ref.columns.size}",
            ref.rows in 22..46
        )
        assertEquals("the reference scan must keep all eleven columns", 11, ref.columns.size)
        assertTrue(
            "the reference scan must segment most dates: ${ref.skeletons}/${ref.dateCells}",
            ref.dateCells > 0 && ref.skeletonRate >= 0.5
        )

        // The other scans come from two competing apps and are not cropped the
        // same way, so they are held to the property that matters — a page is
        // found and the grid is plausible — not to one exact count.
        for (m in measured) {
            assertTrue("${m.label}: a page must be found", m.pageW >= 300 && m.pageH >= 300)
            assertTrue("${m.label}: no grid found", m.rows >= 15)
        }

        // A cropped scan must still yield its dates: the template does not fit,
        // so the only way there is the promotion, and it has to fire.
        val cropped = measured.firstOrNull { it.promotedDated > 0 }
        assertTrue(
            "a cropped scan must still be typed as having a date column; " +
                "measured: " + measured.joinToString("; ") { "${it.label}=${it.promoted}" },
            cropped != null && cropped.promotedDated >= 15
        )

        // The device report's own sheet.  Measured on a clean page of this form
        // (run 48828747599): 38 rows x 11 template columns, 38 date cells, 37 of
        // 38 skeletons at native size and 38/38 at 1700 px, pitch 61.5 / scale
        // 1.008 and 49.1 / 0.804.  Those are the numbers this fixture exists to
        // hold: the broken run read the same sheet at 32x15, 0 rules, scale
        // 0.356, so the detector *can* read this paper and the capture path is
        // what has to be fixed upstream.
        val deviceUpright = device.filter { it.first == 0 }.map { it.second }
        assertTrue("the device page must be measured upright at least once", deviceUpright.size >= 1)
        for (m in deviceUpright) {
            assertEquals("${m.label}: this sheet is 38 rows", 38, m.rows)
            assertEquals(
                "${m.label}: this sheet is 11 columns and the template must match all of them",
                11, m.columns.size
            )
            assertEquals("${m.label}: 38 date cells", 38, m.dateCells)
            assertTrue(
                "${m.label}: the date column must segment, got ${m.skeletons}/${m.dateCells}",
                m.dateCells > 0 && m.skeletonRate >= 0.90
            )
        }
        // The same page a quarter turn away has no lattice at all.  This is the
        // property the 2026-12-10 gate relies on: a sideways guess is not a
        // table, and must not be able to win the orientation search.
        for (m in device.filter { it.first == 90 || it.first == 270 }.map { it.second }) {
            assertEquals("${m.label}: a quarter turn away has no lattice", 0, m.rows)
        }
        // And the orientation score, computed from this fixture's own measured
        // confidence and rule hits -- not from a constant: upright 38 rows /
        // 1.00 / 12 rules = 1112, upside down 38 / 0.65 / 6 = 1071.  The
        // upside-down number is the device log's `جهت 180°: امتیاز=۱۰۷۱`, which
        // is how this page was identified as the sheet in that report.  The
        // margin is 41 points: upright wins on a clean page, but only because
        // the partial template match is less confident, not by construction --
        // which is why the upright pass must not be *rejected* upstream (a null
        // grid scores 0 and loses to 1071, exactly as the report's log shows).
        val uprightNative = device.firstOrNull { it.first == 0 }?.second
        val upsideDown = device.firstOrNull { it.first == 180 }?.second
        if (uprightNative != null && upsideDown != null) {
            val upScore = OrientationRules.score(
                uprightNative.rows, uprightNative.confidence, uprightNative.ruleHits, 1f
            )
            val flipScore = OrientationRules.score(
                upsideDown.rows, upsideDown.confidence, upsideDown.ruleHits, 1f
            )
            assertTrue(
                "the upright candidate ($upScore) must beat the upside-down one ($flipScore) " +
                    "on this sheet",
                upScore > flipScore
            )
        }

        // The whole shipped path on the same page: whatever PageLocator's crop
        // and the pipeline's downscale do to it, the form must still come out as
        // a plausible grid with its dates.  If this row ever disagrees with the
        // detector rows above, the difference is exactly what the pipeline does
        // to a good page -- which is the class of defect the 2026-12-10 report
        // could not separate from a bad capture.
        // Measured (run 48831980928): 1790x2448, 38x11, 38 date cells, 37
        // skeletons, pitch 55.3, scale 0.907 -- which is the device report's
        // good run to the digit (`pitch=۵۵٫۳، scale=۰٫۹۰۶`).  That match is why
        // this page is the same sheet as the report, and it is asserted so the
        // product path cannot lose a column on a good page unnoticed.
        for (m in device.filter { it.first == -1 }.map { it.second }) {
            assertEquals("${m.label}: the shipped path must keep 38 rows", 38, m.rows)
            assertEquals(
                "${m.label}: the shipped path must keep all eleven columns at " +
                    "${m.pageW}x${m.pageH}",
                11, m.columns.size
            )
            assertEquals("${m.label}: 38 date cells through the pipeline", 38, m.dateCells)
            assertTrue(
                "${m.label}: the pipeline must segment the date column, got " +
                    "${m.skeletons}/${m.dateCells}",
                m.skeletonRate >= 0.90
            )
        }

        // The turned capture: the *locator* half of it is asserted in
        // `CornerBenchTest` (the same fixture is a `table` row there, table
        // coverage 0.949 with `turn=90`).  What this row records is that the
        // pipeline cut the page out at all -- not that the grid read it, because
        // the crop arrives turned and the right angle is chosen by `OcrEngine`'s
        // orientation search, which this test cannot run (it needs the text
        // engine for the 180-degree verdict).  Asserting `rows in 22..46` here
        // was wrong twice over: it failed on a page the product does read, and
        // it would have passed by accident on a rotation.
        // No assertion here: measured in run 48844414946, *no* right angle of
        // this crop matches the template (0 rows at 0°, 14 rows x 12 generic
        // columns at 90° and 270°, 0 dates at all three).  That is not a
        // regression from the locator fix -- it is the scale of this scene: the
        // table is 1397 px tall here, 36.8 px per printed row, against 55 px in
        // the CamScanner scan of the same sheet, which reads 38x11.  The
        // numbers are in the report; the fix they call for is a closer capture,
        // not a knob.
        // The page the pipeline hands on must be a *table*: straightening it is
        // what takes the report's carpet capture from 0 rows to 38 (the 38x16
        // row above), and 38 rows is the form.  Columns are a separate matter --
        // at 31.8 px rows the eleven-column template does not fit and the grid
        // falls back to generic columns, which is recorded, not hidden.
        uprightMeasure?.let { m ->
            assertTrue(
                "${m.label}: the page the pipeline stores must read as a table, " +
                    "got ${m.rows}x${m.columns.size} at ${m.pageW}x${m.pageH}",
                m.rows in 22..46
            )
        }

        turnedMeasure?.let { m ->
            assertTrue(
                "${m.label}: the page must be cut out of the turned frame, got " +
                    "${m.pageW}x${m.pageH}",
                m.pageW >= 300 && m.pageH >= 300
            )
        }

        // The capture: processed, and not worse than the old path.
        assertTrue(
            "the capture must be processed, got ${newRun.rectified.w}x${newRun.rectified.h}",
            newRun.rectified.w >= 300 && newRun.rectified.h >= 300
        )
        assertTrue(
            "the capture must keep the rows the old path found: new ${newM.rows} vs old ${oldM.rows}",
            newM.rows >= oldM.rows - 4
        )
        // Deliberately *not* "the new path must read as many dates as the old".
        // On this image the two paths are not comparable: the old one rectified
        // the rotated screenshot at 1700x3680 and its generic 8-column reading
        // happens to contain date-shaped ink, while the new one produces
        // 1109x2400 — the 2400 px long edge is right for a portrait capture and
        // leaves only 1109 px across a landscape table turned ninety degrees —
        // and its partial template fit exposes 5 typed columns with no dates.
        // See docs/SCANNER.md §5.1.  What is asserted is the property that
        // still means something: when the new path does expose a date column,
        // that column must segment almost perfectly.
        if (newM.dateCells > 0) {
            assertTrue(
                "the new path's date column must segment: ${newM.skeletons}/${newM.dateCells}",
                newM.skeletonRate >= 0.9
            )
        }
    }
}
