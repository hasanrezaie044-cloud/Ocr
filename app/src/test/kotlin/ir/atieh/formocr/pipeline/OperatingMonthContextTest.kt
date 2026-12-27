package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class OperatingMonthContextTest {
    private val column = TableColumn.fromKey("date")
    private fun rows(month: String = "08") = (1..3).map { i ->
        val text = "1405/$month/0$i"
        FormRow(i, mapOf(column to FieldValue(column, i, text, text, .95f)))
    }.toMutableList()

    @Test fun reportDatesNeverSupplyAnOperatingMonthEvenWhenTruncated() {
        for (header in listOf("تاریخ گزارش: ۱۴۰۵/۰۹/۱۶", "تاریخ گزارش ۱۴۰۵/۰۹",
            "تاریخ صدور: ۱۴۰۵/۰۹", "1405/09/16", "1405-09-16", "1405.09.16", "۱۴۰۵／۰۹／۱۶")) {
            assertNull(header, HeaderYearCorrection.context(header))
            val rows = rows()
            val before = rows.map { it.fields.getValue(column) }
            val summary = DateReconciler.run(rows, header)
            assertEquals(header, "1405/08", summary.monthKey)
            assertEquals(header, 0, summary.corrected)
            assertEquals(header, before, rows.map { it.fields.getValue(column) })
        }
    }

    @Test fun operatingMonthPhraseDoesNotBorrowYearFromReportDate() {
        assertNull(HeaderYearCorrection.context("تاریخ گزارش ۱۴۰۵/۰۹/۱۶ در آبان ماه"))
        assertEquals(1405 to 8, HeaderYearCorrection.context("تاریخ گزارش ۱۴۰۵/۰۹/۱۶ در آبان ماه ۱۴۰۵"))
        assertEquals(1405 to 8, HeaderYearCorrection.context("تاریخ گزارش ۱۴۰۵/۰۹/۱۶ سال ۱۴۰۵ ماه آبان"))
    }

    @Test fun operatingMonthAndYearAreNotHardcodedToAttachedForm() {
        val months = listOf("فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور", "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند")
        for (year in listOf(1399, 1405, 1410)) for ((index, name) in months.withIndex()) {
            assertEquals(year to index + 1, HeaderYearCorrection.context("تاریخ گزارش ۱۴۱۱/۰۱/۰۲ در $name ماه $year"))
        }
    }

    @Test fun conflictingOperatingMonthAndStrictRowMajorityAbstains() {
        val rows = rows()
        val before = rows.map { it.fields.getValue(column) }
        val summary = DateReconciler.run(rows, "سال ۱۴۰۵ ماه آذر")
        assertNull(summary.monthKey)
        assertEquals(0, summary.corrected)
        assertEquals(before, rows.map { it.fields.getValue(column) })
    }

    @Test fun ambiguousNamedMonthsAndYearsDoNotChooseTheFirstMatch() {
        for (header in listOf("سال ۱۴۰۵ ماه آبان ماه آذر", "سال ۱۴۰۵ سال ۱۴۰۶ ماه آبان",
            "در آبان ماه ۱۴۰۵ در آذر ماه ۱۴۰۵")) {
            assertNull(header, HeaderYearCorrection.context(header))
        }
    }

    @Test fun explicitPartialMonthCompatibilityAndSameMonthYearCorrectionSurvive() {
        assertEquals(1405 to 8, HeaderYearCorrection.context("1405/08"))
        assertEquals(1405 to 8, HeaderYearCorrection.context("1405/08 1405/08 1409/08"))
        val rows = mutableListOf(FormRow(1, mapOf(column to
            FieldValue(column, 1, "1409/08/02", "1409/08/02", .95f))))
        assertEquals(1, DateReconciler.run(rows, "سال ۱۴۰۵ ماه آبان").corrected)
        val value = rows.single().fields.getValue(column)
        assertEquals("1405/08/02", value.normalized)
        assertEquals("1409/08/02", value.raw)
        assertEquals("02", value.normalized.takeLast(2))
        assertTrue(value.uncertain)
    }
}
