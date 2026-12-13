package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rules a dragged corner has to obey.
 *
 * Every one of these is a way the crop could go wrong silently: a corner outside
 * the frame, a quad that folded over itself, or a rectangle so thin that the
 * rectified page has no rows.  A refused drag must leave the previous corners
 * untouched — snapping to something the user did not ask for is how a scanner
 * starts cropping the photograph instead of the form.
 */
class ManualCornersTest {

    private val quad = floatArrayOf(100f, 100f, 700f, 110f, 690f, 900f, 110f, 890f)
    private val w = 800
    private val h = 1000

    @Test
    fun `a drag inside the frame moves one corner and leaves the rest alone`() {
        val moved = ManualCorners.move(quad, 0, 140f, 150f, w, h)
        assertNotNull(moved)
        assertEquals(140f, moved!![0], 0.001f)
        assertEquals(150f, moved[1], 0.001f)
        for (i in 1 until 4) {
            assertEquals(quad[i * 2], moved[i * 2], 0.001f)
            assertEquals(quad[i * 2 + 1], moved[i * 2 + 1], 0.001f)
        }
    }

    @Test
    fun `a drag outside the frame is clamped, not dropped`() {
        val moved = ManualCorners.move(quad, 0, -400f, -400f, w, h)
        assertNotNull(moved)
        assertEquals(0f, moved!![0], 0.001f)
        assertEquals(0f, moved[1], 0.001f)
    }

    @Test
    fun `a drag that folds the quad over itself is refused`() {
        // The top-left corner pulled past the bottom-right one: a bow-tie.
        assertNull(ManualCorners.move(quad, 0, 780f, 980f, w, h))
    }

    @Test
    fun `a drag that leaves a sliver is refused`() {
        // Both top corners on the same spot: an edge shorter than MIN_EDGE_PX.
        assertNull(ManualCorners.move(quad, 1, 105f, 103f, w, h))
    }

    @Test
    fun `the guide rectangle is centred, page-shaped and usable`() {
        val g = ManualCorners.guideRect(w.toFloat(), h.toFloat())
        assertTrue(ManualCorners.usable(g, w, h))
        val cx = (g[0] + g[4]) / 2f
        assertEquals(w / 2f, cx, 1.0f)
        // Portrait: taller than wide, and inside the frame.
        assertTrue(g[5] - g[1] > g[2] - g[0])
        assertTrue(g[0] >= 0f && g[1] >= 0f && g[4] <= w && g[5] <= h)
    }

    @Test
    fun `a real detected quad is accepted unchanged`() {
        assertTrue(ManualCorners.usable(quad, w, h))
        assertEquals(
            "10×8",
            ManualCorners.describe(floatArrayOf(0f, 0f, 10f, 0f, 10f, 8f, 0f, 8f)).substringAfter("دستی ").substringBefore(" ")
        )
    }

    @Test
    fun `nonsense input is refused rather than thrown`() {
        assertNull(ManualCorners.move(floatArrayOf(1f, 2f), 0, 10f, 10f, w, h))
        assertNull(ManualCorners.move(quad, 7, 10f, 10f, w, h))
        assertNull(ManualCorners.move(quad, 0, Float.NaN, 10f, w, h))
        assertNull(ManualCorners.move(quad, 0, 10f, 10f, 4, 4))
    }
}
