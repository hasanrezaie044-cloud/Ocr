package ir.atieh.formocr.export

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.text.TextPaint
import ir.atieh.formocr.data.Cell
import ir.atieh.formocr.data.Record
import ir.atieh.formocr.pipeline.TableColumn
import ir.atieh.formocr.pipeline.Confidence
import ir.atieh.formocr.pipeline.PersianText
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min

/**
 * Export of a scanned form to CSV, XLSX and PDF.
 *
 * All three honour the same contract: the value that is written is
 * [Cell.effectiveText] -- the human correction when one exists, otherwise the
 * OCR reading.  Cells that the engine flagged as uncertain are additionally
 * marked in a dedicated column and, in the PDF, rendered in graded ink
 * (black = confident, green = corrected by the user, amber = medium, orange =
 * low), so a person receiving the export can see which numbers were not.
 */
object Exporter {

    private fun columnsOf(cells: List<Cell>): List<TableColumn> =
        TableColumn.order(cells.map { it.columnKey } + "rownum")

    private fun headerRow(columns: List<TableColumn>): List<String> =
        columns.map { it.labelFa } + listOf("وضعیت")

    private fun statusOf(cell: Cell): String = when {
        cell.wasCorrected -> "اصلاح‌شده"
        cell.uncertain -> "نیاز به بازبینی"
        else -> "خودکار"
    }

    // --------------------------------------------------------------- CSV

    /**
     * UTF-8 CSV with a BOM, because Excel on Windows will otherwise render
     * Persian as mojibake.
     */
    fun writeCsv(record: Record, cells: List<Cell>, out: OutputStream) { val (r,c)=ir.atieh.formocr.safety.ExportGate.project(record,cells); writeCsvProjected(r,c,out) }
    private fun writeCsvProjected(record: Record, cells: List<Cell>, out: OutputStream) {
        // The leading index already represents rownum; never export it twice.
        val columns = columnsOf(cells).filterNot { it.key == "rownum" }
        val sb = StringBuilder()
        sb.append('\uFEFF')
        // leading row-number column, then the data columns, then the status
        sb.append((listOf("ردیف") + headerRow(columns)).joinToString(",") { csv(it) }).append("\r\n")
        val byRow = cells.groupBy { it.rowIndex }.toSortedMap()
        for ((rowIdx, rowCells) in byRow) {
            val byCol = rowCells.associateBy { it.columnKey }
            val vals = ArrayList<String>(columns.size + 2)
            vals.add(csv(byCol["rownum"]?.effectiveText ?: ""))
            for (c in columns) vals.add(csv(byCol[c.key]?.effectiveText ?: ""))
            val flagged = rowCells.firstOrNull { it.uncertain }
            vals.add(csv(flagged?.let { statusOf(it) }
                ?: if (rowCells.any { it.wasCorrected }) "اصلاح‌شده" else "خودکار"))
            sb.append(vals.joinToString(",")).append("\r\n")
        }
        // metadata trailer, so the file is self-describing
        sb.append("\r\n")
        sb.append(csv("# فرم: " + (record.pageLabel ?: "-"))).append("\r\n")
        sb.append(csv("# ماه: " + (record.monthKey ?: "-"))).append("\r\n")
        sb.append(csv("# تاریخ اسکن: " + fmt(record.capturedAt))).append("\r\n")
        out.write(sb.toString().toByteArray(Charsets.UTF_8))
        out.flush()
    }

    private fun csv(s: String): String {
        val needsQuote = s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        val body = s.replace("\"", "\"\"")
        return if (needsQuote) "\"$body\"" else body
    }

    // -------------------------------------------------------------- XLSX

