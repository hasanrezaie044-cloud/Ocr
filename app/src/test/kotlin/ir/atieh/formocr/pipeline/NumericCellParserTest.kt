package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class NumericCellParserTest {
    @Test fun zeroAliasesAndEmptyLowConfidenceAreRetainedOnlyInNumericCellsWithInk() {
        for (key in listOf("km", "toll", "serial", "hours")) for (raw in listOf(".", "٠", "۰", "0", "o", "O", "")) {
            val v = NumericCellParser.parse(raw, .39f, TableColumn.fromKey(key), 1, true)!!
            assertEquals("0", v.normalized)
            assertEquals(raw, v.raw)
            assertTrue(v.uncertain)
        }
        for (key in listOf("origin", "dest", "date")) {
            assertNull(NumericCellParser.parse(".", .39f, TableColumn.fromKey(key), 1, true))
        }
        assertEquals("0", NumericCellParser.parse("", .1f, TableColumn.fromKey("km"), 1, false)!!.normalized)
        assertNull(NumericCellParser.parse("", .1f, TableColumn.fromKey("hours"), 1, false))
    }
    @Test fun singleDigitsUsePoint30ThresholdWhileMultiDigitsDoNot() {
        val col = TableColumn.fromKey("km")
        assertEquals("7", NumericCellParser.parse("۷", .30f, col, 1, true)!!.normalized)
        assertEquals("", NumericCellParser.parse("۷", .29f, col, 1, true)!!.normalized)
        assertEquals("", NumericCellParser.parse("77", .39f, col, 1, true)!!.normalized)
        assertEquals("77", NumericCellParser.parse("77", .40f, col, 1, true)!!.normalized)
    }
    @Test fun numericDotSurvivesBlankGateButBlankAndTextPlaceholderDoNot() {
        val cell = Gray.of(100, 60)
        for (y in 28..31) for (x in 48..51) cell[x, y] = 0
        assertTrue(CellPreparer.hasMeaningfulInk(cell, allowNumericZeroMarks = true))
        assertFalse(CellPreparer.hasMeaningfulInk(cell))
        assertFalse(CellPreparer.hasMeaningfulInk(Gray.of(100, 60), allowNumericZeroMarks = true))
    }
    @Test fun requestedNumericColumnsRecoverZeroEvenIfBlankGateRemovedTinyDot() {
        for (key in listOf("serial", "toll", "food", "km")) {
            val value = NumericCellParser.parse("", 0f, TableColumn.fromKey(key), 1, false)!!
            assertEquals("0", value.normalized)
            assertEquals("", value.raw)
            assertTrue(value.uncertain)
        }
        assertNull(NumericCellParser.parse("", 0f, TableColumn.fromKey("date"), 1, false))
    }
}
