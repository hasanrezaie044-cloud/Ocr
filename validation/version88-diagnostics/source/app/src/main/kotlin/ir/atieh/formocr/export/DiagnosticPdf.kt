package ir.atieh.formocr.export

import android.content.Context
import android.content.ComponentName
import android.net.Uri
import androidx.core.content.FileProvider
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import androidx.core.content.res.ResourcesCompat
import ir.atieh.formocr.R
import ir.atieh.formocr.pipeline.PersianText
import java.io.File
import java.io.OutputStream

/** Offline, text-based diagnostic PDF. No form images or database access. */
object DiagnosticPdf {
    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842
    private const val MARGIN = 32
    private const val BODY_TOP = 68
    private const val BODY_BOTTOM = 780

    /** Call on a worker dispatcher. The caller owns [output]. */
    fun write(context: Context, report: String, output: OutputStream): Int {
        require(report.isNotBlank()) { "Diagnostic report is empty" }
        val font = ResourcesCompat.getFont(context, R.font.shabnam_regular) ?: Typeface.DEFAULT
        fun paint(size: Float) = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = Color.BLACK
            textSize = size
            typeface = font
        }
        fun layout(text: String, textPaint: TextPaint): StaticLayout =
            StaticLayout.Builder.obtain(text, 0, text.length, textPaint, PAGE_WIDTH - MARGIN * 2)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
                .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
                .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
                .setIncludePad(false)
                .setLineSpacing(2f, 1f)
                .build()

        // Preserve every paragraph and blank line; long paths/hashes wrap as text.
        val body = layout(report.replace("\r\n", "\n").replace('\r', '\n').replace("\t", "    "), paint(9f))
        val tops = IntArray(body.lineCount + 1) { body.getLineTop(it) }
        val slices = DiagnosticPdfPages.split(tops, BODY_BOTTOM - BODY_TOP)
        check(slices.isNotEmpty())
        val title = layout("فرم‌خوان آتیه — گزارش فنی", paint(13f))
        val doc = PdfDocument()
        try {
            slices.forEachIndexed { index, slice ->
                val page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, index + 1).create())
                try {
                    val canvas = page.canvas
                    canvas.drawColor(Color.WHITE)
                    canvas.save()
                    canvas.translate(MARGIN.toFloat(), 26f)
                    title.draw(canvas)
                    canvas.restore()
                    canvas.save()
                    canvas.clipRect(MARGIN, BODY_TOP, PAGE_WIDTH - MARGIN, BODY_TOP + slice.bottom - slice.top)
                    canvas.translate(MARGIN.toFloat(), (BODY_TOP - slice.top).toFloat())
                    body.draw(canvas)
                    canvas.restore()
                    val footer = layout("صفحه ${PersianText.toPersianDigits((index + 1).toString())} از ${PersianText.toPersianDigits(slices.size.toString())}", paint(9f))
                    canvas.save()
                    canvas.translate(MARGIN.toFloat(), 799f)
                    footer.draw(canvas)
                    canvas.restore()
                } finally {
                    doc.finishPage(page)
                }
            }
            doc.writeTo(output)
        } finally {
            doc.close()
        }
        return slices.size
    }

    /** Resolve the provider belonging to THIS package, including debug builds. */
    @Suppress("DEPRECATION")
    fun shareUri(context: Context, file: File): Uri {
        val info = context.packageManager.getProviderInfo(ComponentName(context, FileProvider::class.java), 0)
        check(info.applicationInfo.packageName == context.packageName)
        return FileProvider.getUriForFile(context, info.authority.split(';').first(), file)
    }

    /** A unique private cache file; failed writes never become shareable PDFs. */
    fun create(context: Context, report: String): File {
        val dir = File(context.cacheDir, "exports")
        check(dir.isDirectory || dir.mkdirs()) { "Cannot create report export directory" }
        val file = File.createTempFile("diagnostic_report_", ".pdf", dir)
        return try {
            file.outputStream().use { write(context, report, it) }
            file
        } catch (t: Throwable) {
            file.delete()
            throw t
        }
    }
}
