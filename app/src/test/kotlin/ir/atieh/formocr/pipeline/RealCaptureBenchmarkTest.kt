package ir.atieh.formocr.pipeline

import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Benchmarks the scanner on the repository's own real photographs.
 *
 * Every other test in this suite runs on synthetic scenes, which proves that
 * the geometry is right but says nothing about a real sensor, a real desk and a
 * real pen.  This one uses the two images the project already ships:
 *
 *  * `samples/۲۰۲۶۱۱۱۲_۲۳۳۵۴۷.jpg` — a **real phone photograph** of the form
 *    (1848x4000, the image the detection docs discuss);
 *  * `samples/CamScanner ۲۰۲۶-۱۲-۰۸ ۲۲.۴۷.jpg` — a **CamScanner scan of the
 *    same form** (1958x2776), i.e. the quality target.
 *
 * Both are decoded with `javax.imageio` — no Android, no model, no network — and
 * the measurements that do not need a recogniser are taken directly:
 *
 *  * the page quad, and the size the page reaches the OCR stage at;
 *  * the grid's row and column counts ([FormGridDetector]);
 *  * how many of the date cells segment into the ten-slot 4-2-2 skeleton that
 *    [DateSkeleton] needs ([DateSkeleton.outline], model-free).
 *
 * The last number is the one that matters: the device report that motivated the
 * scanner read **29/38 dates on the CamScanner scan and 0/38 on the camera
 * capture**, and the log named the skeleton as the reason ("ساختار ۴-۲-۲
 * تشخیص نشد").  The same photograph is also run through the **old** pipeline
 * (outline detector only, rectified at the old 1700 px target) so the two paths
 * are compared on identical pixels.
 *
 * The numbers are written to `eval/SCANNER-BENCHMARK.md` before any assertion
 * runs, so a failing build still leaves its measurements behind (CI commits
 * that file on failure as well as on success).
 */
class RealCaptureBenchmarkTest {

    // ---------------------------------------------------------------- setup

    private fun samplesDir(): File {
        for (candidate in listOf("samples", "../samples", "../../samples")) {
            val d = File(candidate)
            if (d.isDirectory && d.listFiles()?.any { it.name.endsWith(".jpg") } == true) return d
        }
        throw IllegalStateException("cannot find the samples/ directory from ${File(".").absolutePath}")
    }

    /** Largest JPEG whose name contains [needle], or null. */
    private fun pick(dir: File, needle: String): File? =
        dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".jpg", ignoreCase = true) }
            ?.filter { it.name.contains(needle, ignoreCase = true) }
            ?.maxByOrNull { it.length() }

    private fun loadGray(file: File, targetWidth: Int): Gray {
        val img: BufferedImage = ImageIO.read(file)
            ?: throw IllegalStateException("cannot decode ${file.name}")
        val w = img.width
        val h = img.height
        val argb = IntArray(w * h)
        img.getRGB(0, 0, w, h, argb, 0, w)
        val gray = ImageOps.fromArgb(argb, w, h)
        return ImageOps.resizeToWidth(gray, targetWidth)
    }

    private class Measurement(
        val label: String,
        val pageW: Int,
        val pageH: Int,
        val quadFound: Boolean,
        val rows: Int,
        val columns: Int,
        val dateCells: Int,
        val skeletons: Int,
        val cellHeight: Int,
        val elapsedMs: Long
    ) {
        fun row(): String =
            "| $label | ${if (quadFound) "بله" else "خیر"} | ${pageW}x$pageH | " +
                "$rows | $columns | $dateCells | $skeletons | ${cellHeight}px | ${elapsedMs}ms |"
    }

    private fun measure(label: String, page: Gray, quadFound: Boolean, elapsed: Long): Measurement {
        val grid = try {
            FormGridDetector().detect(page)
        } catch (t: Throwable) {
            null
        }
        if (grid == null) {
            return Measurement(label, page.w, page.h, quadFound, 0, 0, 0, 0, 0, elapsed)
        }
        val cells = try {
            CellExtractor.extract(grid, page)
        } catch (t: Throwable) {
            emptyList()
        }
        val dateCells = cells.filter { it.column.kind == ColumnKind.DATE }
        var ok = 0
        for (c in dateCells) {
            val outline = try {
                DateSkeleton.outline(c.image)
            } catch (t: Throwable) {
                null
            }
            if (outline != null && outline.length == 10 && outline[4] == '/' && outline[7] == '/') ok++
        }
        val medianH = dateCells.map { it.image.h }.sorted().let {
            if (it.isEmpty()) 0 else it[it.size / 2]
        }
        return Measurement(
            label, page.w, page.h, quadFound,
            grid.rows, grid.columns.size, dateCells.size, ok, medianH, elapsed
        )
    }

    private fun writeReport(section: String) {
        // Written before any assertion: a red build must still publish its
        // numbers, otherwise a threshold set too high is indistinguishable from
        // a real regression.
        val root = sequenceOf("..", ".", "../..").map { File(it) }.firstOrNull {
            File(it, "eval").isDirectory
        } ?: return
        val file = File(root, "eval/SCANNER-BENCHMARK.md")
        file.parentFile?.mkdirs()
        file.writeText(
            """
            # Scanner benchmark on the repository's real photographs

            Measured by `RealCaptureBenchmarkTest` on the JVM, without a device,
            a model or a network: the page geometry, the grid, and how many date
            cells segment into the 4-2-2 skeleton ([DateSkeleton.outline], which
            needs no recogniser).  Regenerate with `./gradlew test`.

            $section

            "Skeletons" is the number of date cells whose ink segments into the
            ten slots the date reader needs — the exact stage the device log
            named when it read 0 of 38 dates from a camera capture.
            """.trimIndent()
        )
    }

    @Test
    fun `real camera photograph versus CamScanner scan`() {
        val dir = samplesDir()

        // ---- the reference: a CamScanner scan of this form ---------------
        val scanFile = pick(dir, "CamScanner")
        assertNotNull("a CamScanner reference scan must be present in samples/", scanFile)
        val scanRaw = loadGray(scanFile!!, 1700)
        val scanStart = System.currentTimeMillis()
        val scan = ScanPipeline.run(scanRaw, allowExtent = false)
        val scanM = measure("CamScanner (مرجع)", scan.rectified, scan.quad != null, System.currentTimeMillis() - scanStart)

        // ---- the real photograph -----------------------------------------
        val photoFile = pick(dir, "۲۳۳۵۴۷") ?: dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".jpg", ignoreCase = true) }
            // A scan is not a photograph: the fallback must not silently pick
            // one, or this test would compare two scans and prove nothing.
            ?.filterNot {
                it.name.contains("CamScanner", true) ||
                    it.name.contains("SnapScanner", true) ||
                    it.name.contains("Screenshot", true)
            }
            ?.maxByOrNull { it.length() }
        assertNotNull("a real photograph must be present in samples/", photoFile)
        val photoRaw = loadGray(photoFile!!, 2600)

        val newStart = System.currentTimeMillis()
        val newRun = ScanPipeline.run(photoRaw, allowExtent = true)
        val newM = measure(
            "عکس واقعی — خط لولهٔ جدید",
            newRun.rectified,
            newRun.quad != null,
            System.currentTimeMillis() - newStart
        )

        // ---- the same photograph through the old path --------------------
        // Exactly what v1.4.0 did: outline detector only, warp to 1700.
        val oldStart = System.currentTimeMillis()
        val detected = DocumentDetector.locate(photoRaw).quad
        val oldPage = if (detected != null) {
            Perspective.rectify(photoRaw, detected)?.let { Perspective.flattenLighting(it) }
        } else {
            ImageOps.resizeToWidth(photoRaw, 1700)
        } ?: photoRaw
        val oldM = measure(
            "عکس واقعی — مسیر قدیمی (۱۷۰۰px)",
            oldPage,
            detected != null,
            System.currentTimeMillis() - oldStart
        )

        writeReport(
            """
            | path | page found | page size | rows | columns | date cells | skeletons | cell height | time |
            |---|---|---|---|---|---|---|---|---|
            | ${scanM.row()}
            | ${newM.row()}
            | ${oldM.row()}
            """.trimIndent()
        )

        // ---- assertions ---------------------------------------------------
        // The reference must be read as a scan: this is the property the whole
        // project is calibrated on, and a change that breaks it is a regression
        // even if the camera path improves.
        assertTrue(
            "the reference scan must yield a plausible grid, got ${scanM.rows}x${scanM.columns}",
            scanM.rows in 22..46
        )
        assertEquals("the reference scan must keep all eleven columns", 11, scanM.columns)
        assertTrue(
            "the reference scan must segment most dates: ${scanM.skeletons}/${scanM.dateCells}",
            scanM.dateCells > 0 && scanM.skeletons >= scanM.dateCells / 2
        )

        // The photograph must be cut out of its frame and read at least as well
        // as the old path did on the same pixels.  "At least as well" is the
        // honest bar: there is one real photograph in this repository, and a
        // threshold tuned to one image would be a fitted number, not a result.
        assertTrue(
            "the photograph's page must be found (quad=${newRun.quad != null}, " +
                "size=${newRun.rectified.w}x${newRun.rectified.h})",
            newRun.rectified.w >= 300 && newRun.rectified.h >= 300
        )
        assertTrue(
            "the photograph must yield rows, got ${newM.rows} (old path ${oldM.rows})",
            newM.rows >= 20
        )
        assertTrue(
            "the new path must not read fewer date skeletons than the old one: " +
                "new ${newM.skeletons}/${newM.dateCells} vs old ${oldM.skeletons}/${oldM.dateCells}",
            newM.skeletons >= oldM.skeletons
        )
        assertTrue(
            "the new path must not lose rows against the old one: " +
                "new ${newM.rows} vs old ${oldM.rows}",
            newM.rows >= oldM.rows - 4
        )
    }
}
