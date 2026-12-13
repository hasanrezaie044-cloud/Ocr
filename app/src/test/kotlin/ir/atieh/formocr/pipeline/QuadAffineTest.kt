package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The map that turns a dragged corner back into frame coordinates.
 *
 * This is the piece that lets the preview (widget coordinates) and the capture
 * pipeline (analyser coordinates) disagree about size without disagreeing about
 * where the page is.  It is fitted from the detected quad, which is known in
 * both spaces — so the test uses exactly that situation.
 */
class QuadAffineTest {

    /** The widget view: quarter size, offset, and the axis order swapped (a 90° turn). */
    private fun widgetOf(frame: FloatArray): FloatArray {
        val out = FloatArray(8)
        for (i in 0 until 4) {
            // rotate 90° then scale by 0.25 and translate — what a portrait
            // preview does to a landscape analysis frame.
            val x = frame[i * 2]
            val y = frame[i * 2 + 1]
            out[i * 2] = 40f + 0.25f * y
            out[i * 2 + 1] = 12f + 0.25f * x
        }
        return out
    }

    @Test
    fun `a dragged corner is mapped back to the frame it will be cropped from`() {
        val frame = floatArrayOf(100f, 200f, 900f, 210f, 890f, 1400f, 110f, 1390f)
        val widget = widgetOf(frame)
        // The user drags the widget-space top-left 10 px right and 6 px down.
        val dragged = widget.copyOf()
        dragged[0] += 10f
        dragged[1] += 6f
        val back = QuadAffine.manualToFrame(frame, widget, dragged)
        assertNotNull(back)
        // Undo the same rotation/scale by hand: frame x comes from widget y.
        val expectedX = (dragged[1] - 12f) / 0.25f
        val expectedY = (dragged[0] - 40f) / 0.25f
        assertEquals(expectedX, back!![0], 0.5f)
        assertEquals(expectedY, back[1], 0.5f)
        // The corners that were not dragged must come back where they started.
        assertEquals(frame[2], back[2], 0.5f)
        assertEquals(frame[3], back[3], 0.5f)
    }

    @Test
    fun `a quad that maps to something non-convex is refused`() {
        val frame = floatArrayOf(100f, 200f, 900f, 210f, 890f, 1400f, 110f, 1390f)
        val widget = widgetOf(frame)
        // Drag one corner past its neighbour: a bow-tie in widget space.
        val bowTie = widget.copyOf()
        bowTie[0] = widget[4]
        bowTie[1] = widget[5]
        assertNull(QuadAffine.manualToFrame(frame, widget, bowTie))
    }

    @Test
    fun `a degenerate correspondence has no map`() {
        val same = floatArrayOf(10f, 10f, 10f, 10f, 10f, 10f, 10f, 10f)
        assertNull(QuadAffine.fit(same, same))
        assertNull(QuadAffine.invert(doubleArrayOf(0.0, 0.0, 0.0, 0.0, 0.0, 0.0)))
    }

    @Test
    fun `fit and invert round-trip`() {
        val src = floatArrayOf(0f, 0f, 100f, 0f, 100f, 200f, 0f, 200f)
        val dst = floatArrayOf(7f, 3f, 57f, 3f, 57f, 103f, 7f, 103f)   // x0.5 then +7,+3
        val m = QuadAffine.fit(src, dst)
        assertNotNull(m)
        val back = QuadAffine.invert(m!!)
        assertNotNull(back)
        val p = QuadAffine.apply(back!!, 57f, 103f)
        assertEquals(100f, p[0], 0.01f)
        assertEquals(200f, p[1], 0.01f)
    }

    @Test
    fun `a pure scale is available when only the frame size is known`() {
        val quad = floatArrayOf(10f, 20f, 30f, 20f, 30f, 40f, 10f, 40f)
        val scaled = QuadAffine.scaleTo(quad, 3f, 4f)
        assertNotNull(scaled)
        assertEquals(30f, scaled!![0], 0.001f)
        assertEquals(80f, scaled[1], 0.001f)
        assertTrue(QuadAffine.scaleTo(quad, 0f, 1f) == null)
    }
}
