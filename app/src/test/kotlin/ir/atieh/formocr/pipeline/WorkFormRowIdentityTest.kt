package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class WorkFormRowIdentityTest {
    private fun grid(lines: IntArray, template: Boolean = true) = FormGridDetector.Grid(
        columnBounds = intArrayOf(10, 110, 210, 310),
        columns = List(3) { TableColumn.generic(it) },
        rowTops = lines, tableTop = lines.first(), tableBottom = lines.last(),
        tableLeft = 10, tableRight = 310, scale = 1.0, pitch = 20.0,
        ruleHits = 4, firstVisibleColumn = 0, confidence = 0.9f,
        templateMatched = template
    )

    private fun evidence(separator: Int? = null): Gray {
        val page = Gray.of(340, 900)
        java.util.Arrays.fill(page.data,255.toByte())
        if (separator != null) for (x in 10..310) page[x,separator]=0
        return page
    }

    @Test fun onlyExplicitHeaderWordsCanSkipFirstBand() {
        for (word in listOf("ردیف تاریخ مبداء", "رديف تاريخ مبدأ")) {
            assertTrue(word, HeaderKeywords.isHeader(word))
        }
        for (text in listOf("ردیف", "تاریخ", "مبداء", "ردیف تاریخ مبداء 1405/08/02", "", "۱۴۰۵/۰۷/۰۱", "تهران اصفهان", "۱ ۲ ۳", "تاریخچه")) {
            assertFalse(text, HeaderKeywords.isHeader(text))
        }
    }

    @Test fun splitDoubleHeightFinalBandIntoRows39And40() {
        val lines = (0..40).map { 20 + it * 20 }.filterIndexed { i, _ -> i != 39 }.toIntArray()
        val original = grid(lines)
        val repaired = FormGridDetector.recoverLastDataRow(original, 0, evidence(800))
        assertEquals(40, repaired.rows)
        assertEquals(800, repaired.rowTops[39])
        assertEquals(820, repaired.rowTops[40])
        assertArrayEquals(original.rowTops.copyOfRange(0, 39), repaired.rowTops.copyOfRange(0, 39))
        assertEquals(repaired.rowTops.size, repaired.rowSlopes.size)
        assertSame(repaired, FormGridDetector.recoverLastDataRow(repaired, 0, evidence(800)))
    }

    @Test fun splitWithAnExplicitHeaderStillGives40DataRows() {
        val lines = (0..41).map { 20 + it * 20 }.filterIndexed { i, _ -> i != 40 }.toIntArray()
        assertEquals(40, FormGridDetector.recoverLastDataRow(grid(lines), 1, evidence(820)).rows - 1)
    }

    @Test fun neverInventRowsOutsideBordersOrInGenericTables() {
        val regular39 = grid(IntArray(40) { 20 + it * 20 })
        assertSame(regular39, FormGridDetector.recoverLastDataRow(regular39, 0))
        val generic = grid((0..40).map { it * 20 }.filterIndexed { i, _ -> i != 39 }.toIntArray(), false)
        assertSame(generic, FormGridDetector.recoverLastDataRow(generic, 0))
    }

    @Test fun fortyOrMoreDataRowsNeverGainAnotherBand() {
        for (count in listOf(40,41,42,50)) {
            val lines=(0 until count).map { 20+it*15 } + (20+(count+1)*15)
            val original=grid(lines.toIntArray())
            val lastMiddle=(lines[lines.lastIndex-1]+lines.last())/2
            assertSame(original,FormGridDetector.recoverLastDataRow(original,0,evidence(lastMiddle)))
        }
    }

    @Test fun doubleHeightWhitespaceDoesNotInventARow() {
        val lines=(0..41).map { 20+it*20 }.filterIndexed { i,_ -> i!=40 }.toIntArray()
        val original=grid(lines)
        assertSame(original,FormGridDetector.recoverLastDataRow(original,0,evidence()))
        assertSame(original,FormGridDetector.recoverLastDataRow(original,0))
        val shortStroke=evidence()
        for (x in 10..100) shortStroke[x,820]=0
        assertSame(original,FormGridDetector.recoverLastDataRow(original,0,shortStroke))
    }

    @Test fun blankDatesAndBlankFinalRowsKeepTheirPhysicalGridIndices() {
        val grid = grid(IntArray(41) { 20 + it * 20 })
        val page = Gray.of(340, 860)
        // Only a middle row has ink: no date/OCR is necessary for row identity.
        for (y in 225..230) for (x in 30..50) page[x, y] = 0
        val cells = CellExtractor.extract(grid, page, headerRows = 0, dropEmptyBands = false)
        assertEquals((1..40).toList(), cells.map { it.row }.distinct())
        assertEquals(20f, cells.first { it.row == 1 }.rect.top)
        assertEquals(800f, cells.first { it.row == 40 }.rect.top)
        assertEquals(820f, cells.first { it.row == 40 }.rect.bottom)
    }
}
