package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FieldParserTest {

    @Test
    fun `serial identifiers preserve leading zeros in all supported digit scripts`() {
        val serial = TableColumn.of(Column.SERIAL)

        assertEquals("۰۰۴۳۹", FieldParser.parse(serial, 1, "٠٠٤٣٩").normalized)
        assertEquals("۰۰۴۳۹", FieldParser.parse(serial, 1, "00439").normalized)
        assertFalse(FieldParser.parse(serial, 1, "۰۰۴۳۹").uncertain)
    }

    @Test
    fun `identifier parser refuses non-digit characters without rewriting`() {
        val parsed = FieldParser.parse(TableColumn.of(Column.SERIAL), 1, "۰۰A۳۹")

        assertEquals("۰۰A۳۹", parsed.normalized)
        assertTrue(parsed.uncertain)
    }

    @Test
    fun `amounts remain numeric while serials remain identifiers`() {
        val amount = FieldParser.parse(TableColumn.of(Column.TOLL), 1, "۰۰۴۳۹")
        val serial = FieldParser.parse(TableColumn.of(Column.SERIAL), 1, "۰۰۴۳۹")

        assertEquals("۴۳۹", amount.normalized)
        assertEquals("۰۰۴۳۹", serial.normalized)
        assertTrue(Column.SERIAL in Column.NUMERIC)
    }

    @Test
    fun `validated date and hour normalization remain unchanged`() {
        val date = FieldParser.parse(TableColumn.of(Column.DATE), 1, "۱۴۰۵/۰۷/۰۱")
        val hours = FieldParser.parse(TableColumn.of(Column.HOURS), 1, "۱۰")

        assertEquals("1405/07/01", date.normalized)
        assertEquals("10", hours.normalized)
    }
}
