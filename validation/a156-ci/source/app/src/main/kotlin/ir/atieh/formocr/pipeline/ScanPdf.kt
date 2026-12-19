package ir.atieh.formocr.pipeline

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.io.OutputStream
import kotlin.math.min

/**
 * Multipage PDF of scanned pages — the CamScanner "one file, all pages" output.
 *
 * This is deliberately *separate* from [ir.atieh.formocr.export.Exporter]: that
 * exporter renders the recognised table (values, confidence colours, warnings)
 * and is about the data.  This one reproduces the page images, which is what a
 * scan is for — sending the paper itself.  Both exist because they answer
 * different questions and neither substitutes for the other.
 *
 * Pages are embedded at A4 (1240x1754 px, 150 dpi) and never upscaled beyond
 * their own resolution, so a 2400 px scan prints at full quality and a small
 * one is not blurred into a poster.
 *
 * A landscape page gets a landscape sheet.  The form this app scans is printed
 * with thirteen columns, so a good share of real captures are wider than they
 * are tall; putting one on a portrait page leaves two white bands and shrinks
 * the print by a third.  The image knows its own orientation — the page follows.
 */
object ScanPdf {

    const val PAGE_W = 1240
    const val PAGE_H = 1754

    /** The page box for a page image: A4, rotated when the image is landscape. */
    fun pageSize(imageWidth: Int, imageHeight: Int): Pair<Int, Int> =
        if (imageWidth > imageHeight) PAGE_H to PAGE_W else PAGE_W to PAGE_H

    /**
     * Write [files] as a multipage PDF.
     *
     * @return the number of pages written
     */
    fun writeFiles(files: List<File>, out: OutputStream): Int {
        val doc = PdfDocument()
        val margin = 24f
        var written = 0
        try {
            for ((index, file) in files.withIndex()) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) continue
                val (pageW, pageH) = pageSize(bounds.outWidth, bounds.outHeight)
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= pageW && bounds.outHeight / (sample * 2) >= pageH) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                val bmp = try {
                    BitmapFactory.decodeFile(file.absolutePath, opts)
                } catch (t: Throwable) {
                    null
                } ?: continue
                try {
                    val info = PdfDocument.PageInfo.Builder(pageW, pageH, index + 1).create()
                    val page = doc.startPage(info)
                    drawFit(page.canvas, bmp, 64f, pageW, pageH)
                    val labelPaint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color=android.graphics.Color.BLACK; textSize=24f }
                    page.canvas.drawText(ir.atieh.formocr.safety.AcceptedPolicy.DRAFT_STATUS+" | SOURCE IMAGES ONLY",24f,36f,labelPaint)
                    doc.finishPage(page)
                    written++
                } finally {
                    bmp.recycle()
                }
            }
            if (written == 0) throw IllegalStateException("هیچ صفحه‌ای برای نوشتن PDF نبود")
            doc.writeTo(out)
        } finally {
            doc.close()
        }
        out.flush()
        return written
    }

    private fun drawFit(canvas: Canvas, bmp: Bitmap, margin: Float, pageW: Int, pageH: Int) {
        canvas.drawColor(Color.WHITE)
        val maxW = pageW - 2 * margin
        val maxH = pageH - 2 * margin
        // Float arithmetic: maxW and bmp.width are Ints, and an integer
        // division here would round the whole page down to 0 or 1.
        val scale = min(maxW.toFloat() / bmp.width, maxH.toFloat() / bmp.height)
        val dw = bmp.width * scale
        val dh = bmp.height * scale
        val left = (pageW - dw) / 2f
        val top = (pageH - dh) / 2f
        // FILTER_BITMAP so a 2400 px page lands on 150 dpi canvas without the
        // hard pixel edges that make text look like it was photocopied twice.
        canvas.drawBitmap(
            bmp,
            android.graphics.Rect(0, 0, bmp.width, bmp.height),
            android.graphics.RectF(left, top, left + dw, top + dh),
            Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        )
    }

    /** Write the pages into the app cache and offer the system share sheet. */
    fun share(context: Context, files: List<File>, title: String) {
        val dir = File(context.cacheDir, "scans").apply { mkdirs() }
        val out = File(dir, "scan_${System.currentTimeMillis()}.pdf")
        out.outputStream().use { stream -> writeFiles(files, stream) }
        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", out)
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(android.content.Intent.EXTRA_STREAM, uri)
            putExtra(android.content.Intent.EXTRA_SUBJECT, title)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            android.content.Intent.createChooser(send, null)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
