package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The lattice is the *table's* border, not the sheet's.
 *
 * `PageLocator` uses the form's printed lattice when no paper outline can be
 * found — which is what happened on the user's capture.  Returning that quad
 * unchanged makes the table the whole page, so the sheet's margins, the header
 * band above the table and the outermost columns fall outside the crop.  The
 * export of that path carried **37 rows, 11 columns and no dates at all**.
 *
 * These tests pin the expansion itself.  They do not claim the margin alone
 * fixes that capture: the number that will say so is the row/column count on the
 * real crop, measured in `LiveCaptureTest`.
 */
class LatticeMarginTest {

    private fun quad(l: Float, t: Float, r: Float, b: Float) =
        DocumentDetector.Quad(floatArrayOf(l, r, r, l), floatArrayOf(t, t, b, b))

    @Test
    fun `the lattice grows outward by the given fraction`() {
        val e = PageLocator.expandQuad(quad(100f, 100f, 500f, 700f), 0.05f, 1000, 1000)
        // 400 wide -> 440, 600 tall -> 660, about the same centre.
        assertEquals(80f, e.quad.x[0], 0.01f)
        assertEquals(520f, e.quad.x[1], 0.01f)
        assertEquals(80f, e.quad.y[0], 0.01f)
        assertEquals(720f, e.quad.y[2], 0.01f)
        assertFalse("nothing was in the way", e.clamped)
    }

    @Test
    fun `the shape stays rectangular under perspective`() {
        // A trapezoid: the expansion must scale about the centre, not shear.
        val q = DocumentDetector.Quad(
            floatArrayOf(200f, 600f, 640f, 240f),
            floatArrayOf(120f, 140f, 700f, 690f)
        )
        val e = PageLocator.expandQuad(q, 0.05f, 1000, 1000)
        // Opposite edges keep their parallelism in x for this input.
        assertEquals(
            "left and right stay parallel",
            (q.x[1] - q.x[0]) * 1.1f, (e.quad.x[1] - e.quad.x[0]), 0.5f
        )
        assertFalse(e.clamped)
    }

    @Test
    fun `a lattice at the frame edge is clamped and says so`() {
        val e = PageLocator.expandQuad(quad(2f, 2f, 998f, 998f), 0.05f, 1000, 1000)
        assertTrue("the margin did not fit, which is the case that loses a band", e.clamped)
        assertTrue("and nothing leaves the frame", e.quad.x.all { it in 0f..1000f })
    }

    @Test
    fun `no margin means no change`() {
        val q = quad(100f, 100f, 500f, 700f)
        val e = PageLocator.expandQuad(q, 0f, 1000, 1000)
        assertEquals(q.x[0], e.quad.x[0], 0.001f)
        assertEquals(q.y[2], e.quad.y[2], 0.001f)
    }
}
