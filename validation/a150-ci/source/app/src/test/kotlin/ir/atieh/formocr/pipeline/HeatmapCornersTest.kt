package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The decoding half of stage 1: what makes a heatmap a page, and what makes it
 * "no answer, fall back to the traditional detector".
 */
class HeatmapCornersTest {

    private fun heatmap(w: Int, h: Int, channels: Int) = FloatArray(w * h * channels)

    private fun peak(map: FloatArray, w: Int, h: Int, channel: Int, x: Int, y: Int, value: Float) {
        map[channel * w * h + y * w + x] = value
    }

    private fun blob(map: FloatArray, w: Int, h: Int, x: Int, y: Int, value: Float) {
        for (dy in -1..1) {
            for (dx in -1..1) {
                if (dx == 0 && dy == 0) continue
                map[(y + dy) * w + x + dx] = value * 0.5f
            }
        }
        map[y * w + x] = value
    }

    @Test
    fun `four channels are read one corner each and ordered`() {
        val w = 32; val h = 32
        val map = heatmap(w, h, 4)
        // Deliberately out of order: BR, TL, BL, TR.
        peak(map, w, h, 0, 24, 25, 0.70f)
        peak(map, w, h, 1, 6, 6, 0.90f)
        peak(map, w, h, 2, 5, 24, 0.60f)
        peak(map, w, h, 3, 25, 7, 0.80f)
        val r = HeatmapCorners.decode(map, w, h, 4)
        assertNotNull(r)
        // TL, TR, BR, BL after ordering.
        assertEquals(6f, r!!.x[0], 0.01f); assertEquals(6f, r.y[0], 0.01f)
        assertEquals(25f, r.x[1], 0.01f); assertEquals(7f, r.y[1], 0.01f)
        assertEquals(24f, r.x[2], 0.01f); assertEquals(25f, r.y[2], 0.01f)
        assertEquals(5f, r.x[3], 0.01f); assertEquals(24f, r.y[3], 0.01f)
        assertEquals(0.75, r.confidence, 0.001)
        assertEquals(4, r.channels)
    }

    @Test
    fun `a channel with no peak refuses the whole answer`() {
        val w = 32; val h = 32
        val map = heatmap(w, h, 4)
        peak(map, w, h, 0, 6, 6, 0.9f)
        peak(map, w, h, 1, 25, 6, 0.9f)
        peak(map, w, h, 2, 25, 25, 0.9f)
        peak(map, w, h, 3, 6, 25, 0.10f)      // below MIN_PEAK
        assertNull(HeatmapCorners.decode(map, w, h, 4))
    }

    @Test
    fun `a single channel with four blobs is decoded`() {
        val w = 64; val h = 64
        val map = heatmap(w, h, 1)
        blob(map, w, h, 10, 10, 0.9f)
        blob(map, w, h, 50, 12, 0.85f)
        blob(map, w, h, 48, 52, 0.8f)
        blob(map, w, h, 12, 50, 0.75f)
        val r = HeatmapCorners.decode(map, w, h, 1)
        assertNotNull(r)
        assertEquals(10f, r!!.x[0], 1.01f); assertEquals(10f, r.y[0], 1.01f)
        assertEquals(50f, r.x[1], 1.01f); assertEquals(12f, r.y[1], 1.01f)
        assertTrue(r.confidence in 0.7..0.9)
        assertEquals(1, r.channels)
    }

    @Test
    fun `a weaker fifth blob does not displace a corner`() {
        val w = 64; val h = 64
        val map = heatmap(w, h, 1)
        blob(map, w, h, 10, 10, 0.9f)
        blob(map, w, h, 50, 12, 0.85f)
        blob(map, w, h, 48, 52, 0.8f)
        blob(map, w, h, 12, 50, 0.75f)
        blob(map, w, h, 30, 30, 0.40f)        // a shadow the model also liked
        val r = HeatmapCorners.decode(map, w, h, 1)
        assertNotNull(r)
        val xs = r!!.x.toList()
        assertTrue("the shadow must not become a corner: $xs", xs.none { kotlin.math.abs(it - 30f) < 2f })
    }

