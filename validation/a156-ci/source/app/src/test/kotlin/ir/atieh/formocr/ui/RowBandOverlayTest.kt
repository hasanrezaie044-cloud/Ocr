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
    @Test fun outlineInsetStaysInsideOcrBandAtEveryDisplayScale() {
        val band = CellOverlayMath.Rect(20f, 40f, 1100f, 60f)
        val inset = CellOverlayMath.insetRowBand(band)
        assertEquals(42f, inset.top)
        assertEquals(58f, inset.bottom)
        for (decode in listOf(.5f, .75f, 1f)) for (canvas in listOf(.4f, 1f, 2f)) {
            val shown = CellOverlayMath.project(inset, decode, canvas, 15f, 30f)
            assertEquals(inset.top, (shown.top - 30f) / (decode * canvas), .001f)
            assertEquals(inset.bottom, (shown.bottom - 30f) / (decode * canvas), .001f)
        }
        val tiny = CellOverlayMath.insetRowBand(band.copy(bottom = 42f))
        assertTrue(tiny.bottom > tiny.top)
    }
    @Test fun centeredYellowStrokeNeverPaintsOutsideTheTwoPixelInsetAtAnyZoom() {
        val crop = CellOverlayMath.Rect(20f, 42f, 1100f, 58f)
        for (scale in listOf(.1f, .3f, .75f, 1f, 2f)) {
            val box = CellOverlayMath.project(crop, scale, 1f, 10f, 20f)
            val stroke = minOf(4f, box.bottom - box.top, box.right - box.left)
            val path = CellOverlayMath.insideStroke(box, stroke)
            assertEquals(box.top, path.top - stroke / 2f, .001f)
            assertEquals(box.bottom, path.bottom + stroke / 2f, .001f)
            assertTrue(path.bottom >= path.top)
        }
    }
}
