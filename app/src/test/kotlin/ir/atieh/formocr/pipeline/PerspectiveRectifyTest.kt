package ir.atieh.formocr.pipeline

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for [Perspective.rectify].
 *
 * The released v1.1.0/v1.2.0 build crashed on **every** camera capture and
 * every manual crop confirmation with
 * `ArrayIndexOutOfBoundsException: length=8; index=8` — one line reading
 * `h[8]` on the 8-element homography returned by [ImageOps.solveHomography].
 * Gallery imports survived only because they produced no quad, so the warp
 * never ran.
 *
 * These tests execute the exact code path that crashed, on plain JVM.
 */
class PerspectiveRectifyTest {

    /** A bright skewed sheet on a dark desk, rasterised as a quad. */
    private fun sheetScene(): Gray {
        val w = 480
        val h = 640
        val g = Gray(w, h, ByteArray(w * h) { 40.toByte() })
        val pts = listOf(
            intArrayOf(80, 50),
            intArrayOf(420, 30),
            intArrayOf(460, 590),
            intArrayOf(40, 610)
        )
        // Scanline polygon fill (even-odd rule via edge crossings).
        for (y in 0 until h) {
            val xs = ArrayList<Double>()
            for (i in pts.indices) {
                val a = pts[i]
                val b = pts[(i + 1) % pts.size]
                val ya = a[1].toDouble(); val yb = b[1].toDouble()
                if (y + 0.5 < minOf(ya, yb) || y + 0.5 >= maxOf(ya, yb)) continue
                xs += a[0] + (b[0] - a[0]) * ((y + 0.5 - ya) / (yb - ya))
            }
            xs.sort()
            var i = 0
            while (i + 1 < xs.size) {
                val x0 = xs[i].toInt().coerceIn(0, w - 1)
                val x1 = xs[i + 1].toInt().coerceIn(0, w - 1)
                for (x in x0..x1) g.data[y * w + x] = 225.toByte()
                i += 2
            }
        }
        return g
    }

    private val quad = DocumentDetector.Quad(
        floatArrayOf(80f, 420f, 460f, 40f),
        floatArrayOf(50f, 30f, 590f, 610f)
    )

    @Test
    fun `rectify runs without throwing and returns a portrait page`() {
        val out = Perspective.rectify(sheetScene(), quad)
        assertNotNull("rectify must produce a page, not throw", out)
        out!!
        // TARGET_LONG_EDGE is 1700; after margins the long edge lands near it.
        assertTrue("unexpected width ${out.w}", out.w in 1000..1300)
        assertTrue("unexpected height ${out.h}", out.h in 1600..1850)
        assertTrue("output must stay portrait", out.h > out.w)
    }

    @Test
    fun `rectify output keeps the sheet bright`() {
        val out = Perspective.rectify(sheetScene(), quad)!!
        // The centre of the sheet is light (225), not the desk (40).
        val centre = out[out.w / 2, out.h / 2]
        assertTrue("centre brightness $centre should be paper-like", centre > 150)
        val upper = out[out.w / 2, out.h / 4]
        assertTrue("upper-centre brightness $upper should be paper-like", upper > 100)
    }

    @Test
    fun `rectify refuses a degenerate collinear quad without throwing`() {
        val src = sheetScene()
        val bad = DocumentDetector.Quad(
            floatArrayOf(100f, 200f, 300f, 400f),
            floatArrayOf(200f, 200f, 200f, 200f) // all collinear
        )
        // Must not throw; null (or a degenerate-but-harmless page) is fine.
        Perspective.rectify(src, bad)
    }

    @Test
    fun `a flipped quad (bow-tie) does not take the process down`() {
        val src = sheetScene()
        val bowTie = DocumentDetector.Quad(
            floatArrayOf(80f, 460f, 420f, 40f),
            floatArrayOf(50f, 590f, 30f, 610f)
        )
        // Only the no-crash guarantee matters here; geometry of a bow-tie is
        // meaningless by definition.
        Perspective.rectify(src, bowTie)
    }
}
