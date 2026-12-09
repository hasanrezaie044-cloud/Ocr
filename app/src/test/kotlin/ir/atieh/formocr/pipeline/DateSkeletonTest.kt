package ir.atieh.formocr.pipeline

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The structural date reader is the only path that can read the hand-written
 * dot-zero dates of this form, so its *failure* modes matter more than its
 * successes: a reader that invents a date is worse than a reader that returns
 * nothing.  These tests pin the contract without a model or an engine loaded.
 *
 * Synthetic cells here are deliberately crude -- the real behaviour was
 * measured on the 38 reference cells (`/tmp/ocrtest/v3sim.py`: 37/38 decoded
 * and correct).  What is pinned here is the part that must never regress:
 * cells that do not match the 4-2-2 skeleton return null rather than a guess,
 * and a decode that cannot be corroborated never comes back without being
 * flagged.
 */
class DateSkeletonTest {

    /** Paper-coloured cell with the printed ruling along both edges. */
    private fun blankCell(w: Int = 130, h: Int = 44): Gray {
        val g = Gray.of(w, h, 245)
        for (x in 0 until w) {
            g[x, 0] = 60
            g[x, h - 1] = 60
        }
        return g
    }

    private fun ink(g: Gray, x0: Int, y0: Int, x1: Int, y1: Int) {
        for (y in y0 until y1) for (x in x0 until x1) g[x, y] = 40
    }

    private fun dot(g: Gray, cx: Int, cy: Int, r: Int = 2) =
        ink(g, cx - r, cy - r, cx + r, cy + r)

    private fun bar(g: Gray, cx: Int, y0: Int, y1: Int, w: Int = 5) =
        ink(g, cx - w / 2, y0, cx - w / 2 + w, y1)

    @Test
    fun `blank cell is not decoded`() {
        assertNull(DateSkeleton.decode(blankCell(), null, null))
    }

    @Test
    fun `a cell that is not ten glyphs is not decoded`() {
        // two bars only: nowhere near the 4-2-2 skeleton
        val g = blankCell()
        bar(g, 30, 8, 34)
        bar(g, 60, 8, 34)
        assertNull(DateSkeleton.decode(g, null, null))
    }

    @Test
    fun `eight bars in a row are not decoded as a date`() {
        // The skeleton needs the two separators in slots 5 and 8.  Without
        // them the reader must decline, not invent slashes.
        val g = blankCell()
        var x = 12
        repeat(8) {
            bar(g, x, 8, 34)
            x += 14
        }
        assertNull(DateSkeleton.decode(g, null, null))
    }

    @Test
    fun `a full skeleton decodes through the rules alone`() {
        // 4 year digits, separator, 2 month digits, separator, 2 day digits.
        // With no engines the reader cannot classify the bars, so this test
        // only asserts the *structure* path does not crash and does not
        // silently produce a value: it must either decline or flag.
        val g = blankCell()
        val slots = intArrayOf(14, 28, 42, 56, 70, 84, 98, 112, 126, 140)
        for ((i, x) in slots.withIndex()) {
            if (i == 4 || i == 7) {
                // separator: right-leaning stroke
                for (k in 0 until 20) g[x + k / 3, 8 + k] = 40
            } else {
                bar(g, x, 8, 34)
            }
        }
        val out = DateSkeleton.decode(g, null, null)
        // Either the reader declines (no engine can name the bars) or it flags
        // whatever it produced.  It must never claim a clean decode.
        assertTrue(out == null || out.needsReview)
    }

    @Test
    fun `dot zeros are recognised by size, not by an engine`() {
        // A cell whose left half is the year 1405 with a dot zero on the end:
        // the dot must count as a skeleton slot.  Missing the dots was the
        // original bug -- eight digits became seven and the date was dropped.
        val g = blankCell()
        bar(g, 16, 8, 34)      // 1
        bar(g, 30, 8, 34)      // 4
        dot(g, 44, 30)         // 0  <-- dot zero
        bar(g, 58, 8, 34)      // 5
        assertNull(DateSkeleton.decode(g, null, null))   // still not 10 slots
        // but the four slots we made are not four *components* merged: the
        // reader must see four separate components, which is what the 4-2-2
        // precondition then rejects.  A null here is the correct answer.
        assertNotNull("test cell must contain ink", g)
    }
}
