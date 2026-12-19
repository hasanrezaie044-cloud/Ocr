package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A table whose rules are faint or broken is the case the first grid pass cannot
 * see: the opening kernel that removes text also removes a rule printed in short
 * dashes.  The fix is a closing that bridges the gaps before the opening runs —
 * OpenCV's `MORPH_CLOSE` with a wide, one-pixel-tall element.
 *
 * These tests exercise the two masks directly, on drawings where the expected
 * answer is obvious, rather than hoping a synthetic page reproduces a real
 * photograph.
 */
class FaintLinesTest {

    private fun canvas(w: Int, h: Int) = Gray.of(w, h, 0)

    /** A dashed rule: [on] light pixels, [off] dark, repeated. */
    private fun dashedRow(g: Gray, y: Int, on: Int, off: Int) {
        var x = 0
        while (x < g.w) {
            for (k in 0 until on) if (x + k < g.w) g[x + k, y] = 255
            x += on + off
        }
    }

    private fun dashedColumn(g: Gray, x: Int, on: Int, off: Int) {
        var y = 0
        while (y < g.h) {
            for (k in 0 until on) if (y + k < g.h) g[x, y + k] = 255
            y += on + off
        }
    }

    private fun rowInk(g: Gray, y: Int): Int {
        var n = 0
        for (x in 0 until g.w) if (g[x, y] != 0) n++
        return n
    }

    private fun colInk(g: Gray, x: Int): Int {
        var n = 0
        for (y in 0 until g.h) if (g[x, y] != 0) n++
        return n
    }

    @Test
    fun `an opening alone deletes a dashed rule, which is the bug`() {
        val g = canvas(400, 40)
        dashedRow(g, 20, on = 8, off = 6)
        val opened = ImageOps.openHorizontal(g, 24)
        assertEquals("nothing survives a 24 px kernel on 8 px dashes", 0, rowInk(opened, 20))
    }

    @Test
    fun `closing first bridges the dashes and the rule survives the opening`() {
        val g = canvas(400, 40)
        dashedRow(g, 20, on = 8, off = 6)
        val bridged = ImageOps.closeHorizontal(g, 40)
        assertTrue("the bridged line is continuous", rowInk(bridged, 20) > 380)
        val opened = ImageOps.openHorizontal(bridged, 24)
        assertTrue("and the opening keeps it", rowInk(opened, 20) > 380)
    }

    @Test
    fun `the closing does not invent a line where there is nothing`() {
        val g = canvas(400, 40)
        // Two isolated specks 10 px apart: a closing wide enough to bridge a rule
        // also bridges these, so what must *not* happen is a full-width line.
        g[100, 20] = 255
        g[112, 20] = 255
        val opened = ImageOps.openHorizontal(ImageOps.closeHorizontal(g, 40), 24)
        assertEquals("two specks cannot become a rule", 0, rowInk(opened, 20))
    }

    @Test
    fun `the same holds vertically`() {
        val g = canvas(40, 400)
        dashedColumn(g, 20, on = 8, off = 6)
        assertEquals(0, colInk(ImageOps.openVertical(g, 24), 20))
        val opened = ImageOps.openVertical(ImageOps.closeVertical(g, 40), 24)
        assertTrue("the column rule survives", colInk(opened, 20) > 380)
    }

    @Test
    fun `a solid rule is unchanged by the closing`() {
        val g = canvas(400, 40)
        for (x in 0 until g.w) g[x, 20] = 255
        val bridged = ImageOps.closeHorizontal(g, 40)
        assertEquals("same row, same length", rowInk(g, 20), rowInk(bridged, 20))
        // ... and no ink appears on the rows above or below it.
        assertEquals(0, rowInk(bridged, 19) + rowInk(bridged, 21))
    }
}
