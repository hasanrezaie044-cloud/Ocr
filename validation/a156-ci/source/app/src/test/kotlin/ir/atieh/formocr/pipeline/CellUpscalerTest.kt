package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Enlarging a cell is the only step that can give a 14 px printed date more
 * pixels before a recogniser resizes it anyway; the rules of that enlargement
 * are what these tests pin.
 */
class CellUpscalerTest {

    private fun cell(w: Int, h: Int): Gray = Gray.of(w, h, fill = 255)

    /** A black block in the middle: enough ink for `hasMeaningfulInk`. */
    private fun inked(w: Int, h: Int): Gray {
        val g = cell(w, h)
        for (y in h / 3 until 2 * h / 3) for (x in w / 4 until 3 * w / 4) g[x, y] = 0
        return g
    }

    @Test
    fun `a 35 px row is doubled, the height the scan actually had`() {
        // Measured on form 21: rows were 35 px, print about 14 px.
        assertEquals(2, CellUpscaler.factorFor(cell(200, 35)))
        assertEquals(70, CellUpscaler.forText(cell(200, 35)).h)
        assertEquals(400, CellUpscaler.forText(cell(200, 35)).w)
    }

    @Test
    fun `a 20 px crop is tripled, never more`() {
        assertEquals(3, CellUpscaler.factorFor(cell(100, 20)))
        assertEquals(3, CellUpscaler.factorFor(cell(100, 4)))
        assertEquals(3, CellUpscaler.factorFor(cell(100, 1)))
        assertEquals(60, CellUpscaler.forText(cell(100, 20)).h)
    }

    @Test
    fun `a cell that already has 48 px is left alone`() {
        val c = cell(200, 48)
        assertEquals(1, CellUpscaler.factorFor(c))
        assertSame("the same object, not a copy", c, CellUpscaler.forText(c))
        assertEquals(1, CellUpscaler.factorFor(cell(200, 300)))
    }

    @Test
    fun `the ink survives the enlargement`() {
        // 30 px is doubled (ceil(48/30) = 2), not tripled.
        val up = CellUpscaler.forText(inked(120, 30))
        assertEquals(60, up.h)
        assertEquals(240, up.w)
        // Lanczos can ring, so the test asks for dark ink in the middle and
        // white paper at the corners, not for exact values.
        assertTrue("centre is still ink", up[up.w / 2, up.h / 2] < 60)
        assertTrue("corner is still paper", up[2, 2] > 200)
        // And the ink is not smeared across the whole crop.
        var dark = 0
        for (y in 0 until up.h) for (x in 0 until up.w) if (up[x, y] < 120) dark++
        val share = dark.toDouble() / (up.w * up.h)
        assertTrue("ink share stays plausible (%.2f)".format(share), share in 0.05..0.5)
    }

    @Test
    fun `a very wide cell is left at its own size instead of being stretched`() {
        // 2000 px doubles to 4000, inside the cap.
        assertEquals(60, CellUpscaler.forText(cell(2000, 30)).h)
        // 3000 px cannot double without exceeding it, so it is not enlarged at
        // all — capping one axis would stretch the glyphs.
        val wide = cell(3000, 30)
        assertSame(wide, CellUpscaler.forText(wide))
        assertEquals("never more than the cap", 4096, CellUpscaler.forText(cell(2048, 30)).w)
    }

    @Test
    fun `a blank cell is not made bigger for nothing`() {
        // hasMeaningfulInk is the caller's guard; the upscaler itself must not
        // invent ink, so a blank crop stays blank at any factor.
        val up = CellUpscaler.upscale(cell(80, 20), 3)
        assertEquals(60, up.h)
        assertTrue("nothing but paper", up.data.all { (it.toInt() and 0xFF) > 200 })
    }
}
