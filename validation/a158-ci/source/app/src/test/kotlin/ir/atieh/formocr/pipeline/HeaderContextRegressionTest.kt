package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

/** Synthetic control-flow cases, not OCR accuracy measurements on the exposed form. */
class HeaderContextRegressionTest {
    @Test fun completeIssueDateIsNeverAnAccountingMonth() {
        listOf("1405/08/17", "۱۴۰۵/۰۸/۱۷", "١٤٠٥/٠٨/١٧", "1405 - 8 - 17", "1405.8.17", "۱۴۰۵／۰۸／۱۷")
            .forEach { assertNull(it, HeaderYearCorrection.context("تاریخ صدور $it")) }
    }
    @Test fun namedMonthAndPrintedYearSurviveDifferentIssueDate() {
        assertEquals(1405 to 7, HeaderYearCorrection.context("ماه کارکرد مهر ۱۴۰۵ تاریخ صدور ۱۴۰۵/۰۸/۱۷"))
        assertEquals(1405 to 7, HeaderYearCorrection.context("سال: ۱۴۰۵ ماه: مهر تاریخ گزارش ۱۴۰۶/۰۸/۱۷"))
    }
    @Test fun repeatedIssueDatesCannotOutvoteFormMonth() {
        val header = "سال ۱۴۰۵ ماه مهر " + "تاریخ صدور ۱۴۰۵/۰۸/۱۷ ".repeat(12)
        assertEquals(1405 to 7, HeaderYearCorrection.context(header))
    }
    @Test fun conflictingMonthEvidenceAbstainsRegardlessOfDuplicateCount() {
        assertNull(HeaderYearCorrection.context("1405/07 ".repeat(10) + "1405/08"))
        assertNull(HeaderYearCorrection.context("سال 1405 ماه مهر ماه آبان"))
        assertNull(HeaderYearCorrection.context("سال 1405 ماه 08 مهر"))
        assertNull(HeaderYearCorrection.context("سال 1405 ماه مهر 1405/08"))
    }
    @Test fun missingOrConflictingYearDoesNotBorrowIssueYear() {
        assertNull(HeaderYearCorrection.context("ماه مهر تاریخ صدور 1405/08/17"))
        assertNull(HeaderYearCorrection.context("مهر 1405 1406"))
        assertNull(HeaderYearCorrection.context("سال 1405 سال 1406 ماه مهر"))
        assertNull(HeaderYearCorrection.context("سال 1406 1405/07"))
    }
    @Test fun explicitNumericMonthAndLegacyYearMonthStillWork() {
        assertEquals(1405 to 7, HeaderYearCorrection.context("سال ۱۴۰۵ ماه ۰۷ تاریخ صدور ۱۴۰۵/۰۸/۱۷"))
        assertEquals(1405 to 7, HeaderYearCorrection.context("1405/07"))
        assertEquals(1405 to 7, HeaderYearCorrection.context("1405/07 ".repeat(6)))
        assertNull(HeaderYearCorrection.context(""))
    }
    @Test fun monthNamesMustBeWholeWords() {
        assertNull(HeaderYearCorrection.context("سال 1405 امیدی"))
        assertEquals(1405 to 10, HeaderYearCorrection.context("سال 1405 ماه دی"))
    }
    private val column = TableColumn.of(Column.DATE)
    private fun row(i: Int, date: String, confidence: Float = .9f, manual: Boolean = false) = FormRow(i,
        mapOf(column to FieldValue(column, i, date, date, confidence, corrected = manual)))
    private fun value(row: FormRow) = row.fields.getValue(column)

    @Test fun correctContextRepairsBoundedYearButRetainsRawDayAndManualEdit() {
        val rows = mutableListOf(row(1,"1409/07/19"), row(2,"1409/07/20", manual = true), row(3,"1415/07/20"))
        val summary = DateReconciler.run(rows, "ماه مهر سال 1405 تاریخ صدور 1405/08/17")
        assertEquals("1405/07", summary.monthKey)
        assertEquals(1, summary.corrected)
        assertEquals("1405/07/19", value(rows[0]).normalized)
        assertEquals("1409/07/19", value(rows[0]).raw)
        assertTrue(value(rows[0]).uncertain)
        assertEquals("1409/07/20", value(rows[1]).normalized)
        assertEquals("1415/07/20", value(rows[2]).normalized)
    }
    @Test fun lowConfidenceOnlyGetsSuggestionAndNoDayRewrite() {
        val rows = mutableListOf(row(1,"1409/07/11", .1f))
        val summary = DateReconciler.run(rows, "مهر 1405 تاریخ صدور 1405/08/17")
        assertEquals(0, summary.corrected)
        assertEquals("1409/07/11", value(rows.single()).normalized)
        assertEquals("1405/07/11", value(rows.single()).suggestedDate)
        assertEquals("1409/07/11", value(rows.single()).raw)
        assertTrue(value(rows.single()).uncertain)
    }
    @Test fun fullDateOnlyCannotOverrideStrictRowMajority() {
        val rows = mutableListOf(row(1,"1405/07/01"), row(2,"1405/07/02"), row(3,"1409/07/03"))
        val summary = DateReconciler.run(rows, "تاریخ صدور 1405/08/17")
        assertEquals("1405/07", summary.monthKey)
        assertEquals("1405/07/03", value(rows.last()).normalized)
    }
}
