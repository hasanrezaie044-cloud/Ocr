package ir.atieh.formocr.ui

import ir.atieh.formocr.data.Cell
import org.junit.Assert.*
import org.junit.Test

class ReviewRowMappingTest {
    private fun cell(key: Int, y: Int) = Cell(recordId=1,rowIndex=key,columnKey="date",
        rawText="1405/08/02",normalizedText="1405/08/02",confidence=.9f,uncertain=false,
        rowLeft=10,rowTop=y,rowRight=100,rowBottom=y+50,gridRowIndex=key)
    @Test fun eyeUsesOriginalIdentityAndPhysicalYNotUiOrdinalOrRtl() {
        val rows = ReviewRowMapping.build(listOf(cell(1,1500),cell(24,100),cell(3,800)),null)
        assertEquals(listOf(24,3,1),rows.map { it.sourceKey })
        assertEquals(100f,rows.first().band!!.top)
        assertEquals(24,rows.first().gridIndex)
        assertTrue(ReviewRowMapping.logLine(rows.first()).contains("UI row 1 → grid row 24"))
    }
    @Test fun missingTemplateRowsAreUiOnlyAndCannotHighlightAnInventedBand() {
        val cells = (1..35).map { cell(it,100+it*55) }
        val rows = ReviewRowMapping.build(cells,40)
        assertEquals(40,rows.size)
        assertEquals(35,rows.count { it.sourceKey != null })
        rows.takeLast(5).forEach { assertNull(it.band); assertNull(it.gridIndex); assertTrue(it.cells.isEmpty()) }
        assertEquals(35,cells.size)
    }
}
