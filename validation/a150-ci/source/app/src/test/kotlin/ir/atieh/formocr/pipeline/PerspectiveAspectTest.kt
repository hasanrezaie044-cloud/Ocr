package ir.atieh.formocr.pipeline

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The page's aspect ratio after rectification.
 *
 * The numbers in the first test are not invented: they are the projection, in
 * Python, of an A4 rectangle (210x297 mm) through a pinhole camera with
 * f = 1500 px on a 1200x1600 frame, tilted 30 degrees, yawed 10 and rolled 3.
 * The true short:long ratio is 0.7071 and the quad's own sides give 0.7857 —
 * 11.1 % too wide — which is the error this stage exists to remove.
 */
class PerspectiveAspectTest {

    private fun quad(x: FloatArray, y: FloatArray) = DocumentDetector.Quad(x, y)

    /** An axis-aligned rectangle of the given short:long ratio. */
    private fun rectangle(width: Float, height: Float) = quad(
        floatArrayOf(100f, 100f + width, 100f + width, 100f),
        floatArrayOf(100f, 100f, 100f + height, 100f + height)
    )

    @Test
    fun `an A4 page projected at thirty degrees is measured to within a percent`() {
        val q = quad(
            floatArrayOf(357.692f, 848.217f, 824.703f, 425.349f),
            floatArrayOf(457.308f, 463.401f, 1037.958f, 1006.670f)
        )
        val aspect = Perspective.measureAspect(q, 1200, 1600)

        // The quad's sides are 11 % wide; the measurement must not be.
        assertTrue(
            "the test is only meaningful if the sides are wrong: ${aspect.measured}",
            abs(aspect.measured - Perspective.A4_RATIO) > 0.03
        )
        assertEquals(
            "measured short:long must be A4",
            Perspective.A4_RATIO, aspect.ratio, 0.01
        )
        assertTrue(
            "A4 must be normalised, not merely close: ${aspect.source}",
            aspect.source == Perspective.AspectSource.A4
        )
        assertNotNull("the focal length is what the estimate rests on", aspect.focal)
    }

    @Test
    fun `a quad with no perspective keeps the ratio its sides give`() {
        // Parallel sides: there is no vanishing point, so no perspective to
        // undo and the sides are the truth.
        val aspect = Perspective.measureAspect(rectangle(400f, 1000f), 1200, 1600)
        assertEquals(Perspective.AspectSource.MEAN_SIDES, aspect.source)
        assertEquals(0.4, aspect.ratio, 0.002)
    }

    @Test
    fun `a flat A4-shaped crop keeps its measured ratio`() {
        // 1000 x 1400 is 0.7143 against A4's 0.7071.  With no perspective there
        // is nothing to correct, and normalising here was measured to cost the
        // calibrated reference scan two of its 38 date skeletons, so the A4
        // prior is not applied to a ratio the sides already measure.
        val aspect = Perspective.measureAspect(rectangle(1000f, 1400f), 1600, 2000)
        assertEquals(Perspective.AspectSource.MEAN_SIDES, aspect.source)
        assertEquals(0.7143, aspect.ratio, 0.001)
    }

    @Test
    fun `a sheet that is not A4-shaped is not forced to A4`() {
        // US Letter is 8.5:11 = 0.773, which is 9 % from A4.
        val aspect = Perspective.measureAspect(rectangle(1000f, 1294f), 1600, 2000)
        assertEquals(Perspective.AspectSource.MEAN_SIDES, aspect.source)
        assertEquals(0.773, aspect.ratio, 0.01)
    }

    @Test
    fun `the real photograph's page quad is not turned into a square`() {
        // Measured on the 2992x2992 capture: the sheet's own four corners.  Its
        // perspective is too weak for the vanishing points to support a
        // Zhang-He estimate -- unguarded, that estimate returns 1.000 here and
        // would rectify a sheet of A4 into a square.
        val q = quad(
            floatArrayOf(215f, 2717f, 2705f, 239f),
            floatArrayOf(628f, 616f, 2436f, 2436f)
        )
        val aspect = Perspective.measureAspect(q, 2992, 2992)
        assertTrue(
            "the ratio must stay page-like, not square: ${aspect.ratio} from ${aspect.source}",
            aspect.ratio in 0.69..0.74
        )
        // 0.7303: A4 is 3.3 % away, and the measurement is not good enough to
        // claim the sheet is A4, so no prior is imposed.
        assertEquals(Perspective.AspectSource.MEAN_SIDES, aspect.source)
        assertEquals(0.7303, aspect.ratio, 0.002)
    }

    @Test
    fun `rectifying an A4-shaped crop keeps A4 proportions`() {
        // A sheet at A4's ratio on a dark desk.
        val frame = Gray.of(800, 1100, 150)
        for (y in 100 until 950) {
            for (x in 100 until 700) frame[x, y] = 245
        }
        val q = quad(
            floatArrayOf(100f, 700f, 700f, 100f),
            floatArrayOf(100f, 100f, 950f, 950f)
        )
        val page = Perspective.rectify(frame, q, 1000)
        assertNotNull(page)
        val ratio = page!!.w.toDouble() / page.h
        // The margin is added on both edges, so the output ratio is A4 pulled a
        // little towards 1; 2 % is the room that leaves.
        assertEquals("rectified page must be A4-shaped", Perspective.A4_RATIO, ratio, 0.02)
        assertTrue("and upright", page.h > page.w)
    }
}
