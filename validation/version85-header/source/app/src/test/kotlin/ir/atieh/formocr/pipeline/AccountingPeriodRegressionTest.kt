package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

/** Synthetic field-extraction controls; these are not image OCR accuracy tests. */
class AccountingPeriodRegressionTest {
    @Test fun reportDateIsNotAnAccountingPeriod() {
        listOf("1405/08/17", "۱۴۰۵/۰۸/۱۷", "١٤٠٥/٠٨/١٧", "1405 - 8 - 17", "1405.8.17", "۱۴۰۵／۰۸／۱۷")
            .forEach { assertNull(it, HeaderYearCorrection.context("تاریخ گزارش $it")) }
    }
    @Test fun unlabelledPrintedYearAndNamedMonthAreReadSeparatelyFromReportDate() {
        assertEquals(1405 to 7, HeaderYearCorrection.context("در مهر ماه ۱۴۰۵ تاریخ گزارش ۱۴۰۵/۰۸/۱۷"))
        assertEquals(1405 to 7, HeaderYearCorrection.context("تاریخ گزارش ۱۴۰۶/۰۸/۱۷ مهر ۱۴۰۵"))
    }
    @Test fun allTwelveNamedMonthsWorkWithoutHardcodedPeriod() {
        val names = listOf("فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور", "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند")
        names.forEachIndexed { index, name ->
            assertEquals(name, 1402 to index + 1, HeaderYearCorrection.context("در $name ماه ۱۴۰۲ تاریخ گزارش ۱۴۰۳/۰۱/۱۷"))
        }
    }
    @Test fun duplicateReportReadingsAreNotAdditionalVotes() {
        assertEquals(1405 to 7, HeaderYearCorrection.context("سال ۱۴۰۵ ماه مهر " + "تاریخ گزارش ۱۴۰۵/۰۸/۱۷ ".repeat(12)))
    }
    @Test fun conflictingExplicitPeriodsAbstainEvenWithRepeatedMajority() {
        assertNull(HeaderYearCorrection.context("1405/07 ".repeat(10) + "1405/08"))
        assertNull(HeaderYearCorrection.context("سال 1405 ماه مهر ماه آبان"))
        assertNull(HeaderYearCorrection.context("سال 1405 ماه 08 مهر"))
        assertNull(HeaderYearCorrection.context("سال 1405 ماه مهر 1405/08"))
    }
    @Test fun missingYearCannotBeBorrowedFromIssueDate() {
        assertNull(HeaderYearCorrection.context("ماه مهر تاریخ صدور 1405/08/17"))
        assertNull(HeaderYearCorrection.context("سال 1405/08/17 ماه مهر"))
    }
    @Test fun conflictingYearsRequireReview() {
        assertNull(HeaderYearCorrection.context("سال 1405 سال 1406 ماه مهر"))
        assertNull(HeaderYearCorrection.context("مهر 1405 1406"))
        assertNull(HeaderYearCorrection.context("سال 1406 1405/07"))
    }
    @Test fun legacyNumericPeriodsRemainSupportedAndDuplicatesDoNotHurt() {
        assertEquals(1405 to 7, HeaderYearCorrection.context("1405/07 ".repeat(5)))
        assertEquals(1405 to 7, HeaderYearCorrection.context("سال ۱۴۰۵ ماه ۰۷ تاریخ صدور ۱۴۰۵/۰۸/۱۷"))
        assertNull(HeaderYearCorrection.context(""))
        assertNull(HeaderYearCorrection.context("1405/13"))
    }
    @Test fun monthNameDoesNotMatchInsideUnrelatedWord() {
        assertNull(HeaderYearCorrection.context("سال 1405 امیدی"))
        assertEquals(1405 to 10, HeaderYearCorrection.context("سال 1405 ماه دی"))
    }
    private val column = TableColumn.of(Column.DATE)
    private fun row(i: Int, date: String, confidence: Float = .9f, manual: Boolean = false) = FormRow(i,
        mapOf(column to FieldValue(column, i, date, date, confidence, corrected = manual)))
    private fun value(row: FormRow) = row.fields.getValue(column)

    @Test fun correctPeriodAllowsExistingBoundedYearCorrectionWithoutChangingRawDay() {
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
    @Test fun lowConfidenceRemainsSuggestionOnlyAndDayIsNeverInferred() {
        val rows = mutableListOf(row(1,"1409/07/11", .1f))
        val summary = DateReconciler.run(rows, "مهر 1405 تاریخ صدور 1405/08/17")
        assertEquals(0, summary.corrected)
        assertEquals("1409/07/11", value(rows.single()).normalized)
        assertEquals("1405/07/11", value(rows.single()).suggestedDate)
        assertEquals("1409/07/11", value(rows.single()).raw)
        assertTrue(value(rows.single()).uncertain)
    }
    @Test fun ambiguousExplicitHeaderBlocksOtherwiseStrongRowMajority() {
        val rows = mutableListOf(row(1,"1405/07/01"), row(2,"1405/07/02"), row(3,"1409/07/03"))
        val originals = rows.map { value(it).normalized }
        val summary = DateReconciler.run(rows, "سال 1405 ماه مهر ماه آبان")
        assertNull(summary.monthKey)
        assertEquals(0, summary.corrected)
        assertEquals(originals, rows.map { value(it).normalized })
    }
    @Test fun reportDateOnlyStillPermitsExistingStrictRowMajority() {
        val rows = mutableListOf(row(1,"1405/07/01"), row(2,"1405/07/02"), row(3,"1409/07/03"))
        val summary = DateReconciler.run(rows, "تاریخ صدور 1405/08/17")
        assertEquals("1405/07", summary.monthKey)
        assertEquals("1405/07/03", value(rows.last()).normalized)
    }
}
