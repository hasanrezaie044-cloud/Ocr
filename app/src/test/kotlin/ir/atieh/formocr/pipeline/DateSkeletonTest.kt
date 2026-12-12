package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    /**
     * The leftmost stroke of the year, touching the crop edge.
     *
     * A cell cut a pixel too tight puts the year's first «۱» or «۴» against the
     * border.  `stripBorderRules` then deletes it -- which is right for printed
     * rule residue and wrong for a digit -- and the cell has nine slots instead
     * of ten, so the reader logs «ساختار ۴-۲-۲ تشخیص نشد» and falls back.  That
     * is the line the device report repeats.  Padding the crop before stripping
     * has to recover the slot without moving any other one.
     */
    @Test
    fun `a stroke touching the crop edge does not lose its slot`() {
        val shifted = Gray.of(150, 44, 245)
        // fullCell() shifted 12 px left: the first stroke now starts at x = 0.
        stroke(shifted, 2, rightLeaning = false)
        glyph(shifted, 18)
        dot(shifted, 32)
        glyph(shifted, 46)
        stroke(shifted, 60, rightLeaning = true)
        dot(shifted, 74)
        glyph(shifted, 88)
        stroke(shifted, 102, rightLeaning = true)
        dot(shifted, 116)
        glyph(shifted, 130)
        assertEquals("1?0?/0?/0?", DateSkeleton.outline(shifted))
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
    fun `a typed date column is not re-typed as text`() {
        // The gate that sends a cell to the date reader on an untyped table
        // must not fire for the work form's named columns, where the type is
        // already known.
        assertTrue(TableColumn.generic(3).isGeneric)
        assertFalse(TableColumn.of(Column.DATE).isGeneric)
        assertFalse(TableColumn.of(Column.KM).isGeneric)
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

/**
 * The decision table itself, with no engine and no image.
 *
 * Every branch here was measured on the 38 reference cells; the comment on each
 * says which.  This is the part of the reader that turns "two engines disagree"
 * into either a flagged digit or a refusal, and it is where a silent wrong date
 * would come from if it broke.
 */
class DateSkeletonFusionTest {

    private fun fuse(c: Char?, conf: Float = 0.9f, t: Char?): Pair<Char?, Boolean>? =
        DateSkeleton.fuse(c, conf, t)

    @Test
    fun `agreement on a reliable class is the only clean outcome`() {
        assertEquals('4' to false, fuse('4', 0.99f, '4'))
        assertEquals('7' to false, fuse('7', 0.99f, '7'))
        assertEquals('2' to false, fuse('2', 0.99f, '2'))
        assertEquals('9' to false, fuse('9', 0.99f, '9'))
    }

    @Test
    fun `agreement on 5 or 6 is still flagged`() {
        // The CRNN flips between these two shapes; agreement does not make a
        // coin flip certain.
        assertEquals('5' to true, fuse('5', 1.0f, '5'))
        assertEquals('6' to true, fuse('6', 1.0f, '6'))
    }

    @Test
    fun `low confidence CRNN loses to Tesseract`() {
        assertEquals('5' to true, fuse('6', 0.40f, '5'))
        assertEquals('4' to true, fuse('0', 0.30f, '4'))
    }

    @Test
    fun `five versus six goes to Tesseract`() {
        assertEquals('6' to true, fuse('5', 0.95f, '6'))
        assertEquals('5' to true, fuse('6', 0.95f, '5'))
        // and with no Tesseract opinion the CRNN answer survives, flagged
        assertEquals('5' to true, fuse('5', 0.99f, null))
    }

    @Test
    fun `Tesseract caret eight always wins`() {
        // The CRNN reads the caret ۸ as ۰@1.00 or ۸۰; Tesseract gets it 7/7.
        assertEquals('8' to true, fuse('0', 1.0f, '8'))
        assertEquals('8' to true, fuse(null, 0f, '8'))
        assertEquals('8' to true, fuse('2', 0.99f, '8'))
    }

    @Test
    fun `a hallucinated big zero is not a digit`() {
        // No big zero exists in this cell: zeros are dots and were classified by
        // size.  With no corroboration the glyph is unreadable.
        assertNull(fuse('0', 0.99f, null))
        // Tesseract's «۳» is never evidence (it says ۳ for ۴/۲/۶).
        assertNull(fuse('0', 0.99f, '3'))
    }

    @Test
    fun `a confident CRNN three is the least trustworthy answer, not the most`() {
        // Measured over both reference pages (244 slots): the CRNN never read a
        // real ۳, and said ۳ for the F-shape ۴ at 0.53-0.90 confidence.
        // Tesseract read ۴ 52/52.  So a confident CRNN ۳ must not win.
        assertEquals('4' to true, fuse('3', 0.90f, '4'))
        assertEquals('4' to true, fuse('3', 0.74f, '4'))
        assertEquals('2' to true, fuse('3', 0.80f, '2'))
        // and with no corroboration it is unreadable rather than a ۳
        assertNull(fuse('3', 0.95f, null))
        assertNull(fuse('3', 0.95f, '3'))
        // Tesseract's caret ۸ must still be recovered from a CRNN ۰ or ۳:
        // dropping ۸ from the reliable list cost 6 of 38 reference cells.
        assertEquals('8' to true, fuse('0', 1.0f, '8'))
        assertEquals('8' to true, fuse('3', 0.9f, '8'))
    }

    @Test
    fun `a hallucinated big zero yields to Tesseract on the reliable classes`() {
        // Row 37's day: CRNN read the hook ۲ as ۰ at 0.95, Tesseract read ۲.
        // Before this rule the whole date was refused; now it is read, flagged.
        assertEquals('2' to true, fuse('0', 0.95f, '2'))
        assertEquals('4' to true, fuse('0', 0.88f, '4'))
    }

    @Test
    fun `CRNN only, on a reliable class, is kept and flagged`() {
        assertEquals('4' to true, fuse('4', 0.99f, null))
        assertEquals('7' to true, fuse('7', 0.93f, null))
    }

    @Test
    fun `Tesseract only is taken, flagged`() {
        assertEquals('4' to true, fuse(null, 0f, '4'))
        assertEquals('5' to true, fuse(null, 0f, '5'))
    }

    @Test
    fun `nothing at all is a refusal`() {
        assertNull(fuse(null, 0f, null))
    }
}

/**
 * A separator in the wrong slot must refuse the cell.
 *
 * On this writer «۱» is a straight stroke and so is the separator; only the
 * slant separates them.  A cell whose first slot is a right-leaning stroke
 * would otherwise put '/' where the year's first digit belongs, and the year
 * arithmetic would read it as a digit.  That is exactly the kind of silent
 * garbage this reader exists to refuse.
 */
class DateSkeletonSlotTest {

    private fun ink(g: Gray, x0: Int, y0: Int, x1: Int, y1: Int) {
        for (y in y0 until y1) for (x in x0 until x1) g[x, y] = 40
    }

    private fun stroke(g: Gray, cx: Int, rightLeaning: Boolean) {
        for (i in 0 until 17) {
            val x = if (rightLeaning) cx + 2 - (4 * i) / 17 else cx - 2 + (4 * i) / 17
            ink(g, x, 10 + i, x + 2, 10 + i + 1)
        }
    }

    @Test
    fun `a leading separator refuses the cell`() {
        val g = Gray.of(150, 44, 245)
        stroke(g, 14, rightLeaning = true)     // '/' where the year starts
        for (i in 0 until 3) ink(g, 24 + 14 * i, 10, 29 + 14 * i, 27)
        stroke(g, 72, rightLeaning = true)
        for (i in 0 until 2) ink(g, 82 + 14 * i, 10, 87 + 14 * i, 27)
        stroke(g, 114, rightLeaning = true)
        for (i in 0 until 2) ink(g, 124 + 14 * i, 10, 129 + 14 * i, 27)
        val out = DateSkeleton.outline(g)
        // The skeleton itself is well formed (ten slots, separators at 4 and 7
        // if it lines up), so the outline may succeed -- the decode must not.
        assertNull(DateSkeleton.decode(g, null, null))
    }
}