    fun writeXlsx(record: Record, cells: List<Cell>, out: OutputStream) { val (r,c)=ir.atieh.formocr.safety.ExportGate.project(record,cells); writeXlsxProjected(r,c,out) }
    private fun writeXlsxProjected(record: Record, cells: List<Cell>, out: OutputStream) {
        val columns = columnsOf(cells).filterNot { it.key == "rownum" }
        val w = XlsxWriter(sheetName = sheetNameFor(record))
        val widths = ArrayList<Double>()
        widths.add(6.0)
        columns.forEach { c ->
            widths.add(
                when (c.kind) {
                    ir.atieh.formocr.pipeline.ColumnKind.TEXT -> 30.0
                    ir.atieh.formocr.pipeline.ColumnKind.DATE -> 14.0
                    else -> 13.0
                }
            )
        }
        widths.add(18.0)
        w.columnWidths = widths

        // The writer takes XlsxWriter.Cell values, not Strings; the header row is
        // plain text, so wrap each label.
        w.addHeaderRow((listOf("${record.pageLabel} | ردیف") + columns.map { it.labelFa } + listOf("وضعیت"))
            .map { XlsxWriter.Cell.Text(it) })
        val byRow = cells.groupBy { it.rowIndex }.toSortedMap()
        for ((rowIdx, rowCells) in byRow) {
            val byCol = rowCells.associateBy { it.columnKey }
            val line = ArrayList<XlsxWriter.Cell>()
            line.add(XlsxWriter.Cell.Text(byCol["rownum"]?.effectiveText ?: ""))
            for (c in columns) {
                val cell = byCol[c.key]
                val text = cell?.effectiveText ?: ""
                line.add(XlsxWriter.Cell.Text(text))
            }
            line.add(XlsxWriter.Cell.Text(
                if (rowCells.any { it.uncertain }) "نیاز به بازبینی" else
                    if (rowCells.any { it.wasCorrected }) "اصلاح‌شده" else "خودکار"
            ))
            w.addRow(line)
        }
        // a small audit block at the bottom
        w.addRow(XlsxWriter.Cell.Text(""))
        w.addRow(XlsxWriter.Cell.Text("تاریخ اسکن"), XlsxWriter.Cell.Text(fmt(record.capturedAt)))
        w.addRow(XlsxWriter.Cell.Text("مدل OCR"), XlsxWriter.Cell.Text(record.modelTag ?: "-"))
        w.addRow(XlsxWriter.Cell.Text("اعتماد شبکه"), XlsxWriter.Cell.Text("%.2f".format(record.gridConfidence)))
        w.writeTo(out)
        out.flush()
    }

    private fun sheetNameFor(record: Record): String {
        val base = record.pageLabel ?: record.monthKey ?: "Form"
        // Excel caps sheet names at 31 chars and forbids : \ / ? * [ ]
        return base.replace(Regex("[:\\\\/?*\\[\\]]"), "-").take(31).ifBlank { "Form" }
    }

    // --------------------------------------------------------------- PDF

