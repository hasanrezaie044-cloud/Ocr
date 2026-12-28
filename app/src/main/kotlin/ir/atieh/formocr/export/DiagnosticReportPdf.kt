package ir.atieh.formocr.export

import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import java.io.OutputStream

/** Local, user-requested export of the same snapshot used by Copy report. No log collection. */
object DiagnosticReportPdf {
    fun write(report: String, output: OutputStream) {
        val text = report.ifEmpty { "(گزارش خالی است)" }
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.BLACK
            textSize = 10f
            typeface = Typeface.DEFAULT
        }
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, 523)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
            .setIncludePad(true)
            .setLineSpacing(2f, 1f)
            .build()
        val slices = DiagnosticReportPagination.slices(
            layout.lineCount, 730, layout::getLineTop, layout::getLineBottom)
        val document = PdfDocument()
        try {
            for ((index, slice) in slices.withIndex()) {
                val page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, index + 1).create())
                try {
                    val canvas = page.canvas
                    canvas.save()
                    canvas.clipRect(36f, 60f, 559f, 790f)
                    canvas.translate(36f, 60f - layout.getLineTop(slice.firstLine))
                    // Draw the immutable full layout through this page's exact line window.
                    canvas.clipRect(0, layout.getLineTop(slice.firstLine), 523,
                        layout.getLineBottom(slice.endLine - 1))
                    layout.draw(canvas)
                    canvas.restore()
                    canvas.drawText("FormOCR - diagnostic report", 36f, 36f, paint)
                    canvas.drawText("${index + 1} / ${slices.size}", 36f, 815f, paint)
                } finally {
                    document.finishPage(page)
                }
            }
            document.writeTo(output)
        } finally {
            document.close()
        }
    }
}