    @Test
    fun `two peaks closer than the separation radius are one corner`() {
        val w = 64; val h = 64
        val map = heatmap(w, h, 1)
        blob(map, w, h, 10, 10, 0.9f)
        blob(map, w, h, 12, 10, 0.88f)        // 2 px away: the same corner twice
        blob(map, w, h, 50, 12, 0.85f)
        blob(map, w, h, 48, 52, 0.8f)
        // Only three distinct corners remain, which is not a page.
        assertNull(HeatmapCorners.decode(map, w, h, 1))
    }

    @Test
    fun `corners are scaled from the model input back to the image`() {
        val w = 16; val h = 16
        val map = heatmap(w, h, 4)
        peak(map, w, h, 0, 2, 2, 0.9f)
        peak(map, w, h, 1, 13, 2, 0.9f)
        peak(map, w, h, 2, 13, 13, 0.9f)
        peak(map, w, h, 3, 2, 13, 0.9f)
        // A 16x16 model input for an 800x800 frame.
        val r = HeatmapCorners.decode(map, w, h, 4, scaleX = 50f, scaleY = 50f)
        assertNotNull(r)
        assertEquals(100f, r!!.x[0], 0.01f)
        assertEquals(650f, r.x[1], 0.01f)
        val share = HeatmapCorners.share(r, 800, 800)
        // 550x550 out of 800x800 is 47 % of the frame.
        assertEquals(0.4727, share, 0.001)
    }

    @Test
    fun `an empty map and nonsense sizes are refused, not thrown`() {
        assertNull(HeatmapCorners.decode(FloatArray(0), 0, 0, 4))
        assertNull(HeatmapCorners.decode(FloatArray(64), 8, 8, 9))
        assertNull(HeatmapCorners.decode(FloatArray(63), 8, 8, 1))
        assertNull(HeatmapCorners.decode(FloatArray(32 * 32).also { it.fill(0.01f) }, 32, 32, 1))
    }

    @Test
    fun `a five channel map skips the background channel`() {
        val w = 32; val h = 32
        val map = heatmap(w, h, 5)
        // The background channel is the brightest thing in the tensor; reading
        // it as the first corner would put a corner in the middle of the page.
        peak(map, w, h, 0, 16, 16, 0.99f)
        peak(map, w, h, 1, 6, 6, 0.90f)
        peak(map, w, h, 2, 26, 6, 0.90f)
        peak(map, w, h, 3, 26, 26, 0.90f)
        peak(map, w, h, 4, 6, 26, 0.90f)
        val r = HeatmapCorners.decode(map, w, h, 5)
        assertNotNull(r)
        assertEquals(6f, r!!.x[0], 0.01f); assertEquals(6f, r.y[0], 0.01f)
        assertTrue(r.x.toList().none { kotlin.math.abs(it - 16f) < 2f })
    }

    @Test
    fun `touching one border is a crop, not the whole frame`() {
        val w = 32; val h = 32
        val map = heatmap(w, h, 4)
        // The sheet runs off the top-left of the frame: honest, and the warp
        // still has three sides to work with.
        peak(map, w, h, 0, 0, 0, 0.9f)
        peak(map, w, h, 1, 26, 4, 0.9f)
        peak(map, w, h, 2, 26, 27, 0.9f)
        peak(map, w, h, 3, 3, 27, 0.9f)
        assertNotNull(HeatmapCorners.decode(map, w, h, 4))
    }

    @Test
    fun `a quad that hugs the heatmap border is the frame, not a page`() {
        val w = 32; val h = 32
        val map = heatmap(w, h, 4)
        peak(map, w, h, 0, 0, 0, 0.9f)
        peak(map, w, h, 1, w - 1, 0, 0.9f)
        peak(map, w, h, 2, w - 1, h - 1, 0.9f)
        peak(map, w, h, 3, 0, h - 1, 0.9f)
        assertNull(HeatmapCorners.decode(map, w, h, 4))
    }
}
