package ir.atieh.formocr.export

import ir.atieh.formocr.data.Cell
import ir.atieh.formocr.data.Record
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class CsvColumnAlignmentTest {
    @Test fun rowNumberAppearsOnceAndDataStayUnderTheirHeaders() {
        val cells = listOf(
            Cell(recordId = 1, rowIndex = 1, columnKey = "rownum", rawText = "99", normalizedText = "99", confidence = .9f, uncertain = false),
            Cell(recordId = 1, rowIndex = 1, columnKey = "date", rawText = "1405/01/01", normalizedText = "1405/01/01", confidence = .9f, uncertain = false)
        )
        val out = ByteArrayOutputStream()
        Exporter.writeCsv(Record(capturedAt = 0), cells, out)
        val lines = out.toString("UTF-8").removePrefix("\uFEFF").split("\r\n")
        val headers = lines[0].split(',')
        val values = lines[1].split(',')
        assertEquals(1, headers.count { it == "ردیف" })
        assertEquals("ردیف", headers.first())
        assertEquals("1", values.first())
        assertEquals(headers.size, values.size)
        assertEquals("1405/01/01", values[headers.indexOf("تاریخ")])
    }
    @Test fun fortyGridRowsExportEvenWhenFirstDateAndFinalRowAreUnreadable() {
        val cells = (1..40).flatMap { row ->
            listOf("rownum", "date", "serial").map { col ->
                Cell(recordId = 1, rowIndex = row, columnKey = col,
                    rawText = "", normalizedText = "", confidence = 0f, uncertain = true)
            }
        }
        val out = ByteArrayOutputStream()
        Exporter.writeCsv(Record(capturedAt = 0, rowCount = 40), cells, out)
        val lines = out.toString("UTF-8").removePrefix("\uFEFF").substringBefore("\r\n\r\n").split("\r\n")
        assertEquals(41, lines.size)
        assertEquals((1..40).map { it.toString() }, lines.drop(1).map { it.substringBefore(',') })
    }
}
