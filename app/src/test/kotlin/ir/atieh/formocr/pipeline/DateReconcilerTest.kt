package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test
import ir.atieh.formocr.data.Cell
import ir.atieh.formocr.data.Record
import ir.atieh.formocr.export.Exporter
import java.io.ByteArrayOutputStream

class DateReconcilerTest {
    private val column = TableColumn.of(Column.DATE)
    private fun row(i: Int, date: String, manual: Boolean = false) = FormRow(i,
        mapOf(column to FieldValue(column, i, date, date, .9f, corrected = manual)))
    private fun value(row: FormRow) = row.fields.getValue(column)

    @Test fun deviceSevenWrongYearsAreForcedByStrictMajorityAndRawDaysSurvive() {
        val wrong = mapOf(8 to "02", 18 to "11", 30 to "22", 33 to "22", 35 to "24", 36 to "25", 39 to "28")
        val rows = (1..40).filter { it != 7 }.map { i ->
            row(i, if(i in wrong) "1409/06/${wrong[i]}" else "1405/06/%02d".format((i*28/40+1).coerceAtMost(30)))
        }.toMutableList()
        val originals = rows.associate { it.index to value(it).raw }
        val summary = DateReconciler.run(rows, "")
        assertEquals("1405/06", summary.monthKey)
        assertEquals(39, summary.dated)
        assertEquals(7, summary.corrected)
        assertEquals(0, summary.remaining)
        assertTrue(summary.lineFa().contains("۳۹ تاریخ، ۷ اصلاح شد، ۰ باقی‌مانده"))
        rows.forEach {
            assertEquals(originals[it.index], value(it).raw)
            assertTrue(value(it).normalized.startsWith("1405/06/"))
            assertEquals(originals[it.index]!!.takeLast(2), value(it).normalized.takeLast(2))
        }
    }
    @Test fun explicitOperatingHeaderWinsOverWrongYearInSameMonth() {
        val rows = (1..5).map { row(it, "1409/06/11") }.toMutableList()
        val summary = DateReconciler.run(rows, "سال ۱۴۰۵ ماه شهریور")
        assertEquals(5, summary.corrected)
        assertTrue(rows.all { value(it).normalized == "1405/06/11" })
    }
    @Test fun boundedCorrectionsDoNotCascadeOrChangeDistantValuesOrManualEdits() {
        val rows = mutableListOf(row(1,"1401/06/02"), row(2,"1400/06/03"), row(3,"1405/09/04"),
            row(4,"1405/10/05"), row(5,"1409/07/06"), row(6,"1409/06/07", true), row(7,"1405/03/31"))
        val summary = DateReconciler.run(rows, "سال ۱۴۰۵ ماه شهریور")
        assertEquals(3, summary.corrected)
        assertEquals(listOf("1405/06/02", "1400/06/03", "1405/06/04", "1405/10/05", "1409/07/06", "1409/06/07", "1405/06/31"),
            rows.map { value(it).normalized })
        assertEquals(3, summary.remaining)
    }
    @Test fun noPluralityOrConfidenceMinorityCanForcePageContext() {
        val rows = mutableListOf(row(1,"1405/06/01"), row(2,"1405/06/02"), row(3,"1409/06/03"), row(4,"1409/06/04"))
        val originals = rows.map { value(it).normalized }
        val summary = DateReconciler.run(rows, "")
        assertNull(summary.monthKey)
        assertEquals(0, summary.corrected)
        assertEquals(originals, rows.map { value(it).normalized })
    }
    @Test fun strictMajorityUsesEveryReadingNotJustConfidentOnes() {
        val rows = (1..5).map { row(it, if(it <= 3) "1405/06/10" else "1409/06/11") }.toMutableList()
        for(i in 0..2) rows[i] = rows[i].copy(fields = mapOf(column to value(rows[i]).copy(uncertain = true, confidence = .1f)))
        assertEquals(2, DateReconciler.run(rows, "").corrected)
        assertTrue(rows.all { value(it).normalized.startsWith("1405/06") })
    }
    @Test fun normalizedCorrectedDateIsTheActualCsvValueNotRawOcr() {
        val rows = mutableListOf(row(8,"1409/06/02"))
        DateReconciler.run(rows,"1405/06")
        val v = value(rows.single())
        val cell = Cell(recordId = 1, rowIndex = 8, columnKey = "date", rawText = v.raw,
            normalizedText = v.normalized, confidence = v.confidence, uncertain = v.uncertain)
        assertEquals("1405/06/02", cell.effectiveText)
        val output = ByteArrayOutputStream()
        Exporter.writeCsv(Record(id = 1, capturedAt = 0), listOf(cell), output)
        val text = output.toString("UTF-8")
        assertTrue(text.contains("1405/06/02") || text.contains("۱۴۰۵/۰۶/۰۲"))
        assertFalse(text.contains("1409/06/02"))
        assertEquals("1409/06/02", cell.rawText)
    }
    @Test fun reconciliationIsIndependentOfPersianDeviceLocale() {
        val previous = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("fa"))
            val rows = mutableListOf(row(8,"۱۴۰۹/۰۶/۰۲"))
            val summary = DateReconciler.run(rows,"۱۴۰۵/۰۶")
            assertEquals("1405/06", summary.monthKey)
            assertEquals(1, summary.corrected)
            assertEquals(0, summary.remaining)
            assertEquals("1405/06/02", value(rows.single()).normalized)
            assertEquals("۱۴۰۹/۰۶/۰۲", value(rows.single()).raw)
            assertEquals("1405/06/02", WholeCellDateFallback.canonical("۱۴۰۵۰۶۰۲"))
        } finally { java.util.Locale.setDefault(previous) }
    }

}
