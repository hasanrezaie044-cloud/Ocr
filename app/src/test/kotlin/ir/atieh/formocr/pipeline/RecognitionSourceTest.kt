package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class RecognitionSourceTest {
    private fun grid() = FormGridDetector.Grid(
        columnBounds = intArrayOf(0, 60, 120, 180),
        columns = listOf(TableColumn.of(Column.KM), TableColumn.of(Column.DATE), TableColumn.of(Column.ORIGIN)),
        rowTops = intArrayOf(0, 50), tableTop = 0, tableBottom = 50,
        tableLeft = 0, tableRight = 180, scale = 1.0, pitch = 50.0,
        ruleHits = 4, firstVisibleColumn = 0, confidence = 1f, templateMatched = true)

    @Test fun numericAndDateKeepOriginalTextKeepsBinaryInSameGeometry() {
        val original = Gray.of(180, 50, 190)
        val text = Gray.of(180, 50, 255)
        val cells = CellExtractor.extract(grid(), original, dropEmptyBands = false, strictCells = true, textPage = text)
        assertEquals(3, cells.size)
        assertTrue(cells[0].image.data.all { (it.toInt() and 255) == 190 })
        assertTrue(cells[1].image.data.all { (it.toInt() and 255) == 190 })
        assertTrue(cells[2].image.data.all { (it.toInt() and 255) == 255 })
        val control = CellExtractor.extract(grid(), original, dropEmptyBands = false, strictCells = true)
        assertEquals(control.map { it.rect }, cells.map { it.rect })
    }
    @Test(expected = IllegalArgumentException::class)
    fun alternativesCannotComeFromDifferentSizedFrames() {
        CellExtractor.extract(grid(), Gray.of(180, 50), textPage = Gray.of(90, 25))
    }
}
