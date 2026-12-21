package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class StrictFormRegressionTest {
    private fun grid() = FormGridDetector.Grid(
        columnBounds = FormTemplate.CUMULATIVE.map { it + 20 }.toIntArray(),
        columns = FormTemplate.COLUMNS.map { TableColumn.of(it) },
        rowTops = intArrayOf(20, 40, 60), tableTop = 20, tableBottom = 60,
        tableLeft = 20, tableRight = FormTemplate.TOTAL_UNITS + 20,
        scale = 1.0, pitch = 20.0, ruleHits = 12, firstVisibleColumn = 0, confidence = 1f,
        rowSlopes = floatArrayOf(.1f, -.1f, .1f)
    )
    @Test fun strictCropsHaveExactRowBordersNoWideningAndElevenIndependentColumns() {
        val grid = grid()
        val page = Gray.of(2000, 100)
        for (y in 0 until page.h) for (x in 0 until page.w) page[x, y] = y
        val cells = CellExtractor.extract(grid, page, dropEmptyBands = false, strictCells = true)
        assertEquals(22, cells.size)
        for (row in 1..2) {
            val own = cells.filter { it.row == row }
            assertEquals(11, own.size)
            for (cell in own) {
                assertEquals((row * 20 + 2).toFloat(), cell.rect.top)
                assertEquals((row * 20 + 18).toFloat(), cell.rect.bottom)
                assertEquals(16, cell.image.h)
                assertTrue(cell.image.data.all { (it.toInt() and 255) in row * 20 + 2 until row * 20 + 18 })
            }
        }
    }
    @Test fun explicitHeaderIsExcludedAndNextPhysicalBandBecomesDataRowOne() {
        assertTrue(HeaderKeywords.isHeader("ردیف تاریخ مبداء"))
        assertFalse(HeaderKeywords.isHeader("1405/08/02"))
        val original = grid()
        val grid = original.copy(rowTops = IntArray(42) { 20 + it * 20 },
            tableBottom = 840, rowSlopes = FloatArray(42))
        val page = Gray.of(2000, 860)
        for (y in 40 until 60) for (x in 0 until page.w) page[x, y] = 100
        val cells = CellExtractor.extract(grid, page, headerRows = 1,
            dropEmptyBands = false, strictCells = true)
        assertEquals((1..40).toList(), cells.map { it.row }.distinct())
        val firstDate = cells.first { it.row == 1 && it.column.key == "date" }
        assertEquals(42f, firstDate.rect.top)
        assertEquals(58f, firstDate.rect.bottom)
        assertTrue(firstDate.image.data.all { (it.toInt() and 255) == 100 })
        assertEquals(822f, cells.first { it.row == 40 }.rect.top)
    }

    @Test fun missingColumnsAreInterpolatedInTemplateOrder() {
        val original = grid()
        val partial = original.copy(columnBounds = original.columnBounds.copyOfRange(2, 12),
            columns = original.columns.drop(2), firstVisibleColumn = 2)
        val restored = FormGridDetector.strictColumns(partial, 2000)!!
        assertEquals(11, restored.columns.size)
        assertArrayEquals(original.columnBounds, restored.columnBounds)
        assertNull(FormGridDetector.strictColumns(partial, 1000))
    }
    @Test fun lexiconUsesSimilarityAbovePoint75AndKeepsUnrelatedText() {
        assertEquals("فولاد و بالعکس", PersianLexicon.correct("فولاد بالکی"))
        assertEquals("فولاد", PersianLexicon.correct("قولاد"))
        assertEquals("فولاد و بالعکس", PersianLexicon.correct("فولاد و بالکس"))
        assertEquals("ذوب آهن", PersianLexicon.correct("ذوب آهن"))
        assertEquals("نام ناشناخته", PersianLexicon.correct("نام ناشناخته"))
        assertEquals("حکی", PersianLexicon.correct("حکی", listOf("حکیم"))) // exactly .75 is not enough
    }
    private fun row(year: Int, month: String = "08"): FormRow {
        val col = TableColumn.fromKey("date")
        val value = "$year/$month/02"
        return FormRow(1, mapOf(col to FieldValue(col, 1, value, value, .9f)))
    }
    @Test fun headerYearForcesNearbyWrongYearOnlyInMatchingMonthAndPreservesRaw() {
        val rows = mutableListOf(row(1409), row(1404), row(1409, "09"))
        assertEquals(2, HeaderYearCorrection.apply(rows, "تاریخ گزارش ۱۴۰۵/۰۸"))
        val value = rows.first().fields.values.single()
        assertEquals("1405/08/02", value.normalized)
        assertEquals("1409/08/02", value.raw)
        assertTrue(value.uncertain)
        assertEquals("1409/09/02", rows.last().fields.values.single().normalized)
    }
    @Test fun absentOrConflictingHeaderNeverHardcodes1405() {
        val rows = mutableListOf(row(1409))
        assertEquals(0, HeaderYearCorrection.apply(rows, ""))
        assertEquals(0, HeaderYearCorrection.apply(rows, "1405/08 1406/08"))
        assertEquals("1409/08/02", rows.single().fields.values.single().normalized)
    }
    @Test fun labelledHeaderYearAndPersianMonthForceNormalizedYear() {
        for (header in listOf("سال: ۱۴۰۵ ماه: ۰۸", "سال ۱۴۰۵ ماه آبان")) {
            val rows = mutableListOf(row(1409))
            assertEquals(1, HeaderYearCorrection.apply(rows, header))
            assertEquals("1405/08/02", rows.single().fields.values.single().normalized)
            assertEquals("1409/08/02", rows.single().fields.values.single().raw)
        }
    }
    @Test fun duplicatePeriodReadingsCannotOverrideAConflictingExplicitYear() {
        val rows = mutableListOf(row(1409))
        assertEquals(0, HeaderYearCorrection.apply(rows, "1405/08 1405/08 1409/08"))
        assertEquals("1409/08/02", rows.single().fields.values.single().normalized)
        assertEquals("1409/08/02", rows.single().fields.values.single().raw)
    }

}
