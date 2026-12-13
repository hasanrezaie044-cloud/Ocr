package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Table structure from pixels: printed rules, faint rules, and merged cells.
 *
 * The distinction these tests pin down is the one the pipeline could not
 * represent before.  A rule that is faint along its *whole* length is still a
 * boundary; a rule that is printed everywhere **except one span** means the two
 * cells either side of that span are a single cell.  Treating the first as a
 * merge loses a row; treating the second as a rule cuts one value in half and
 * hands both halves to the recogniser, which then reads a correct number into the
 * wrong place.
 */
class TableStructureTest {

    private val rowBounds = intArrayOf(100, 250, 400, 550, 700)
    private val colBounds = intArrayOf(50, 200, 350, 500)

    /**
     * Draws the table on white paper.
     *
     * @param omitHSegments horizontal rule segments `(rule, column)` left blank
     * @param omitVSegments vertical rule segments `(rule, row)` left blank
     * @param omitHLines whole horizontal rules left blank (a faint line)
     * @param omitVLines whole vertical rules left blank
     */
    private fun table(
        omitHSegments: Set<Pair<Int, Int>> = emptySet(),
        omitVSegments: Set<Pair<Int, Int>> = emptySet(),
        omitHLines: Set<Int> = emptySet(),
        omitVLines: Set<Int> = emptySet()
    ): Gray {
        val page = Gray.of(600, 800, 255)
        for (r in rowBounds.indices) {
            if (r in omitHLines) continue
            for (c in 0 until colBounds.size - 1) {
                if (r to c in omitHSegments) continue
                val x0 = colBounds[c]
                val x1 = colBounds[c + 1]
                for (x in x0..x1) {
                    for (d in 0..1) {
                        val y = rowBounds[r] + d
                        if (y in 0 until page.h && x in 0 until page.w) page[x, y] = 0
                    }
                }
            }
        }
        for (c in colBounds.indices) {
            if (c in omitVLines) continue
            for (r in 0 until rowBounds.size - 1) {
                if (c to r in omitVSegments) continue
                val y0 = rowBounds[r]
                val y1 = rowBounds[r + 1]
                for (y in y0..y1) {
                    for (d in 0..1) {
                        val x = colBounds[c] + d
                        if (x in 0 until page.w && y in 0 until page.h) page[x, y] = 0
                    }
                }
            }
        }
        return page
    }

    @Test
    fun aPrintedTableHasOneCellPerSlot() {
        val s = TableStructureBuilder.build(table(), rowBounds, colBounds)
        assertNotNull(s)
        s!!
        assertEquals(4, s.rows)
        assertEquals(3, s.cols)
        assertEquals(12, s.cells.size)
        assertTrue(s.mergedCells.isEmpty())
        assertEquals(0, s.bridgedRows)
        assertEquals(0, s.bridgedCols)
        val cell = s.cellAt(2, 1)
        assertNotNull(cell)
        assertEquals(2, cell!!.row)
        assertEquals(1, cell.col)
        assertTrue(cell.confidence > 0.5f)
        assertTrue(s.rowConfidence.all { it > 0.5f })
        assertTrue(s.colConfidence.all { it > 0.5f })
    }

    @Test
    fun protectedRowNumberColumnCannotMergeAcrossRowsOrColumns() {
        for (protected in listOf(0, 2)) {
            val rule = if (protected == 0) 1 else 2
            val page = table(
                omitVSegments = setOf(rule to 1),
                omitHSegments = setOf(2 to protected)
            )
            val structure = TableStructureBuilder.build(
                page, rowBounds, colBounds, unmergeableColumns = setOf(protected)
            )!!
            for (row in 0 until structure.rows) {
                val cell = structure.cellAt(row, protected)!!
                assertEquals(row, cell.row)
                assertEquals(protected, cell.col)
                assertEquals(1, cell.rowSpan)
                assertEquals(1, cell.colSpan)
            }
        }
    }

    @Test
    fun aColumnRuleMissingAcrossOneRowMakesOneCell() {
        val s = TableStructureBuilder.build(
            table(omitVSegments = setOf(1 to 1)), rowBounds, colBounds
        )
        assertNotNull(s)
        s!!
        assertEquals(4, s.rows)
        assertEquals(3, s.cols)
        // One merge, so one cell fewer than the twelve slots.
        assertEquals(11, s.cells.size)
        val merged = s.mergedCells.single()
        assertEquals(1, merged.row)
        assertEquals(0, merged.col)
        assertEquals(2, merged.colSpan)
        assertEquals(1, merged.rowSpan)
        // Both slots resolve to the same logical cell: this is what stops a
        // merged value being cut in half.
        assertEquals(merged, s.cellAt(1, 0))
        assertEquals(merged, s.cellAt(1, 1))
    }

    @Test
    fun aHorizontalRuleMissingAcrossOneColumnMakesOneCell() {
        val s = TableStructureBuilder.build(
            table(omitHSegments = setOf(2 to 1)), rowBounds, colBounds
        )
        s!!
        assertEquals(11, s.cells.size)
        val merged = s.mergedCells.single()
        assertEquals(1, merged.row)
        assertEquals(1, merged.col)
        assertEquals(2, merged.rowSpan)
        assertEquals(1, merged.colSpan)
    }

    @Test
    fun aRuleMissingEverywhereIsABridgedLineNotARowOfMerges() {
        val s = TableStructureBuilder.build(table(omitHLines = setOf(2)), rowBounds, colBounds)
        assertNotNull(s)
        s!!
        assertEquals(4, s.rows)
        assertEquals(12, s.cells.size)
        assertTrue(s.mergedCells.isEmpty())
        assertEquals(1, s.bridgedRows)
        assertEquals(0, s.bridgedCols)
        // A bridged boundary is reported as low confidence, never hidden.
        assertTrue(s.rowConfidence[1] < 0.5f)
        assertTrue(s.summaryFa().contains("پل‌زده"))
    }

    @Test
    fun readingOrderIsRowByRowRightToLeft() {
        val s = TableStructureBuilder.build(table(), rowBounds, colBounds)!!
        val order = s.readingOrder()
        assertEquals(12, order.size)
        // First row, rightmost column first — the way a Persian form is read.
        assertEquals(0, order[0].row)
        assertEquals(2, order[0].col)
        assertEquals(1, order[1].col)
        assertEquals(0, order[2].col)
        assertEquals(1, order[3].row)
    }

    @Test
    fun aDegenerateGridIsRefusedInsteadOfInvented() {
        val page = Gray.of(100, 100, 255)
        assertNull(TableStructureBuilder.build(page, intArrayOf(10), colBounds))
        assertNull(TableStructureBuilder.build(page, rowBounds, intArrayOf(10)))
        assertNull(TableStructureBuilder.build(page, intArrayOf(10, 90), intArrayOf(10)))
    }
}
