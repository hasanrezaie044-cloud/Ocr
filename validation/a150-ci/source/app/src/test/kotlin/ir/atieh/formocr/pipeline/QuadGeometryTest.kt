package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The geometry primitives the document stage is built on.
 *
 * These are the pieces whose failure is silent: a mis-ordered quad produces a
 * warp that folds the page through itself, and a convexity test that passes a
 * bow-tie lets that warp happen.  Each case below is one that actually occurred
 * while this stage was being written.
 */
class QuadGeometryTest {

    @Test
    fun `corner order survives a heavy roll`() {
        // A rectangle rolled 40 degrees.  The x+y / x-y trick gets this wrong
        // and swaps two corners; sorting by angle does not.
        val cx = 100f
        val cy = 100f
        val pts = arrayOf(
            floatArrayOf(0f, -60f),   // top
            floatArrayOf(60f, 0f),    // right
            floatArrayOf(0f, 60f),    // bottom
            floatArrayOf(-60f, 0f)    // left
        )
        val a = 0.7 // radians, ~40 degrees
        val x = FloatArray(4) { i ->
            cx + (pts[i][0] * kotlin.math.cos(a) - pts[i][1] * kotlin.math.sin(a)).toFloat()
        }
        val y = FloatArray(4) { i ->
            cy + (pts[i][0] * kotlin.math.sin(a) + pts[i][1] * kotlin.math.cos(a)).toFloat()
        }
        val (ox, oy) = ImageOps.orderQuad(x, y)
        // Still a consistent winding after ordering.
        assertTrue(ImageOps.isConvexQuad(ox, oy))
        // And the sign of the shoelace area is preserved, i.e. no crossing.
        assertEquals(
            Math.signum(ImageOps.quadArea2(x, y)),
            Math.signum(ImageOps.quadArea2(ox, oy)),
            0.0
        )
    }

    @Test
    fun `a bow tie is rejected`() {
        // Corners deliberately out of order: the classic way a contour gets
        // mislabelled, and the failure that turns a warp into a fold.
        val x = floatArrayOf(0f, 100f, 0f, 100f)
        val y = floatArrayOf(0f, 0f, 100f, 100f)
        assertFalse(ImageOps.isConvexQuad(x, y))
    }

    @Test
    fun `a degenerate quad is rejected`() {
        val x = floatArrayOf(10f, 10f, 10f, 10f)
        val y = floatArrayOf(10f, 10f, 10f, 10f)
        assertFalse(ImageOps.isConvexQuad(x, y))
    }

    @Test
    fun `a photographed sheet has four near-right angles`() {
        // Mild keystone: the angles shift by a few degrees, never by 40.
        val x = floatArrayOf(0f, 900f, 940f, 40f)
        val y = floatArrayOf(20f, 0f, 1280f, 1260f)
        val angles = ImageOps.quadCornerAngles(x, y)
        for (a in angles) {
            assertTrue("angle $a should be near a right angle", a in 70.0..110.0)
        }
    }

    @Test
    fun `orderQuad puts the top-left corner first`() {
        // Deliberately shuffled input.
        val x = floatArrayOf(300f, 0f, 300f, 0f)
        val y = floatArrayOf(400f, 0f, 0f, 400f)
        val (ox, oy) = ImageOps.orderQuad(x, y)
        assertEquals(0f, ox[0], 0.5f)
        assertEquals(0f, oy[0], 0.5f)
        assertEquals(300f, ox[1], 0.5f)   // top-right
        assertEquals(0f, oy[1], 0.5f)
    }

    @Test
    fun `enclosed regions keep only what is fully inside`() {
        // A frame with a hole: the hole survives, the border-connected
        // background does not.  This is the test that lets a page cropped by
        // the frame be told apart from a page filling it.
        val g = Gray.of(60, 60, 0)
        for (y in 10..49) for (x in 10..49) g[x, y] = 255
        for (y in 20..39) for (x in 20..39) g[x, y] = 0
        val enclosed = ImageOps.keepEnclosed(g)
        // The 10px ring around the hole is not border connected, so it stays.
        assertEquals(255, enclosed[15, 15].toInt() and 0xFF)
        // The hole itself stays empty.
        assertEquals(0, enclosed[30, 30].toInt() and 0xFF)
    }

    @Test
    fun `a region touching the border is not enclosed`() {
        val g = Gray.of(40, 40, 0)
        for (y in 0..39) for (x in 0..39) g[x, y] = 255
        val enclosed = ImageOps.keepEnclosed(g)
        // Everything was reachable from the border, so nothing is left.
        var any = false
        for (b in enclosed.data) if (b.toInt() != 0) any = true
        assertFalse(any)
    }

    @Test
    fun `ink bounds reports the occupied rectangle`() {
        val g = Gray.of(50, 40, 0)
        g[7, 5] = 255
        g[30, 25] = 255
        val b = ImageOps.inkBounds(g)
        assertNotNull(b)
        assertEquals(7, b!![0])
        assertEquals(5, b[1])
        assertEquals(30, b[2])
        assertEquals(25, b[3])
    }

    @Test
    fun `ink bounds is null for an empty mask`() {
        assertNull(ImageOps.inkBounds(Gray.of(20, 20, 0)))
    }
}
