package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class NumericZeroMarkTest {
    private fun cell() = Gray.of(140, 56, 250)
    private fun box(g: Gray, x: Int, y: Int, w: Int, h: Int) {
        for (yy in y until y + h) for (xx in x until x + w) g[xx, yy] = 15
    }
    @Test fun blankIsNotZero() { assertFalse(CellPreparer.isolatedNumericZero(cell())) }
    @Test fun singleCompactDotIsReviewableZero() {
        val g = cell(); box(g, 110, 28, 4, 4)
        assertTrue(CellPreparer.isolatedNumericZero(g))
    }
    @Test fun tallOneIsNotZero() {
        val g = cell(); box(g, 110, 15, 3, 25)
        assertFalse(CellPreparer.isolatedNumericZero(g))
    }
    @Test fun twoDotsAreNotSingleZero() {
        val g = cell(); box(g, 100, 28, 4, 4); box(g, 115, 28, 4, 4)
        assertFalse(CellPreparer.isolatedNumericZero(g))
    }
    @Test fun lineAndCornerResidueAreNotZero() {
        val g = cell(); box(g, 0, 0, 2, 56); box(g, 0, 0, 140, 2)
        assertFalse(CellPreparer.isolatedNumericZero(g))
    }
    @Test fun noiseAndTinyInputsAreNotZero() {
        val g = cell(); box(g, 110, 28, 1, 1)
        assertFalse(CellPreparer.isolatedNumericZero(g))
        assertFalse(CellPreparer.isolatedNumericZero(Gray.of(6, 1, 0)))
    }
}
