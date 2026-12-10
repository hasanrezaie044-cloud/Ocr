package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rotation mapping the camera path now depends on.
 *
 * The capture used to rotate with `Bitmap.createBitmap(matrix)`, allocating a
 * second full-frame colour bitmap (49 MB at 4080x3060) just to copy it.  It now
 * reads the decoded bitmap row by row and writes straight into the greyscale
 * page through [ImageOps.rotatedIndex], so this arithmetic *is* the rotation —
 * a transposed or mirror-imaged page would reach the detector sideways.
 *
 * The tests are on a 3x2 frame (w=3, h=2) so that every axis is distinguishable:
 * a mapping that swapped x and y, or that mirrored instead of rotating, cannot
 * pass all four.
 */
class ImageOpsRotationTest {

    private val w = 3
    private val h = 2

    /**
     * Source pixels carry their own index, so the destination tells us exactly
     * which source pixel the mapping picked.
     */
    private fun source(): IntArray = IntArray(w * h) { i -> 0xFF000000.toInt() or (i * 16 shl 16) }

    private fun srcX(i: Int) = i % w
    private fun srcY(i: Int) = i / w

    @Test
    fun `sizes swap on quarter turns only`() {
        assertEquals(listOf(3, 2), ImageOps.rotatedSize(w, h, 0).toList())
        assertEquals(listOf(2, 3), ImageOps.rotatedSize(w, h, 90).toList())
        assertEquals(listOf(3, 2), ImageOps.rotatedSize(w, h, 180).toList())
        assertEquals(listOf(2, 3), ImageOps.rotatedSize(w, h, 270).toList())
        // and -90 is 270, which a camera may report after a front-facing flip
        assertEquals(listOf(2, 3), ImageOps.rotatedSize(w, h, -90).toList())
    }

    @Test
    fun `the mapping is a bijection for every rotation`() {
        for (r in intArrayOf(0, 90, 180, 270)) {
            val size = ImageOps.rotatedSize(w, h, r)
            val seen = BooleanArray(w * h)
            for (dy in 0 until size[1]) for (dx in 0 until size[0]) {
                val i = ImageOps.rotatedIndex(dx, dy, size[0], size[1], r)
                assertTrue("rotation $r maps out of the source: $i", i in 0 until w * h)
                assertTrue("rotation $r maps $i twice", !seen[i])
                seen[i] = true
            }
            assertTrue("rotation $r left a source pixel unread", seen.all { it })
        }
    }

    @Test
    fun `quarter turns are clockwise, and the corners land where they must`() {
        // Clockwise: the source's top-left goes to the destination's top-right.
        run {
            val size = ImageOps.rotatedSize(w, h, 90)
            val tl = ImageOps.rotatedIndex(size[0] - 1, 0, size[0], size[1], 90)
            assertEquals(0, srcX(tl)); assertEquals(0, srcY(tl))
            // and the source's bottom-left goes to the destination's top-left
            val bl = ImageOps.rotatedIndex(0, 0, size[0], size[1], 90)
            assertEquals(0, srcX(bl)); assertEquals(h - 1, srcY(bl))
        }
        // Anti-clockwise (270): the source's top-right goes to its top-left.
        run {
            val size = ImageOps.rotatedSize(w, h, 270)
            val tr = ImageOps.rotatedIndex(0, 0, size[0], size[1], 270)
            assertEquals(w - 1, srcX(tr)); assertEquals(0, srcY(tr))
        }
        // Half turn: top-left goes to bottom-right.
        run {
            val size = ImageOps.rotatedSize(w, h, 180)
            val i = ImageOps.rotatedIndex(0, 0, size[0], size[1], 180)
            assertEquals(w - 1, srcX(i)); assertEquals(h - 1, srcY(i))
        }
    }

    @Test
    fun `the forward mapping is the inverse of the backward one`() {
        for (r in intArrayOf(0, 90, 180, 270)) {
            val size = ImageOps.rotatedSize(w, h, r)
            for (y in 0 until h) for (x in 0 until w) {
                val d = ImageOps.rotationDestFor(x, y, w, h, r)
                assertTrue("rotation $r sends ($x,$y) outside the destination", d[0] in 0 until size[0] && d[1] in 0 until size[1])
                val back = ImageOps.rotatedIndex(d[0], d[1], size[0], size[1], r)
                assertEquals("rotation $r does not round-trip ($x,$y)", y * w + x, back)
            }
        }
    }

    @Test
    fun `fromArgbRotated produces the same frame as the mapping`() {
        val argb = source()
        for (r in intArrayOf(0, 90, 180, 270)) {
            val gray = ImageOps.fromArgbRotated(argb, w, h, r)
            val size = ImageOps.rotatedSize(w, h, r)
            assertEquals(size[0], gray.w)
            assertEquals(size[1], gray.h)
            for (dy in 0 until size[1]) for (dx in 0 until size[0]) {
                val src = ImageOps.rotatedIndex(dx, dy, size[0], size[1], r)
                // the red channel carries `src * 16`; luma of a pure red ramp
                val expected = ((src * 16) * 299 / 1000)
                assertEquals(
                    "rotation $r at $dx,$dy",
                    expected.toByte(), gray.data[dy * size[0] + dx]
                )
            }
        }
    }
}

/**
 * The heap budget the capture width is chosen from.
 *
 * The numbers are the ones from the 1.5.1 device report: a 4080x3060 sensor on a
 * 512 MB heap.  The point of the class is that the answer must *change* with the
 * heap, and never exceed what the phone actually gave us.
 */
class CaptureBudgetTest {

    private val mp = 1024L * 1024L

    @Test
    fun `a large heap keeps the tuned width`() {
        assertEquals(
            2600,
            CaptureBudget.workingWidth(512 * mp, 4080, 3060, preferred = 2600)
        )
    }

    @Test
    fun `a modest heap lowers the width instead of the app dying`() {
        // 128 MB heap: a third is 42 MB, and 2600 px of a 4:3 frame is ~78 MB.
        val w = CaptureBudget.workingWidth(128 * mp, 4080, 3060, preferred = 2600)
        assertTrue("chosen $w must be below the preferred width", w < 2600)
        assertTrue(
            "chosen $w must fit the third-of-heap budget",
            CaptureBudget.peakBytes(w, 4080, 3060) <= 128 * mp / 3
        )
    }

    @Test
    fun `the width never exceeds the source, and never collapses below the floor`() {
        // A small capture is not enlarged by the decoder.
        assertEquals(1600, CaptureBudget.workingWidth(512 * mp, 1600, 1200, preferred = 2600))
        // Even an absurdly small heap keeps the documented floor: a capture that
        // cannot be read is worse than one that might exhaust the heap.
        val w = CaptureBudget.workingWidth(16 * mp, 4080, 3060, preferred = 2600)
        assertEquals(CaptureBudget.MIN_WIDTH, w)
    }

    @Test
    fun `the estimate scales with the square of the width`() {
        val a = CaptureBudget.peakBytes(1300, 4080, 3060)
        val b = CaptureBudget.peakBytes(2600, 4080, 3060)
        val ratio = b.toDouble() / a
        assertTrue("doubling the width must roughly quadruple the peak, got $ratio", ratio in 3.8..4.2)
    }
}
