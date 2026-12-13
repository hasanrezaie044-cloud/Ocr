package ir.atieh.formocr.pipeline

import java.io.File
import java.io.InputStream
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The capture the app itself produced on the user's own report.
 *
 * `samples/live-capture-lattice-2158.jpg` is the rectified page from the review
 * screen (the crop labelled «از شبکهٔ جدول فرم»), and its export carried 37 rows,
 * 11 columns and an empty date for every row.  This test runs the same pipeline
 * on that page and reports what it measures, so the claim "37/11" can be checked
 * against the detector instead of against a CSV.
 */
class LiveCaptureTest {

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
                }
            }
            require(token() == "P5") { "not a binary PGM" }
            val w = token().toInt()
            val h = token().toInt()
            require(token().toInt() in 1..255)
            val data = ByteArray(w * h)
            var read = 0
            while (read < data.size) {
                val n = input.read(data, read, data.size - read)
                if (n <= 0) break
                read += n
            }
            require(read == data.size) { "truncated PGM" }
            return Gray(w, h, data)
        }
    }

    @Test
    fun `the lattice crop from the review screen is measured`() {
        val page = loadPgm("live-capture-lattice-2158.pgm")
        assertTrue("fixture missing: run tools/bench/prepare_images.py", page != null)
        // The fixture is already the rectified crop the review screen showed, so
        // the grid detector is run on it directly -- that is the stage whose
        // output the CSV reflects (rows and columns), not the page locator.
        val grid = FormGridDetector().detect(page!!)
        val line = "live-capture-lattice: ${page.w}x${page.h} " +
            "rows=${grid?.rows ?: 0} cols=${grid?.columns?.size ?: 0} " +
            "template=${grid?.templateMatched} pitch=${grid?.pitch} " +
            "confidence=${grid?.confidence}"
        println(line)
        writeReport(listOf(line))
        // The page is a rectified crop of this form; a lattice crop that lost its
        // outer columns is exactly what the user's CSV shows.
        assertTrue("the pipeline must at least find a grid on it", grid != null)
    }

    private fun writeReport(lines: List<String>) {
        val root = sequenceOf("..", ".", "../..").map { File(it) }.firstOrNull {
            File(it, "eval").isDirectory
        } ?: return
        val file = File(root, "eval/LIVE-CAPTURE.md")
        file.parentFile?.mkdirs()
        file.writeText(
            "# The review screen's own lattice crop, measured\n\n" +
                "From `samples/live-capture-lattice-2158.jpg`. The export of this " +
                "capture carried 37 rows, 11 columns and an empty date in every row.\n\n" +
                lines.joinToString("\n") { "- $it" } + "\n"
        )
    }
}
