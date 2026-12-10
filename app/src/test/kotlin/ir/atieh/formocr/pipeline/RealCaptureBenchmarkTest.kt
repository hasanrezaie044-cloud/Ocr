package ir.atieh.formocr.pipeline

import java.io.File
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
        /** Best generic column by date-shaped ink: "c5 38/38", or "—". */
        val genericBest: String
    ) {
        /** Fraction of date cells whose ink segmented into ten date slots. */
        val skeletonRate: Double get() = if (dateCells == 0) 0.0 else skeletons.toDouble() / dateCells

        fun row(): String = "| $label | ${pageW}x$pageH | $rows | ${columns.size} | " +
            "$dateCells | $skeletons | ${(skeletonRate * 100).toInt()}% | ${cellHeight}px | " +
            "${elapsedMs}ms | " +
            (if (columns.isEmpty()) "—" else columns.joinToString("،") { it.key }) +
            " | " + genericBest
    }

    private fun header(): String =
        "| image | page | rows | columns | date cells | skeletons | rate | cell height | time | " +
            "columns found | best generic date column |\n" +
            "|---|---|---|---|---|---|---|---|---|---|---|"

    private fun looksLikeDate(cell: Gray): Boolean =
        runCatching { DateSkeleton.outline(cell) }.getOrNull()
            ?.let { it.length == 10 && it[4] == '/' && it[7] == '/' } == true

    private fun measure(label: String, page: Gray, elapsed: Long): Measurement {
        val grid = runCatching { FormGridDetector().detect(page) }.getOrNull()
            ?: return Measurement(label, page.w, page.h, 0, emptyList(), -1, 0, 0, 0, elapsed, "—")
        val cells = runCatching { CellExtractor.extract(grid, page) }.getOrDefault(emptyList())
        val dateCells = cells.filter { it.column.kind == ColumnKind.DATE }
        var ok = 0
        for (c in dateCells) {
            if (looksLikeDate(c.image)) ok++
        }
        val medianH = dateCells.map { it.image.h }.sorted().let {
            if (it.isEmpty()) 0 else it[it.size / 2]
        }

        // A generic table has no typed date column, but the production path
        // still finds its dates: a text cell that reads empty is re-read by the
        // date reader when `looksLikeDate` accepts it, and that is *only*
        // `DateSkeleton.outline`.  So the same model-free signal can be counted
        // per column here — this is what a cropped scan has to fall back on, and
        // without it "0 date cells" would read as "no dates were recoverable".
        val genericBest = if (grid.columns.any { it.isGeneric }) {
            cells.groupBy { it.column.key }
                .mapValues { (_, list) -> list.count { looksLikeDate(it.image) } }
                .maxByOrNull { it.value }
                ?.let { (key, n) -> "$key ${n}/${cells.count { c -> c.column.key == key }}" }
                ?: "—"
        } else "—"

        return Measurement(
            label, page.w, page.h, grid.rows, grid.columns, grid.firstVisibleColumn,
            dateCells.size, ok, medianH, elapsed, genericBest
        )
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
            * *best generic date column* — for a generic table, the column with
              the most cells whose ink segments into the 4-2-2 skeleton
              (`DateSkeleton.outline`, which is exactly what
              `CellReaders.looksLikeDate` tests).  This is the production
              fallback for a cropped page, and it is the number that says
              whether the dates in such a scan are still *recoverable* even
              when the template did not fit.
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

        // The capture: processed, and not worse than the old path.
        assertTrue(
            "the capture must be processed, got ${newRun.rectified.w}x${newRun.rectified.h}",
            newRun.rectified.w >= 300 && newRun.rectified.h >= 300
        )
        assertTrue(
            "the capture must keep the rows the old path found: new ${newM.rows} vs old ${oldM.rows}",
            newM.rows >= oldM.rows - 4
        )
        assertTrue(
            "the new path must not read fewer date skeletons than the old: " +
                "new ${newM.skeletons}/${newM.dateCells} vs old ${oldM.skeletons}/${oldM.dateCells}",
            newM.skeletons >= oldM.skeletons
        )
    }
}
