package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * The right-angle rotation is what stands between a form lying rotated on
 * the floor and a page whose rules can be read as rows.  Every assertion
 * here is geometric and exact: a resample would blur one-pixel rules, so the
 * implementation is a transposition and the tests pin it to one.
 */
class RightAngleRotationTest {

    private fun patterned(w: Int, h: Int): Gray {
        val g = Gray(w, h, ByteArray(w * h))
        for (y in 0 until h) {
            for (x in 0 until w) {
                g.data[y * w + x] = ((x * 3 + y * 7 + (x * y) % 13) % 256).toByte()
            }
        }
        return g
    }

    @Test
    fun `90 degrees swaps dimensions and maps pixels exactly`() {
        val src = patterned(37, 23)
        val out = ImageOps.rotateRightAngle(src, 90)
        assertEquals(23, out.w)
        assertEquals(37, out.h)
        for (y in 0 until src.h step 3) {
            for (x in 0 until src.w step 3) {
                assertEquals(
                    "pixel ($x,$y)",
                    src[x, y],
                    out[src.h - 1 - y, x]
                )
            }
        }
    }

    @Test
    fun `270 degrees is the inverse of 90`() {
        val src = patterned(41, 29)
        val back = ImageOps.rotateRightAngle(ImageOps.rotateRightAngle(src, 90), 270)
        assertEquals(src.w, back.w)
        assertEquals(src.h, back.h)
        for (y in 0 until src.h) {
            for (x in 0 until src.w) {
                assertEquals("pixel ($x,$y)", src[x, y], back[x, y])
            }
        }
    }

    @Test
    fun `180 is its own inverse and preserves dimensions`() {
        val src = patterned(31, 19)
        val out = ImageOps.rotateRightAngle(src, 180)
        assertEquals(src.w, out.w)
        assertEquals(src.h, out.h)
        val back = ImageOps.rotateRightAngle(out, 180)
        for (y in 0 until src.h) {
            for (x in 0 until src.w) {
                assertEquals("pixel ($x,$y)", src[x, y], back[x, y])
            }
        }
    }

    @Test
    fun `zero degrees returns a copy`() {
        val src = patterned(17, 13)
        val out = ImageOps.rotateRightAngle(src, 0)
        assertEquals(src.w, out.w)
        assertEquals(src.h, out.h)
        for (y in 0 until src.h) {
            for (x in 0 until src.w) {
                assertEquals(src[x, y], out[x, y])
            }
        }
        assertNotEquals(System.identityHashCode(src.data), System.identityHashCode(out.data))
    }

    @Test
    fun `negative angles normalise like positive ones`() {
        val src = patterned(23, 17)
        val a = ImageOps.rotateRightAngle(src, -90)
        val b = ImageOps.rotateRightAngle(src, 270)
        for (y in 0 until a.h) {
            for (x in 0 until a.w) {
                assertEquals(a[x, y], b[x, y])
            }
        }
    }
}
