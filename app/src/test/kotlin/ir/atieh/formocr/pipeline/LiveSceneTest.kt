package ir.atieh.formocr.pipeline

import java.io.File
import java.io.InputStream
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The live detector, measured on the frames the user actually filmed.
 *
 * `samples/live-scene-05s.jpg`, `-10s` and `-14s` are three stills taken from a
 * screen recording of a phone held over this form: in a metal document holder
 * (00:05), mid-swing over the carpet (00:10), and lying on the carpet (00:14).
 * They are the only fixtures in the repository where **the page is white and the
 * background is also bright**, which is the case the grey cascade is weakest at,
 * and they are the scene the reports come from.
 *
 * This test measures and reports; it does not invent a pass threshold it cannot
 * justify.  What it does assert is that the measurement happened and that the
 * colour path produces a sane mask — a mask that is neither empty nor the whole
 * frame.  The numbers are written to `eval/LIVE-SCENE.md` so a run on CI can be
 * read afterwards, the same way `RealCaptureBenchmarkTest` reports its own.
 */
class LiveSceneTest {

    private class Frame(val name: String, val w: Int, val h: Int, val luma: Gray, val sat: ByteArray)

    /** PPM (P6, 8-bit) reader: the colour path needs chroma, which PGM throws away. */
    private fun loadPpm(name: String): Frame? {
        val stream: InputStream = javaClass.getResourceAsStream("/bench/$name") ?: return null
        stream.use { input ->
            fun token(): String {
                val sb = StringBuilder()
                while (true) {
                    val c = input.read()
                    require(c >= 0) { "truncated PPM header" }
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
            require(token() == "P6") { "not a binary PPM" }
            val w = token().toInt()
            val h = token().toInt()
            require(token().toInt() in 1..255) { "unsupported PPM depth" }
            val rgb = ByteArray(w * h * 3)
            var read = 0
            while (read < rgb.size) {
                val n = input.read(rgb, read, rgb.size - read)
                if (n <= 0) break
                read += n
            }
            require(read == rgb.size) { "truncated PPM: $read of ${rgb.size}" }
            val luma = Gray.of(w, h, 0)
            val sat = ByteArray(w * h)
            for (i in 0 until w * h) {
                val r = rgb[i * 3].toInt() and 0xFF
                val g = rgb[i * 3 + 1].toInt() and 0xFF
                val b = rgb[i * 3 + 2].toInt() and 0xFF
                luma.data[i] = ((r * 299 + g * 587 + b * 114) / 1000).toByte()
                sat[i] = (maxOf(r, g, b) - minOf(r, g, b)).toByte()
            }
            return Frame(name, w, h, luma, sat)
        }
    }

    private fun describe(q: DocumentDetector.Quad?): String {
        if (q == null) return "—"
        return (0 until 4).joinToString(" ") {
            "(${q.x[it].toInt()},${q.y[it].toInt()})"
        }
    }

    /**
     * The table-anchored estimate: does the printed table get found on a frame
     * where the sheet's edge cannot be seen, and does the inferred page land
     * somewhere sane?
     */
    private fun anchored(luma: Gray): String {
        val hint = runCatching { FormGridDetector().hint(luma) }.getOrNull()
            ?: return "no table"
        val page = runCatching { TableAnchoredPage.fromTable(hint, luma.w, luma.h) }.getOrNull()
            ?: return "table ${hint.rows}x${hint.columns}, page refused"
        return "table ${hint.rows}x${hint.columns}, page " +
            page.quad.joinToString(",") { it.toInt().toString() } +
            " (${"%.2f".format(page.confidence)})"
    }

    private fun writeReport(rows: List<String>) {
        val root = sequenceOf("..", ".", "../..").map { File(it) }.firstOrNull {
            File(it, "eval").isDirectory
        } ?: return
        val file = File(root, "eval/LIVE-SCENE.md")
        file.parentFile?.mkdirs()
        file.writeText(
            """
            # Live document detection on the user's own frames

            Measured by `LiveSceneTest` on the three stills in `samples/live-scene-*.jpg`
            (a screen recording of the phone held over this form on a carpet, in a
            metal holder, and on a white floor). "grey" is the existing cascade;
            "colour" is the same cascade on the saturation mask, which is the
            fallback that runs when the grey path finds nothing.

            | frame | size | grey quad | colour mask share | colour quad | table-anchored page |
            |---|---|---|---|---|---|
            ${rows.joinToString("\n") { "| $it |" }}
            """.trimIndent()
        )
    }

    @Test
    fun `the live scene is measured on both detection paths`() {
        val frames = listOf("live-scene-05s.ppm", "live-scene-10s.ppm", "live-scene-14s.ppm")
            .mapNotNull { loadPpm(it) }
        // Loud, not silent: a skipped measurement is indistinguishable from a
        // passing one in a green build, and this test exists only to measure.
        // If `tools/bench/prepare_images.py` did not produce the colour frames,
        // that is a broken pipeline, not a reason to say nothing.
        assertTrue(
            "live-scene fixtures missing: run tools/bench/prepare_images.py " +
                "(expected live-scene-{05,10,14}s.ppm in the test resources)",
            frames.size == 3
        )

        val rows = ArrayList<String>()
        for (f in frames) {
            val grey = DocumentDetector.locate(f.luma)
            val mask = PageColorMask.mask(f.luma, f.sat)
            val share = mask.data.count { it.toInt() != 0 }.toDouble() / (f.w * f.h)
            val colour = DocumentDetector.locate(mask)
            rows += "${f.name} | ${f.w}x${f.h} | ${describe(grey.quad)} | " +
                "${"%.1f".format(share * 100)}% | ${describe(colour.quad)} | ${anchored(f.luma)}"
            println(rows.last())

            assertTrue(
                "${f.name}: the colour mask must not be empty",
                share > 0.0
            )
            assertTrue(
                "${f.name}: the colour mask must not cover the whole frame " +
                    "(a mask of everything proves nothing)",
                share < 0.98
            )
        }
        writeReport(rows)
    }

    @Test
    fun `a saturated background is removed and paper is kept`() {
        // One synthetic tile: paper on the left, a red carpet on the right.
        val w = 64
        val h = 40
        val luma = Gray.of(w, h, 0)
        val sat = ByteArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                if (x < w / 2) {
                    luma.data[i] = 240.toByte()
                    sat[i] = 6
                } else {
                    luma.data[i] = 150.toByte()
                    sat[i] = 120
                }
            }
        }
        val m = PageColorMask.mask(luma, sat)
        assertTrue("paper side is in the mask", (m.data[20 * w + 10].toInt() and 0xFF) == 255)
        assertTrue("carpet side is not", (m.data[20 * w + 50].toInt() and 0xFF) == 0)
    }

    @Test
    fun `yuv saturation matches the rgb definition on a grey frame`() {
        // Neutral chroma (128,128) must read as zero saturation, whatever the luma.
        val w = 8
        val h = 8
        val u = ByteArray(w * h / 4) { 128.toByte() }
        val v = ByteArray(w * h / 4) { 128.toByte() }
        val sat = PageColorMask.saturationFromYuv(w, h, u, w / 2, 1, v, w / 2, 1)
        assertTrue("neutral chroma is unsaturated", sat.all { it.toInt() == 0 })
    }
}
