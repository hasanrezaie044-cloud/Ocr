package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A faintly written last row must not be mistaken for a blank band.
 *
 * `CellExtractor` drops *trailing* bands that carry no ink, because a scan often
 * has one or two blank bands below the last printed line and those used to be
 * exported as extra empty rows.  The blankness test was `grey < 100` — a printed
 * black rule — so a row written in pencil, or washed out by a shadow, read as
 * blank and was dropped.  A form with 38 real rows then reported 37, with every
 * other row correct: one row short, nothing else wrong, no error.
 *
 * These tests pin both sides of the decision:
 *
 *  * 38 rows of faint pencil survive as 38 rows;
 *  * a genuinely blank trailing band is still dropped.
 */
class FaintRowKeptTest {

    private val rows = 38
    private val cols = 3
    private val firstTop = 40
    private val pitch = 40

    private fun grid(extraBands: Int = 0): FormGridDetector.Grid {
        val colBounds = IntArray(cols + 1) { 40 + it * 120 }
        val rowTops = IntArray(rows + extraBands + 1) { firstTop + it * pitch }
        return FormGridDetector.Grid(
            columnBounds = colBounds,
            columns = List(cols) { TableColumn.generic(it) },
            rowTops = rowTops,
            tableTop = rowTops.first(),
            tableBottom = rowTops.last(),
            tableLeft = colBounds.first(),
            tableRight = colBounds.last(),
            scale = 1.0,
            pitch = pitch.toDouble(),
            ruleHits = rowTops.size + colBounds.size,
            firstVisibleColumn = 0,
            confidence = 0.9f,
            templateMatched = false
        )
    }

    /**
     * A page with [dataRows] filled rows.
     *
     * @param ink grey level of the writing: 40 is print, 170 is faint pencil,
     *        `null` leaves the row empty (paper)
     * @param trailingBlankBands extra empty bands below the table's last rule
     */
    private fun page(ink: Int?, trailingBlankBands: Int = 0): Gray {
        val g = grid(trailingBlankBands)
        val page = Gray.of(600, g.rowTops.last() + 8, 245)
        if (ink == null) return page
        for (r in 0 until rows) {
            val top = g.rowTops[r] + 10
            for (c in 0 until cols) {
                val x0 = g.columnBounds[c] + 10
                // Two short strokes per cell, the height of a handwritten digit.
                for (k in 0 until 2) {
                    val x = x0 + k * 14
                    for (y in top until top + 16) {
                        for (dx in 0 until 3) page[x + dx, y] = ink
                    }
                }
            }
        }
        return page
    }

    @Test
    fun `38 rows of faint pencil stay 38 rows`() {
        val g = grid()
        val cells = CellExtractor.extract(g, page(ink = 170), null, dropEmptyBands = true)
        assertEquals("no data row may be dropped as blank", rows * cols, cells.size)
        assertTrue("nothing was skipped", CellExtractor.lastEmptyBands == 0)
    }

    @Test
    fun `even the lightest writing that is not paper keeps the row`() {
        val g = grid()
        val cells = CellExtractor.extract(g, page(ink = 205), null, dropEmptyBands = true)
        assertEquals("pencil lighter than 28 levels below paper still counts", rows * cols, cells.size)
    }

    @Test
    fun `a genuinely blank trailing band is still dropped`() {
        val g = grid(2)
        val cells = CellExtractor.extract(
            g, page(ink = 60, trailingBlankBands = 2), null, dropEmptyBands = true
        )
        assertEquals("the printed rows stay", rows * cols, cells.size)
        assertEquals("two empty bands below the table are not rows", 2, CellExtractor.lastEmptyBands)
        assertEquals(
            "and the log can name them",
            listOf(rows, rows + 1), CellExtractor.lastEmptyBandIndices
        )
    }

    @Test
    fun `a page with no ink at all keeps every band`() {
        // A blank page says nothing about which bands are trailing blanks, so
        // nothing may be dropped.  This is the regression the old code guarded
        // against with `lastInked >= 0`, and the relative threshold must not
        // undo it.
        val g = grid()
        val cells = CellExtractor.extract(g, page(ink = null), null, dropEmptyBands = true)
        assertEquals(rows * cols, cells.size)
    }
}
