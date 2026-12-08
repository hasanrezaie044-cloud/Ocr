package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The printed template is the contract between the detector and the form.
 *
 * These assertions encode the numbers measured from the four reference scans,
 * so if anyone "tidies up" the widths the tests fail instead of the accuracy
 * silently collapsing.
 */
class FormTemplateTest {

    @Test
    fun `template has eleven columns in page order`() {
        assertEquals(11, FormTemplate.COLUMN_UNITS.size)
        assertEquals(11, FormTemplate.COLUMNS.size)
        assertEquals(Column.SERIAL, FormTemplate.COLUMNS.first())
        assertEquals(Column.ROWNUM, FormTemplate.COLUMNS.last())
    }

    @Test
    fun `total width matches measured physical width`() {
        assertEquals(1929, FormTemplate.TOTAL_UNITS)
        assertEquals(1929, FormTemplate.CUMULATIVE.last())
    }

    @Test
    fun `cumulative boundaries are strictly increasing`() {
        for (i in 1 until FormTemplate.CUMULATIVE.size) {
            assertTrue(
                "rule $i must be to the right of rule ${i - 1}",
                FormTemplate.CUMULATIVE[i] > FormTemplate.CUMULATIVE[i - 1]
            )
        }
    }

    @Test
    fun `scale law reproduces the measured scales of the four scans`() {
        // measured row pitches in pixels on the reference images
        val cases = mapOf(
            "D" to (60.7 to 0.994),
            "A" to (72.0 to 1.180),
            "B" to (59.9 to 0.982),
            "C" to (89.2 to 1.461)
        )
        for ((form, pair) in cases) {
            val (pitch, expected) = pair
            val scale = FormTemplate.WIDTH_PER_PITCH * pitch / FormTemplate.TOTAL_UNITS
            assertEquals("scale law for form $form", expected, scale, 0.02)
        }
    }

    @Test
    fun `page order is the reverse of reading order`() {
        val rtl = Column.RTL
        assertEquals(Column.ROWNUM, rtl.first())
        assertEquals(Column.SERIAL, rtl.last())
    }

    @Test
    fun `full page window returns all columns`() {
        assertEquals(11, FormTemplate.columnsForWindow(0, 11).size)
    }

    @Test
    fun `cropped windows return the right columns`() {
        // Form C is cropped on both sides: highway (index 4) .. date (index 9)
        val cWindow = FormTemplate.columnsForWindow(4, 6)
        assertEquals(Column.HIGHWAY, cWindow.first())
        assertEquals(Column.DATE, cWindow.last())

        // Form B starts at km (index 6) and runs to rownum
        val bWindow = FormTemplate.columnsForWindow(6, 5)
        assertEquals(Column.KM, bWindow.first())
        assertEquals(Column.ROWNUM, bWindow.last())
    }

    @Test
    fun `numeric columns include every money and integer column`() {
        assertTrue(Column.SERIAL in Column.NUMERIC)
        assertTrue(Column.HOURS in Column.NUMERIC)
        assertTrue(Column.KM in Column.NUMERIC)
        assertTrue(Column.DATE !in Column.NUMERIC)
        assertTrue(Column.DEST !in Column.NUMERIC)
    }

    @Test
    fun `column labels are the printed persian headers`() {
        assertEquals("ساعات در اختیار", Column.HOURS.labelFa)
        assertEquals("عوارض بزرگراه", Column.HIGHWAY.labelFa)
        assertEquals("ردیف", Column.ROWNUM.labelFa)
    }
}