    /**
     * Renders a paginated, right-to-left table with the review status
     * highlighted.  Uses the platform [PdfDocument]: no external PDF library,
     * no font embedding problems, and it produces a file that opens everywhere.
     */
    fun writePdf(record: Record,cells: List<Cell>,pageWidth:Int,pageHeight:Int,out:OutputStream,pagesDir:java.io.File?=null) { val (r,c)=ir.atieh.formocr.safety.ExportGate.project(record,cells); writePdfProjected(r,c,pageWidth,pageHeight,out,pagesDir) }
    private fun writePdfProjected(
        record: Record,
        cells: List<Cell>,
        pageWidth: Int,
        pageHeight: Int,
        out: OutputStream,
        pagesDir: java.io.File? = null
    ) {
        val doc = PdfDocument()
        val margin = 28f
        val columns = columnsOf(cells)
        val headerH = 26f
        // Row height is adapted to the page instead of fixed.
        //
        // A fixed 22 dp row on A4 holds 34 rows; the form can have 38.  Those
        // last four rows were silently carried onto a second page with its own
        // header, which made the export look like two different forms and made
        // a re-import read only the first one.  Shrinking to fit keeps the whole
        // table on one page whenever it can; 14 pt is the floor where an 11 pt
        // digit still fits between the rules.
        val rowCount = cells.map { it.rowIndex }.distinct().size.coerceAtLeast(1)
        val available = pageHeight - 2 * margin - 18f - headerH - 40f
        val rowH = (available / rowCount).coerceIn(14f, 22f)
        // No separate row-index gutter: the form already has a «ردیف» column,
        // and printing a second one beside it only confused the reader.  The
        // grid knows the row order, so that column prints the layout index
        // (always right) instead of the OCR reading (often wrong for the tiny
        // printed Persian digits, which scored ~64 % exact).
        val usableW = pageWidth - 2 * margin

        val baseWeight = widthsOf(columns)
        val totalWeight = baseWeight.sum()
        val colW = baseWeight.map { ((it / totalWeight) * usableW).toFloat() }.toFloatArray()

        val titlePaint = TextPaint().apply {
            color = Color.BLACK; textSize = 16f; isAntiAlias = true
            textAlign = Paint.Align.RIGHT
        }
        val bodyPaint = TextPaint().apply {
            color = Color.BLACK; textSize = 9.5f; isAntiAlias = true
            textAlign = Paint.Align.RIGHT
        }
        val warnPaint = TextPaint(bodyPaint).apply { color = Color.rgb(176, 84, 0) }
        val medPaint = TextPaint(bodyPaint).apply { color = Color.rgb(120, 96, 0) }
        val okPaint = TextPaint(bodyPaint).apply { color = Color.rgb(0, 110, 60) }
        val linePaint = Paint().apply {
            color = Color.LTGRAY; strokeWidth = 0.7f; style = Paint.Style.STROKE
        }

        var pageNo = 1
        var pageInfo = doc.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNo).create())
        var canvas = pageInfo.canvas
        var y = margin + 34f

        fun drawPageHeader(c: Canvas) {
            // Title on one line, right-aligned; metadata on the next line.
            // They used to overlap on horizontal 228 mm.
            c.drawText("فرم صورت‌حساب راننده — ${record.pageLabel ?: ""}", pageWidth - margin, margin + 12f, titlePaint)
            val meta = TextPaint(bodyPaint).apply { textSize = 9f; alpha = 200 }
            c.drawText(
                "اسکن: ${fmt(record.capturedAt)}   مدل: ${record.modelTag ?: "-"}   " +
                    "اعتماد شبکه: ${"%.2f".format(record.gridConfidence)}",
                pageWidth - margin, margin + 26f, meta
            )
        }
        drawPageHeader(canvas)
        y = drawQualityWarning(canvas, cells, y, pageWidth, margin, warnPaint)

        // The scanned page itself, scaled to fit under the header.  The export
        // used to ship the numbers with no image at all; a person receiving it
        // could not tell a mis-scanned page from a misread one.
        // imagePath stores the file *name* of the rectified page inside
        // filesDir/pages; decoding it as a bare relative path silently found
        // nothing, which is why the exported PDF carried no page image.
        val scanBitmap = record.imagePath?.let { name ->
            val file = if (java.io.File(name).isAbsolute) java.io.File(name)
                else pagesDir?.let { java.io.File(it, name) }
            file?.let { try { android.graphics.BitmapFactory.decodeFile(it.absolutePath) } catch (e: Exception) { null } }
        }
        if (scanBitmap != null) {
            val maxW = (pageWidth - 2 * margin).toInt()
            val maxH = (pageHeight * 0.22f).toInt()
            val scale = min(maxW.toFloat() / scanBitmap.width, maxH.toFloat() / scanBitmap.height)
            val dw = (scanBitmap.width * scale).toInt().coerceAtLeast(1)
            val dh = (scanBitmap.height * scale).toInt().coerceAtLeast(1)
            var scaled = android.graphics.Bitmap.createScaledBitmap(scanBitmap, dw, dh, true)
            // A dark rectified page (dim capture, aggressively flattened) used
            // to print as a near-black rectangle; lift it so the thumbnail is
            // actually legible.  Display-only: the stored page is untouched.
            if (meanLuma(scaled) < 110) scaled = lift(scaled, 1.65f)
            canvas.drawBitmap(scaled, (pageWidth - margin - dw).toFloat(), y, null)
            y += dh + 10f
            if (scaled !== scanBitmap) scaled.recycle()
            scanBitmap.recycle()
        }

        // print columns right-to-left, as a Persian reader expects
        fun drawHeaderRow(c: Canvas, top: Float) {
            var x = pageWidth - margin
            for (i in columns.indices.reversed()) {
                x -= colW[i]
                // Header labels are Persian and some are long («عوارض بزرگراه»);
                // right-aligned at full paint size they bled into the neighbour
                // and two cells read as one word.  Shrink to fit, never clip.
                val label = paintFor(bodyPaint, columns[i].labelFa, colW[i] - 6f)
                c.drawText(columns[i].labelFa, x + colW[i] - 4f, top + 15f, label)
            }
            c.drawLine(margin, top + headerH, pageWidth - margin, top + headerH, linePaint)
            // Vertical rules.
            //
            // The exported PDF contained 34 horizontal lines and *zero*
            // vertical ones, so the table was printed as a stack of ruled rows
            // with no column separators -- which is exactly the "PDF that
            // merely looks like a table" this work is supposed to stop
            // producing.  `fit()` also silently truncates into a column whose
            // edges are not drawn, so a value that overflowed looked like it
            // belonged to the neighbour.
            var vx = pageWidth - margin
            for (i in 0..columns.size) {
                c.drawLine(vx, top, vx, top + headerH, linePaint)
                if (i < columns.size) vx -= colW[columns.lastIndex - i]
            }
        }
        drawHeaderRow(canvas, y)
        y += headerH

        val byRow = cells.groupBy { it.rowIndex }.toSortedMap()
        for ((rowIdx, rowCells) in byRow) {
            if (y + rowH > pageHeight - margin) {
                doc.finishPage(pageInfo)
                pageNo++
                pageInfo = doc.startPage(
                    PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNo).create()
                )
                canvas = pageInfo.canvas
                drawPageHeader(canvas)
                // The warning is printed once, on page 1.  Repeating it on every
                // continuation page would push the table down unpredictably and
                // could push the first row off the bottom of a page.
                y = margin + 40f
                drawHeaderRow(canvas, y)
                y += headerH
            }
            val byCol = rowCells.associateBy { it.columnKey }
            var x = pageWidth - margin
            for (i in columns.indices.reversed()) {
                x -= colW[i]
                val cell = byCol[columns[i].key]
                val text = cell?.effectiveText ?: ""
                val paint = when {
                    cell == null -> bodyPaint
                    cell.wasCorrected -> okPaint
                    cell.confidence >= Confidence.HIGH.threshold -> bodyPaint
                    cell.confidence >= Confidence.MEDIUM.threshold -> medPaint
                    else -> warnPaint
                }
                // The «ردیف» column prints the row's position, which is known
                // with certainty from the grid; the OCR value is ignored here.
                val raw = if (columns[i].key == "rownum") rowIdx.toString() else text
                // Latin digits in the PDF so a consuming system (or Ctrl-F) can
                // read the numbers; Persian rendering is for the XLSX/review UI.
                val shown = PersianText.digitsToLatin(raw)
                var drawPaint = paintFor(paint, shown, colW[i] - 6f)
                val metrics = drawPaint.fontMetrics
                val placement = PdfRowLayout.place(y, rowH, metrics.top, metrics.bottom)
                if (placement.textScale < 1f) {
                    // paintFor may return a shared paint: do not shrink later cells.
                    drawPaint = TextPaint(drawPaint).apply { textSize *= placement.textScale }
                }
                // Fit the full font box between rules, including Persian marks.
                canvas.drawText(shown, x + colW[i] - 4f, placement.baseline, drawPaint)
            }
            canvas.drawLine(margin, y + rowH, pageWidth - margin, y + rowH, linePaint)
            var vxRow = pageWidth - margin
            for (i in 0..columns.size) {
                canvas.drawLine(vxRow, y, vxRow, y + rowH, linePaint)
                if (i < columns.size) vxRow -= colW[columns.lastIndex - i]
            }
            y += rowH
        }

        // legend
        y += 10f
        if (y < pageHeight - margin) {
            var legendX = pageWidth - margin
            canvas.drawText("مشکی: مطمئن    ", legendX, y + 12f, bodyPaint)
            legendX -= bodyPaint.measureText("مشکی: مطمئن    ")
            canvas.drawText("سبز: اصلاح‌شده    ", legendX, y + 12f, okPaint)
            legendX -= okPaint.measureText("سبز: اصلاح‌شده    ")
            canvas.drawText("کهربایی: احتمالی    ", legendX, y + 12f, medPaint)
            legendX -= medPaint.measureText("کهربایی: احتمالی    ")
            canvas.drawText("نارنجی: نامطمئن اصلاح‌نشده", legendX, y + 12f, warnPaint)
        }
        doc.finishPage(pageInfo)
        doc.writeTo(out)
        doc.close()
        out.flush()
    }

    /**
     * Print a warning banner when the export is not trustworthy.
     *
     * The grid confidence is a *geometry* score.  A 0.94 there means the column
     * boundaries landed on real rules; it says nothing whatever about whether
     * the digits inside those columns were read correctly, and previously the
     * document went out looking authoritative because of it.  These checks look
     * at the data instead: missing columns, no dates, and how much of the sheet
     * came back uncertain.
     *
     * @return the y coordinate the caller should continue from
     */
    private fun drawQualityWarning(
        c: Canvas,
        cells: List<Cell>,
        startY: Float,
        pageWidth: Int,
        margin: Float,
        warnPaint: TextPaint
    ): Float {
        val problems = ArrayList<String>()
        val generic = cells.any { TableColumn.order(listOf(it.columnKey)).first().key.matches(Regex("c\\d+")) }
        if (!generic) {
            val expected = ir.atieh.formocr.pipeline.FormTemplate.COLUMNS.map { it.key }.toSet()
            val present = cells.map { it.columnKey }.toSet()
            val missing = expected - present
            if (missing.isNotEmpty()) {
                val labels = ir.atieh.formocr.pipeline.FormTemplate.COLUMNS
                    .filter { it.key in missing }.joinToString("، ") { it.labelFa }
                problems.add("ستون‌های غایب: $labels")
            }
        }
        val filledRows = cells.filter { it.effectiveText.isNotBlank() }.map { it.rowIndex }.toSet()
        val dates = cells.count { it.columnKey == "date" && it.effectiveText.isNotBlank() }
        if (filledRows.isNotEmpty() && dates == 0) {
            problems.add("هیچ تاریخی خوانده نشد (${filledRows.size} ردیف پر است)")
        }
        val total = cells.count { it.effectiveText.isNotBlank() }
        val uncertain = cells.count { it.uncertain && it.effectiveText.isNotBlank() }
        if (total > 0) {
            val pct = 100.0 * uncertain / total
            if (pct >= 25.0) problems.add("%.0f٪ مقادیر نامطمئن است".format(pct))
        }
        if (problems.isEmpty()) return startY

        var yy = startY
        c.drawText("هشدار: این خروجی تأیید نشده است", pageWidth - margin, yy + 12f, warnPaint)
        yy += 16f
        for (pr in problems) {
            c.drawText("• $pr", pageWidth - margin, yy + 10f, warnPaint)
            yy += 14f
        }
        return yy + 6f
    }

    private fun widthsOf(columns: List<TableColumn>): DoubleArray =
        DoubleArray(columns.size) {
            when (columns[it].kind) {
                ir.atieh.formocr.pipeline.ColumnKind.TEXT -> 3.0
                ir.atieh.formocr.pipeline.ColumnKind.DATE -> 1.6
                else -> 1.2
            }
        }

    /** Trim text with an ellipsis so it never bleeds into the next column. */
    /**
     * Return a paint scaled down so [text] fits [width] without losing a
     * single glyph.  Truncating into a cell whose edges are drawn made a
     * long number look like it belonged to the neighbour; scaling the type
     * down keeps every digit visible and honest.  When even the floor size
     * cannot fit the cell we keep the original (the border contains it
     * visually) rather than dropping trailing digits.
     */
    private fun meanLuma(bmp: android.graphics.Bitmap): Int {
        var sum = 0L
        var n = 0
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        for (p in px) {
            sum += (((p shr 16) and 0xFF) * 299 + ((p shr 8) and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
            n++
        }
        return if (n == 0) 255 else (sum / n).toInt()
    }

    private fun lift(bmp: android.graphics.Bitmap, gain: Float): android.graphics.Bitmap {
        val out = android.graphics.Bitmap.createBitmap(bmp.width, bmp.height, bmp.config ?: android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(out)
        val p = android.graphics.Paint().apply {
            colorFilter = android.graphics.ColorMatrixColorFilter(
                android.graphics.ColorMatrix(floatArrayOf(
                    gain, 0f, 0f, 0f, 18f,
                    0f, gain, 0f, 0f, 18f,
                    0f, 0f, gain, 0f, 18f,
                    0f, 0f, 0f, 1f, 0f
                ))
            )
        }
        c.drawBitmap(bmp, 0f, 0f, p)
        return out
    }

    private fun paintFor(base: TextPaint, text: String, width: Float): TextPaint {
        if (text.isEmpty() || base.measureText(text) <= width) return base
        val out = TextPaint(base)
        var size = base.textSize
        while (size > 6.5f && out.measureText(text) > width) {
            size -= 0.5f
            out.textSize = size
        }
        return out
    }

    private fun fmt(millis: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(millis))
}
