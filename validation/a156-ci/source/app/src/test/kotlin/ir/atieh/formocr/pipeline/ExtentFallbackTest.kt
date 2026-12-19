package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The document detector is the first thing a camera capture meets.  These
 * tests pin the two behaviours that the device log showed being violated:
 *
 *   1. a bright sheet on a dark desk must be found even when its outline
 *      cannot be simplified to four corners (it went to the grid detector
 *      desk-included and came out as 6 rows of a 38-row form);
 *   2. a frame that *is* the page (gallery scan) must keep returning null so
 *      the pipeline uses the whole image — rectifying a crop would break
 *      every gallery import.
 */
class ExtentFallbackTest {

    /** Deterministic pixel noise; no Random seeding issues in CI. */
    private fun lcg(): () -> Int {
        var seed = 20261209L
        return {
            seed = seed * 6364136223846793005L + 1442695040888963407L
            ((seed ushr 33) and 0xFF).toInt()
        }
    }

    private fun desk(w: Int, h: Int, base: Int, spread: Int): Gray {
        val rnd = lcg()
        return Gray(w, h, ByteArray(w * h) { ((base + rnd() % spread + 256) % 256).toByte() })
    }

    private fun fillEllipse(g: Gray, cx: Int, cy: Int, rx: Int, ry: Int, value: Int) {
        for (y in 0 until g.h) {
            for (x in 0 until g.w) {
                val dx = (x - cx).toDouble() / rx
                val dy = (y - cy).toDouble() / ry
                if (dx * dx + dy * dy <= 1.0) g.data[y * g.w + x] = value.toByte()
            }
        }
    }

    private fun fillRect(g: Gray, x0: Int, y0: Int, x1: Int, y1: Int, value: Int) {
        for (y in y0 until y1) {
            for (x in x0 until x1) {
                g.data[y * g.w + x] = value.toByte()
            }
        }
    }

    private fun bbox(q: DocumentDetector.Quad): IntArray = intArrayOf(
        minOf(minOf(q.x[0], q.x[1]), minOf(q.x[2], q.x[3])).toInt(),
        minOf(minOf(q.y[0], q.y[1]), minOf(q.y[2], q.y[3])).toInt(),
        maxOf(maxOf(q.x[0], q.x[1]), maxOf(q.x[2], q.x[3])).toInt(),
        maxOf(maxOf(q.y[0], q.y[1]), maxOf(q.y[2], q.y[3])).toInt()
    )

    @Test
    fun `bright rectangle on a dark desk is found`() {
        val g = desk(420, 300, 55, 28)
        fillRect(g, 70, 35, 350, 265, 212)
        val r = DocumentDetector.locate(g)
        assertNotNull("a bright page on a dark desk must be detected", r.quad)
    }

    @Test
    fun `round bright sheet that defeats the quad stages is still cut out`() {
        // An ellipse never simplifies to a 4-corner outline past the 0.70
        // area rule, so stages 1 and 2 refuse it.  The extent fallback must
        // still hand the pipeline a page-sized crop.
        val g = desk(420, 300, 55, 28)
        fillEllipse(g, 210, 150, 160, 110, 208)
        val r = DocumentDetector.locate(g)
        val q = r.quad
        assertNotNull("stage 3 must crop the sheet by its extent", q)
        val (x0, y0, x1, y1) = bbox(q!!)
        // Extremes of the fitted quad must match the bright blob's extent.
        assertTrue("left edge $x0 not within the blob", x0 in 35..75)
        assertTrue("right edge $x1 not within the blob", x1 in 345..385)
        assertTrue("top edge $y0 not within the blob", y0 in 25..65)
        assertTrue("bottom edge $y1 not within the blob", y1 in 235..275)
    }

    @Test
    fun `a frame that is nothing but paper returns no document`() {
        // Gallery scans look like this: paper fills the frame, no background
        // anywhere.  Returning null is the contract — the grid detector runs
        // on the whole image and 2/3 of the eval suite depends on it.
        val g = Gray(420, 297, ByteArray(420 * 297) { (214 + (it % 3) * 6).toByte() })
        val r = DocumentDetector.locate(g)
        assertEquals(null, r.quad)
    }
}
