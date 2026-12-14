package ir.atieh.formocr.ui

import ir.atieh.formocr.data.Cell
import org.junit.Assert.*
import org.junit.Test

class RowBandOverlayTest {
    private fun cell(row: Int, col: String) = Cell(
        recordId = 1, rowIndex = row, columnKey = col,
        rawText = "", normalizedText = "", confidence = 0f, uncertain = true,
        // Deliberately partial and merged OCR crop: not the row highlight.
        cellLeft = 500, cellRight = 700, cellTop = 100, cellBottom = 500,
        rowLeft = 20, rowRight = 1100,
        rowTop = 100 + (row - 1) * 20, rowBottom = 100 + row * 20
    )

    @Test fun eyeCoversEntireGridBandEvenWhenOnlyFiveCellsHaveText() {
        for (row in 1..40) {
            val band = CellOverlayMath.rowBand(List(5) { cell(row, "c$it") })!!
            assertEquals(20f, band.left)
            assertEquals(1100f, band.right)
            assertEquals(100f + (row - 1) * 20f, band.top)
            assertEquals(100f + row * 20f, band.bottom)
            val projected = CellOverlayMath.project(band, 0.5f, 2f, 10f, 15f)
            assertEquals(band.top + 15f, projected.top)
            assertEquals(band.right + 10f, projected.right)
        }
    }

    @Test fun olderRecordsNeverFabricateGridBandsFromTextOrMergedCrops() {
        assertNull(CellOverlayMath.rowBand(listOf(cell(1, "c0").copy(rowLeft = null))))
    }
}
