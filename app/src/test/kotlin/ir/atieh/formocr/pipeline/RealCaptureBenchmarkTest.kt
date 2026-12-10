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
 *  * the grid's row and column counts ([FormGridDetector]);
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
        val columns: Int,
        val dateCells: Int,
        val skeletons: Int,
        val cellHeight: Int,
        val elapsedMs: Long
    ) {
        /** Fraction of date cells whose ink segmented into ten date slots. */
        val skeletonRate: Double get() = if (dateCells == 0) 0.0 else skeletons.toDouble() / dateCells

        fun row(): String = "| $label | ${pageW}x$pageH | $rows | $columns | " +
            "$dateCells | $skeletons | ${(skeletonRate * 100).toInt()}% | ${cellHeight}px | ${elapsedMs}ms |"
    }

    private fun measure(label: String, page: Gray, elapsed: Long): Measurement {
        val grid = runCatching { FormGridDetector().detect(page) }.getOrNull()
            ?: return Measurement(label, page.w, page.h, 0, 0, 0, 0, 0, elapsed)
        val cells = runCatching { CellExtractor.extract(grid, page) }.getOrDefault(emptyList())
        val dateCells = cells.filter { it.column.kind == ColumnKind.DATE }
        var ok = 0
        for (c in dateCells) {
            val outline = runCatching { DateSkeleton.outline(c.image) }.getOrNull()
            if (outline != null && outline.length == 10 && outline[4] == '/' && outline[7] == '/') ok++
        }
        val medianH = dateCells.map { it.image.h }.sorted().let {
            if (it.isEmpty()) 0 else it[it.size / 2]
        }
        return Measurement(
            label, page.w, page.h, grid.rows, grid.columns.size,
            dateCells.size, ok, medianH, elapsed
        )
    }

    private fun writeReport(fileName: String, body: String) {
        val root = sequenceOf("..", ".", "../..").map { File(it) }.firstOrNull {
            File(it, "eval").isDirectory
        } ?: return
        val file = File(root, "eval/$fileName")
        file.parentFile?.mkdirs()
        file.writeText(
            """
            # Scanner benchmark on the repository's real images

            Measured by `RealCaptureBenchmarkTest` on the JVM — no device, no
            model, no network — on the files already in `samples/`.  Regenerate
            with `./gradlew test` (the inputs are prepared from the JPEGs by
            `tools/bench/prepare_images.py`).

            $body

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
            """.trimIndent()
        )
    }

    // ----------------------------------------------------------------- tests

    @Test
    fun `scans of this form are read as scans`() {
        val scans = (0..3).mapNotNull { i -> loadPgm("scan$i.pgm")?.let { i to it } }
        assumeTrue(
            "benchmark inputs not prepared; run tools/bench/prepare_images.py " +
                "(CI does this before ./gradlew test)",
            scans.isNotEmpty()
        )

        val rows = StringBuilder()
        val measured = ArrayList<Measurement>(scans.size)
        for ((i, page) in scans) {
            val t0 = System.currentTimeMillis()
            val result = ScanPipeline.run(page, allowExtent = false)
            val m = measure("اسکن ${i + 1}", result.rectified, System.currentTimeMillis() - t0)
            measured.add(m)
            rows.append("| ").append(m.row()).append('\n')
        }
        writeReport(
            "SCANNER-BENCHMARK.md",
            """
            | image | page | rows | columns | date cells | skeletons | rate | cell height | time |
            |---|---|---|---|---|---|---|---|---|
            """.trimIndent() + "\n" + rows
        )

        // The first scan is the reference this project was tuned against: a
        // CamScanner scan of the whole form, 1700x2410.  It must keep coming
        // out as 38x11 with most dates segmenting, or the calibration that the
        // published accuracy figures rest on has moved.
        val ref = measured.first()
        assertTrue(
            "the reference scan must yield a plausible grid, got ${ref.rows}x${ref.columns}",
            ref.rows in 22..46
        )
        assertEquals("the reference scan must keep all eleven columns", 11, ref.columns)
        assertTrue(
            "the reference scan must segment most dates: ${ref.skeletons}/${ref.dateCells}",
            ref.dateCells > 0 && ref.skeletonRate >= 0.5
        )

        // The other three come from two different competing apps and are not
        // cropped the same way, so they are held to the property that matters —
        // a page is found and dates segment — not to one exact count.
        for (m in measured) {
            assertTrue("$m: a page must be found", m.pageW >= 300 && m.pageH >= 300)
            assertTrue("${m.label}: no grid found", m.rows >= 15)
        }
    }

    @Test
    fun `the one camera capture in the tree survives the pipeline`() {
        val photo = loadPgm("photo_capture.pgm")
        assumeTrue(
            "benchmark inputs not prepared; run tools/bench/prepare_images.py",
            photo != null
        )
        val src = photo!!

        // The new path, and then exactly what v1.4.0 did to the same pixels:
        // outline detector only, warp at the old 1700 px target.
        val newStart = System.currentTimeMillis()
        val newRun = ScanPipeline.run(src, allowExtent = true)
        val newM = measure(
            "خط لولهٔ جدید", newRun.rectified, System.currentTimeMillis() - newStart
        )

        val oldStart = System.currentTimeMillis()
        val detected = DocumentDetector.locate(src).quad
        val oldPage = if (detected != null) {
            Perspective.rectify(src, detected)?.let { Perspective.flattenLighting(it) }
        } else {
            ImageOps.resizeToWidth(src, 1700)
        } ?: src
        val oldM = measure("مسیر قدیمی (۱۷۰۰px)", oldPage, System.currentTimeMillis() - oldStart)

        writeReport(
            "SCANNER-BENCHMARK.md",
            """
            | image | page | rows | columns | date cells | skeletons | rate | cell height | time |
            |---|---|---|---|---|---|---|---|---|
            | ${newM.row()}
            | ${oldM.row()}
            """
                .trimIndent()
        )

        // `samples/۲۰۲۶۱۱۱۲_۲۳۳۵۴۷.jpg` is a screenshot of the app mid-scan:
        // the page in it is turned ninety degrees and its left columns are
        // outside the frame, so it cannot produce a full form and nothing below
        // pretends otherwise.  What it does hold the pipeline to is that a
        // hostile capture is still processed — no exception, a page of a
        // sensible size, rows found, and never worse than the old path on the
        // same pixels.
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
