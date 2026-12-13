package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The cross-cell date pass.
 *
 * The numbers here are taken from the 1.5.3 device export (`form_1.csv`), which
 * is a real page of this form: thirty-eight rows of ۱۴۰۵/۰۷ with two dates that
 * contradict the sheet — «۱۴۰۵/۰۲/۰۴» in row 3 and «۱۴۰۹/۰۷/۱۴» in row 18 — and
 * one day, «۲۲» in row 33, sandwiched between rows reading ۲۷.  All three were
 * exported as confident values.  These tests pin the behaviour that would have
 * caught them.
 */
class DateConsensusTest {

    private fun cell(row: Int, value: String, confidence: Float = 0.62f) = FieldValue(
        column = TableColumn.of(Column.DATE),
        row = row,
        raw = value,
        normalized = value,
        confidence = confidence
    )

    private fun row(index: Int, date: String?, confidence: Float = 0.62f) = FormRow(
        index = index,
        fields = if (date == null) emptyMap() else mapOf(TableColumn.of(Column.DATE) to cell(index, date, confidence))
    )

    private fun dateOf(r: FormRow): FieldValue = r.fields.getValue(TableColumn.of(Column.DATE))

    @Test
    fun `a page of one month keeps every row confident`() {
        val rows = mutableListOf(
            row(1, "1405/07/01"), row(2, "1405/07/01"), row(3, "1405/07/05"), row(4, "1405/07/05")
        )
        val summary = DateConsensus.run(rows)
        assertEquals("1405/07", summary.monthKey)
        assertTrue(summary.touched.isEmpty())
        assertTrue(rows.none { dateOf(it).uncertain })
    }

    @Test
    fun `a date in the wrong month is marked uncertain and left as read`() {
        val rows = mutableListOf(
            row(1, "1405/07/01"), row(2, "1405/07/02"), row(3, "1405/02/04"),
            row(4, "1405/07/05"), row(5, "1409/07/14")
        )
        val summary = DateConsensus.run(rows)
        assertEquals(listOf(3, 5), summary.monthMismatch)
        // Marked, not rewritten: the reader's digits stay exactly as they were.
        assertEquals("1405/02/04", dateOf(rows[2]).normalized)
        assertTrue(dateOf(rows[2]).uncertain)
        assertEquals(Confidence.LOW.threshold, dateOf(rows[2]).confidence, 0.0001f)
        // and the coherent rows are untouched.
        assertFalse(dateOf(rows[0]).uncertain)
        assertFalse(dateOf(rows[3]).uncertain)
    }

    @Test
    fun `a day that steps backwards is flagged together with its predecessor`() {
        // form_1.csv rows 32-34: 27, 22, 27
        val rows = mutableListOf(
            row(32, "1405/07/27"), row(33, "1405/07/22"), row(34, "1405/07/27")
        )
        val summary = DateConsensus.run(rows)
        assertTrue(summary.outOfOrder.contains(33))
        assertTrue(dateOf(rows[1]).uncertain)
    }

    @Test
    fun `repeated days are not a backwards step`() {
        val rows = mutableListOf(
            row(35, "1405/07/28"), row(36, "1405/07/28"), row(37, "1405/07/28"), row(38, "1405/07/28")
        )
        val summary = DateConsensus.run(rows)
        assertTrue(summary.outOfOrder.isEmpty())
        assertTrue(rows.none { dateOf(it).uncertain })
    }

    @Test
    fun `a cell already uncertain is not used to judge its neighbours`() {
        val rows = mutableListOf(
            row(1, "1405/07/10"),
            row(2, "1405/07/02", confidence = 0.10f).let { r ->
                FormRow(
                    r.index,
                    r.fields.mapValues { (_, v) -> v.copy(uncertain = true) }
                )
            },
            row(3, "1405/07/11")
        )
        val summary = DateConsensus.run(rows)
        // 10 -> 11 is the honest sequence once the doubtful 02 is excluded.
        assertTrue(summary.outOfOrder.isEmpty())
    }

    @Test
    fun `a date-shaped cell that cannot be a date is marked, not exported`() {
        val rows = mutableListOf(
            row(1, "1405/07/01"), row(2, "1405/07/02"), row(3, "1405/13/05")
        )
        val summary = DateConsensus.run(rows)
        assertEquals(listOf(3), summary.impossible)
        assertTrue(dateOf(rows[2]).uncertain)
        assertEquals("1405/13/05", dateOf(rows[2]).normalized)
    }

    @Test
    fun `a user correction is never re-flagged`() {
        val rows = mutableListOf(
            row(1, "1405/07/01"),
            FormRow(2, mapOf(TableColumn.of(Column.DATE) to cell(2, "1405/02/04").copy(corrected = true)))
        )
        val summary = DateConsensus.run(rows)
        assertTrue(summary.touched.isEmpty())
        assertFalse(dateOf(rows[1]).uncertain)
    }

    @Test
    fun `an empty page is left alone`() {
        val rows = mutableListOf(row(1, null), row(2, null))
        val summary = DateConsensus.run(rows)
        assertEquals(null, summary.monthKey)
        assertTrue(summary.touched.isEmpty())
        assertEquals(0, summary.dated)
    }
}
