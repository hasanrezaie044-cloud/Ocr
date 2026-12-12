package ir.atieh.formocr.pipeline.training

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Editing a document's layout the way the phone lets a user edit it.
 *
 * The product requirement: correcting a 38×11 form must not mean tapping 418
 * cells.  A row boundary is one object, a drag moves the whole line, a merge is
 * one gesture, and every step is reversible — so these tests exercise the
 * *editing model*, not a screen.
 */
class LayoutAnnotatorTest {

    private fun grid() = LayoutAnnotator.uniform(pageWidth = 1100, pageHeight = 1500, rows = 3, cols = 2)

    @Test
    fun uniformGridHasOneCellPerSlot() {
        val a = grid()
        assertEquals(3, a.rowCount)
        assertEquals(2, a.colCount)
        assertEquals(6, a.cells.size)
        assertTrue(a.isValid)
        assertEquals(CellSpan(1, 2, 1, 2), a.cellAt(0.8f, 0.5f))
        assertNull(a.cellAt(1.4f, 0.5f))
    }

    @Test
    fun draggingARowBoundaryMovesTheWholeLine() {
        val a = grid()
        val before = a.rows[1]
        a.moveBoundary(isRowBoundary = true, index = 1, target = 0.55f)
        assertEquals(0.55f, a.rows[1])
        assertTrue(a.rows[1] != before)
        // The cells either side of the moved line follow it: no per-cell edit.
        assertEquals(CellSpan(1, 2, 0, 1), a.cellAt(0.2f, 0.6f))
        assertEquals(6, a.cells.size)
    }

    @Test
    fun dragSnapsToADetectedRuleWhenClose() {
        val a = grid()
        // A measured rule at 0.41; the finger lands at 0.414, well within 0.8 %.
        a.moveBoundary(isRowBoundary = true, index = 1, target = 0.414f, snapCandidates = listOf(0.05f, 0.41f))
        assertEquals(0.41f, a.rows[1])
    }

    @Test
    fun dragDoesNotSnapToADistantRule() {
        val a = grid()
        a.moveBoundary(isRowBoundary = true, index = 1, target = 0.60f, snapCandidates = listOf(0.41f))
        assertEquals(0.60f, a.rows[1])
    }

    @Test
    fun aBoundaryCannotCrossItsNeighbour() {
        val a = grid()
        val first = a.rows[0]
        // Trying to drag the middle line onto the page edge must be refused by
        // clamping, and the page edge itself is never movable.
        a.moveBoundary(isRowBoundary = true, index = 1, target = 0f)
        assertTrue(a.rows[1] > first)
        assertNull(a.moveBoundary(isRowBoundary = true, index = 0, target = 0.2f))
    }

    @Test
    fun mergeJoinsTwoNeighboursAndSplitRestoresThem() {
        val a = grid()
        val left = CellSpan(0, 1, 0, 1)
        val right = CellSpan(0, 1, 1, 2)
        val merged = a.merge(left, right)
        assertNotNull(merged)
        assertEquals(merged, CellSpan(0, 1, 0, 2))
        assertEquals(5, a.cells.size)
        assertTrue(a.cells.any { it.isMerged })
        assertTrue(a.splitCell(merged!!))
        assertEquals(6, a.cells.size)
        assertTrue(a.cells.none { it.isMerged })
        assertTrue(a.isValid)
    }

    @Test
    fun mergingDiagonalNeighboursIsRefused() {
        val a = grid()
        assertNull(a.merge(CellSpan(0, 1, 0, 1), CellSpan(1, 2, 1, 2)))
        assertEquals(6, a.cells.size)
    }

    @Test
    fun undoAndRedoWalkTheHistory() {
        val a = grid()
        a.moveBoundary(isRowBoundary = true, index = 1, target = 0.5f)
        a.merge(CellSpan(0, 1, 0, 1), CellSpan(0, 1, 1, 2))
        assertEquals(5, a.cells.size)
        assertTrue(a.undo())
        assertEquals(6, a.cells.size)
        assertEquals(0.5f, a.rows[1])
        assertTrue(a.undo())
        assertEquals(1f / 3f, a.rows[1])
        assertFalse(a.undo())
        assertTrue(a.redo())
        assertTrue(a.redo())
        assertEquals(5, a.cells.size)
    }

    @Test
    fun aNewEditClearsTheRedoBranch() {
        val a = grid()
        a.moveBoundary(isRowBoundary = true, index = 1, target = 0.5f)
        a.undo()
        assertTrue(a.canRedo)
        a.moveBoundary(isRowBoundary = true, index = 2, target = 0.8f)
        assertFalse(a.canRedo)
    }

    @Test
    fun assigningATextRegionUsesTheCellAtThatPoint() {
        val a = grid()
        val cell = a.assignRegion(regionId = 42, row = 2, col = 1)
        assertEquals(CellSpan(2, 3, 1, 2), cell)
        assertEquals(cell, a.assignments[42])
        // Re-assigning the same region to the same cell is not a history entry.
        a.undo()
        assertFalse(a.assignments.containsKey(42))
        a.redo()
        assertEquals(cell, a.assignments[42])
        assertTrue(a.clearAssignment(42))
        assertNull(a.assignments[42])
    }

    @Test
    fun seededAnnotationStartsFromTheProposalAndStaysValid() {
        val a = LayoutAnnotator.uniform(1000, 1400, 38, 11)
        assertEquals(38, a.rowCount)
        assertEquals(11, a.colCount)
        assertEquals(418, a.cells.size)
        assertTrue(a.isValid)
    }

    @Test
    fun proposalWithCrowdedRulesIsCleanedInsteadOfProducingZeroWidthRows() {
        // Two proposed rules 0.001 apart would make a row nobody can tap; the
        // constructor drops the second rather than accepting an impossible grid.
        val a = LayoutAnnotator(1000, 1000, listOf(0f, 0.5f, 0.501f, 1f), listOf(0f, 1f))
        assertEquals(2, a.rowCount)
        assertTrue(a.isValid)
    }

    @Test
    fun jsonRoundTripKeepsGeometryAndAssignments() {
        val a = grid()
        a.moveBoundary(isRowBoundary = false, index = 1, target = 0.6f)
        val merged = a.merge(CellSpan(0, 1, 0, 1), CellSpan(0, 1, 1, 2))!!
        a.assignRegion(regionId = 7, row = 0, col = 0)
        val back = LayoutAnnotator.fromJson(Json.write(a.toJson()))
        assertNotNull(back)
        back!!
        // JSON carries six decimals, which is 0.0015 px on a 1500 px page — far
        // below the 0.4 % minimum gap, and far below what a drag can express.
        assertEquals(a.rows.size, back.rows.size)
        for (i in a.rows.indices) assertEquals(a.rows[i].toDouble(), back.rows[i].toDouble(), 1e-5)
        assertEquals(a.cols.size, back.cols.size)
        for (i in a.cols.indices) assertEquals(a.cols[i].toDouble(), back.cols[i].toDouble(), 1e-5)
        assertEquals(a.cells.size, back.cells.size)
        assertEquals(merged, back.cells.first { it.isMerged })
        assertEquals(a.assignments[7], back.assignments[7])
        assertEquals(a.pageWidth, back.pageWidth)
        assertTrue(back.isValid)
    }

    @Test
    fun corruptJsonIsRejectedRatherThanGuessedAt() {
        assertNull(LayoutAnnotator.fromJson("not json"))
        assertNull(LayoutAnnotator.fromJson("""{"rows":[0,1]}"""))
    }
}
