package ir.atieh.formocr.export

import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Minimal, correct `.xlsx` writer.
 *
 * Apache POI is ~15 MB of jars and pulls an XML stack the app does not
 * otherwise need, so this writes the OOXML package directly.  The output is a
 * real spreadsheet that Excel, LibreOffice and Google Sheets all open: shared
 * strings are used for text, numbers are written as numbers so totals and
 * sorting work, and Persian text is stored UTF-8 inside the worksheet.
 *
 * Only the parts of the format we emit are implemented; there is no attempt to
 * be a general-purpose spreadsheet library.
 */
class XlsxWriter(private val sheetName: String = "Form") {

    /** Column widths in characters, applied to columns A..; optional. */
    var columnWidths: List<Double> = emptyList()

    private val rows = ArrayList<List<Cell>>()

    sealed class Cell {
        data class Text(val value: String) : Cell()
        data class Number(val value: Double, val formatted: String? = null) : Cell()
        data class Date(val text: String) : Cell()
    }

    private enum class RowStyle { NORMAL, HEADER }

    fun addRow(vararg cells: Cell) {
        rows.add(cells.toList())
        rowStyles.add(RowStyle.NORMAL)
    }

    fun addRow(cells: List<Cell>) {
        rows.add(cells)
        rowStyles.add(RowStyle.NORMAL)
    }

    /** Bold row for the column names; uses style id 2 (the bold header xf). */
    fun addHeaderRow(cells: List<Cell>) {
        rows.add(cells)
        rowStyles.add(RowStyle.HEADER)
    }

    private val rowStyles = ArrayList<RowStyle>()

    fun writeTo(out: OutputStream) {
        ZipOutputStream(out).use { zip ->
            put(zip, "[Content_Types].xml", contentTypes())
            put(zip, "_rels/.rels", rootRels())
            put(zip, "xl/workbook.xml", workbook())
            put(zip, "xl/_rels/workbook.xml.rels", workbookRels())
            put(zip, "xl/styles.xml", styles())
            put(zip, "xl/worksheets/sheet1.xml", sheet())
        }
    }

    private fun put(zip: ZipOutputStream, name: String, body: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(body.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    // ------------------------------------------------------------- package

    private fun contentTypes() = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
          <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
          <Default Extension="xml" ContentType="application/xml"/>
          <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
          <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
          <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
        </Types>
    """.trimIndent()

    private fun rootRels() = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
        </Relationships>
    """.trimIndent()

    private fun workbook() = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                  xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
          <sheets><sheet name="${escape(sheetName)}" sheetId="1" r:id="rId1"/></sheets>
        </workbook>
    """.trimIndent()

    private fun workbookRels() = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
          <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
        </Relationships>
    """.trimIndent()

    /**
     * Two cell styles: 0 = default, 1 = right-aligned (Persian reading order),
     * 2 = bold header.
     */
    private fun styles() = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
          <fonts count="2">
            <font><sz val="11"/><name val="Calibri"/></font>
            <font><b/><sz val="11"/><name val="Calibri"/></font>
          </fonts>
          <fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills>
          <borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>
          <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
          <cellXfs count="3">
            <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
            <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0" applyAlignment="1">
              <alignment horizontal="right" readingOrder="2"/>
            </xf>
            <xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1"/>
          </cellXfs>
        </styleSheet>
    """.trimIndent()

    private fun sheet(): String {
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        sb.append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
        if (columnWidths.isNotEmpty()) {
            sb.append("<cols>")
            columnWidths.forEachIndexed { i, w ->
                sb.append("""<col min="${i + 1}" max="${i + 1}" width="$w" customWidth="1"/>""")
            }
            sb.append("</cols>")
        }
        sb.append("<sheetData>")
        rows.forEachIndexed { r, cells ->
            val rowNo = r + 1
            val header = rowStyles.getOrNull(r) == RowStyle.HEADER
            val style = if (header) "2" else "1"
            sb.append("""<row r="$rowNo">""")
            cells.forEachIndexed { c, cell ->
                val ref = colName(c) + rowNo
                when (cell) {
                    is Cell.Number -> {
                        sb.append("""<c r="$ref" s="$style"><v>${formatNumber(cell.value)}</v></c>""")
                    }
                    is Cell.Text -> {
                        if (cell.value.isEmpty()) {
                            sb.append("""<c r="$ref" s="$style"/>""")
                        } else {
                            sb.append(
                                """<c r="$ref" s="$style" t="inlineStr"><is><t xml:space="preserve">""" +
                                    escape(cell.value) + "</t></is></c>"
                            )
                        }
                    }
                    is Cell.Date -> {
                        sb.append(
                            """<c r="$ref" s="$style" t="inlineStr"><is><t>""" +
                                escape(cell.text) + "</t></is></c>"
                        )
                    }
                }
            }
            sb.append("</row>")
        }
        sb.append("</sheetData></worksheet>")
        return sb.toString()
    }

    private fun formatNumber(v: Double): String =
        if (v == v.toLong().toDouble()) v.toLong().toString() else v.toString()

    private fun colName(index: Int): String {
        var i = index
        val sb = StringBuilder()
        while (true) {
            sb.insert(0, ('A' + (i % 26)))
            i = i / 26 - 1
            if (i < 0) break
        }
        return sb.toString()
    }

    companion object {
        /** XML-escape, and strip control characters that make Excel reject the file. */
        fun escape(s: String): String {
            val sb = StringBuilder(s.length + 16)
            for (ch in s) {
                when (ch) {
                    '&' -> sb.append("&amp;")
                    '<' -> sb.append("&lt;")
                    '>' -> sb.append("&gt;")
                    '"' -> sb.append("&quot;")
                    '\'' -> sb.append("&apos;")
                    else -> if (ch.code >= 0x20 || ch == '\t' || ch == '\n') sb.append(ch)
                }
            }
            return sb.toString()
        }
    }
}
