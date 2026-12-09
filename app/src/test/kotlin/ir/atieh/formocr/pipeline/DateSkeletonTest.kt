package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The structural date reader is the only path that can read the hand-written
 * dot-zero dates of this form, so its *refusal* behaviour matters more than its
 * successes: a reader that invents a date is worse than one that returns
 * nothing.  These tests pin that contract.  They need no model and no engine,
 * which is the point -- the failure that mattered (all 38 date cells blank) was
 * a segmentation and separability problem, not a model problem.
 *
 * The synthetic cells below use the geometry measured on the reference page:
 * ~150x44 cells, 15-17 px glyphs, 4-5 px dot-zeros, narrow slanted separators.
 * The end-to-end numbers came from the offline replay of this same algorithm
 * over the 38 reference cells (`/tmp/ocrtest/v3sim.py`: 37 decoded, 37 correct,
 * 1 refused).
 */
class DateSkeletonTest {

    private fun blank(w: Int = 150, h: Int = 44): Gray = Gray.of(w, h, 245)

    private fun ink(g: Gray, x0: Int, y0: Int, x1: Int, y1: Int) {
        for (y in y0 until y1) for (x in x0 until x1) g[x, y] = 40
    }

    /** A 5x17 upright bar: a glyph that needs an engine to be named. */
    private fun glyph(g: Gray, cx: Int, top: Int = 10) = ink(g, cx - 2, top, cx + 3, top + 17)

    /** The writer's zero: a 5 px dot near the baseline. */
    private fun dot(g: Gray, cx: Int, cy: Int = 24) = ink(g, cx - 2, cy - 2, cx + 3, cy + 3)

    /**
     * A narrow stroke leaning by 4 px over 17: top-to-bottom drift.
     *
     * In image coordinates y grows downwards, so a stroke whose top end is to
     * the right of its bottom end has a *positive* top-minus-bottom x mean --
     * that is the separator.  The writer's «۱» leans the other way.
     */
    private fun stroke(g: Gray, cx: Int, rightLeaning: Boolean, top: Int = 10) {
        for (i in 0 until 17) {
            val x = if (rightLeaning) cx + 2 - (4 * i) / 17 else cx - 2 + (4 * i) / 17
            ink(g, x, top + i, x + 2, top + i + 1)
        }
    }

    /** `1?0?/0?/0?` — the 4-2-2 layout with engines needed for the five bars. */
    private fun fullCell(): Gray {
        val g = blank()
        stroke(g, 14, rightLeaning = false)   // «۱»
        glyph(g, 30)                          // ۴
        dot(g, 44)                            // ۰
        glyph(g, 58)                          // ۵
        stroke(g, 72, rightLeaning = true)    // separator
        dot(g, 86)                            // ۰
        glyph(g, 100)                         // ۷
        stroke(g, 114, rightLeaning = true)   // separator
        dot(g, 128)                           // ۰
        glyph(g, 142)                         // ۱
        return g
    }

    @Test
    fun `blank cell is not decoded`() {
        assertNull(DateSkeleton.outline(blank()))
        assertNull(DateSkeleton.decode(blank(), null, null))
    }

    @Test
    fun `two glyphs are not a date`() {
        val g = blank()
        glyph(g, 30)
        glyph(g, 60)
        assertNull(DateSkeleton.outline(g))
    }

    @Test
    fun `eight glyphs without separators are refused`() {
        // Slots 4 and 7 must be separators.  Without them the reader declines
        // rather than inventing a slash.
        val g = blank()
        for (i in 0 until 8) glyph(g, 14 + 14 * i)
        assertNull(DateSkeleton.outline(g))
        assertNull(DateSkeleton.decode(g, null, null))
    }

    @Test
    fun `a clean skeleton is outlined by measurement alone`() {
        assertEquals("1?0?/0?/0?", DateSkeleton.outline(fullCell()))
    }

    @Test
    fun `an extra component refuses the cell`() {
        // A pen tick is enough to shift every glyph one slot to the right --
        // the exact failure mode that must be refused rather than decoded.
        val g = fullCell()
        ink(g, 60, 4, 66, 9)
        assertNull(DateSkeleton.outline(g))
        assertNull(DateSkeleton.decode(g, null, null))
    }

    @Test
    fun `a one pixel sliver is not a component`() {
        // Measured on cell 33 of the reference page: 1 px of border residue
        // made an eleventh component and lost the row.  Slivers are discarded
        // by width, so the cell still outlines.
        val g = fullCell()
        ink(g, 4, 12, 5, 34)
        assertEquals("1?0?/0?/0?", DateSkeleton.outline(g))
    }

    @Test
    fun `with no engines a glyph cell is refused, not guessed`() {
        // Neither the CRNN nor Tesseract is available here; the five bars
        // cannot be named, so the reader must return nothing and let the
        // caller show a blank with a note.
        assertNull(DateSkeleton.decode(fullCell(), null, null))
    }

    @Test
    fun `a wide leaning glyph is not taken for a separator`() {
        // The writer's ۴ is a wide F-shape that also leans; width is what keeps
        // it out of the separator rule.
        val g = fullCell()
        ink(g, 136, 10, 146, 27)
        assertEquals("1?0?/0?/0?", DateSkeleton.outline(g))
    }

    @Test
    fun `a dot-zero counts as a slot`() {
        // The original bug: the dots were dropped by both engines and eight
        // digits became seven.  Here the dotted cell still outlines ten slots.
        val g = fullCell()
        val out = DateSkeleton.outline(g)!!
        assertEquals(10, out.length)
        assertEquals('0', out[2])
        assertEquals('0', out[5])
        assertEquals('0', out[8])
    }
}
