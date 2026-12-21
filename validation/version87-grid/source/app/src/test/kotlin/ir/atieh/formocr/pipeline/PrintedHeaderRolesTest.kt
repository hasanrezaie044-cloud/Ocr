package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class PrintedHeaderRolesTest {
    private val ten=Column.LTR.filter { it != Column.HIGHWAY }
    private fun readings(cols: List<Column>)=cols.map { listOf(it.labelFa, "") }
    @Test fun tenColumnVariantUsesExplicitLabelsNotElevenColumnWidths() {
        val roles=PrintedHeaderRoles.resolve(readings(ten))!!
        assertEquals(ten.map { it.key },roles.map { it.key })
        assertEquals(ColumnKind.DATE,roles[8].kind)
        assertEquals(ColumnKind.INTEGER,roles[5].kind)
        assertFalse(roles.any { it.key=="highway" || it.isGeneric })
    }
    @Test fun elevenColumnVariantRetainsAllRoles() {
        assertEquals(Column.LTR.map { it.key },PrintedHeaderRoles.resolve(readings(Column.LTR))!!.map { it.key })
    }
    @Test fun missingHeaderDoesNotPermitPositionOnlyGuessing() {
        val r=readings(ten).toMutableList();r[4]=listOf("", "ناخوانا")
        assertNull(PrintedHeaderRoles.resolve(r))
        assertNull(PrintedHeaderRoles.resolve(List(10) { listOf("") }))
    }
    @Test fun disagreementBetweenEnginesAbstains() {
        val r=readings(ten).toMutableList();r[5]=listOf("کیلومتر","غذا")
        assertNull(PrintedHeaderRoles.resolve(r))
    }
    @Test fun validSecondEngineCanSupplyMissingLabel() {
        val r=readings(ten).toMutableList();r[5]=listOf("", "کیلو متر")
        assertNotNull(PrintedHeaderRoles.resolve(r))
    }
    @Test fun dataWordsWithDigitsAreNeverUsedAsHeaders() {
        val r=readings(ten).toMutableList();r[8]=listOf("تاریخ ۱۴۰۲/۰۳/۰۱")
        assertNull(PrintedHeaderRoles.resolve(r))
    }
    @Test fun wrongOrderOrDuplicateLabelsCannotShiftRoles() {
        assertNull(PrintedHeaderRoles.resolve(readings(ten.reversed())))
        val r=readings(ten).toMutableList();r[8]=listOf("مقصد")
        assertNull(PrintedHeaderRoles.resolve(r))
    }
    @Test fun namedColumnsPreventCrossColumnAndCrossRowExtraction() {
        val roles=PrintedHeaderRoles.resolve(readings(ten))!!
        val xs=IntArray(11) { 10+it*40 }; val ys=intArrayOf(10,40,70)
        val grid=FormGridDetector.Grid(xs,roles,ys,10,70,10,410,1.0,30.0,11,0,.5f,templateMatched=false)
        val page=Gray.of(430,90)
        for(y in 0 until page.h) for(x in 0 until page.w) page[x,y]=((x-10).coerceAtLeast(0)/40)*20
        val wrongMerge=TableStructure(ys,xs,listOf(TableCell(0,0,2,10)),FloatArray(2),FloatArray(10),0,0)
        val cells=CellExtractor.extract(grid,page,wrongMerge,dropEmptyBands=false,strictCells=true)
        assertEquals(20,cells.size)
        assertEquals(listOf(1,2),cells.map { it.row }.distinct())
        for(row in 1..2) assertEquals(roles.map { it.key }.toSet(),cells.filter { it.row==row }.map { it.column.key }.toSet())
        val date=cells.first { it.row==1 && it.column.key=="date" }
        assertTrue(date.image.data.all { (it.toInt() and 255)==160 })
        assertEquals(10f+8*40,date.rect.left)
        assertTrue(CellExtractor.extract(grid,page,wrongMerge,dropEmptyBands=false,strictCells=false).size < cells.size)
    }
}
