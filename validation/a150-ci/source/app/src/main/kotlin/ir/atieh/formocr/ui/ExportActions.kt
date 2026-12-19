package ir.atieh.formocr.ui

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.content.FileProvider
import ir.atieh.formocr.data.Cell
import ir.atieh.formocr.data.Record
import ir.atieh.formocr.export.Exporter
import ir.atieh.formocr.export.Hocr
import ir.atieh.formocr.export.SearchablePdf
import java.io.File
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Writes an export to a URI the user picked through the system file picker.
 *
 * Using SAF (Storage Access Framework) instead of a fixed folder means the app
 * needs no storage permission and the user keeps control of where the file
 * lands -- which matters because these exports contain payroll data.
 */
object ExportActions {

    suspend fun csv(context: Context, record: Record, cells: List<Cell>, uri: Uri, ) =
        withContext(Dispatchers.IO) {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                Exporter.writeCsv(record, cells, out)
            } ?: error("cannot open output stream")
        }

    suspend fun xlsx(context: Context, record: Record, cells: List<Cell>, uri: Uri) =
        withContext(Dispatchers.IO) {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                Exporter.writeXlsx(record, cells, out)
            } ?: error("cannot open output stream")
        }

    /**
     * Writes the PDF into the app's cache and opens the system share sheet.
     * CamScanner's primary verb after a scan is "send it somewhere"; the file
     * picker stays available for people who want to file it away.
     */
    suspend fun sharePdf(context: Context, record: Record, cells: List<Cell>) =
        withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "exports").apply { mkdirs() }
            val file = File(dir, "form_${record.id}.pdf")
            val pagesDir = java.io.File(context.filesDir, "pages")
            file.outputStream().use { out -> Exporter.writePdf(record, cells, 595, 842, out, pagesDir) }
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "فرم صورت‌حساب ${record.monthKey ?: ""}")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(
                Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }

    suspend fun pdf(context: Context, record: Record, cells: List<Cell>, uri: Uri, ) =
        withContext(Dispatchers.IO) {
            // A4 at 72 dpi is 595 x 842 points
            val pagesDir = java.io.File(context.filesDir, "pages")
            context.contentResolver.openOutputStream(uri)?.use { out ->
                Exporter.writePdf(record, cells, 595, 842, out, pagesDir)
            } ?: error("cannot open output stream")
        }

    /**
     * The scanned page with an invisible text layer over it — the export to open
     * when the question is "where on the form is this number?" rather than
     * "give me the values".  The table PDF above is a reconstruction and stays
     * the readable artifact; this one keeps the paper as paper and makes the
     * values inside it selectable and searchable in place.
     *
     * The stored rectified page is embedded exactly as it is (JPEG, `DCTDecode`,
     * no re-encode), and each cell's text goes into that cell's own box.
     *
     * Falls back to the table PDF — silently, because the file is still a
     * correct export — when the layer cannot be built: no page image, a page
     * that is not JPEG, more than 250 distinct characters on the page, or a
     * record whose cells carry no geometry (every record written before the
     * rectangles were stored).
     */
    suspend fun searchablePdf(context: Context, record: Record, cells: List<Cell>, uri: Uri) =
        withContext(Dispatchers.IO) {
            val (projectedRecord,acceptedCells)=ir.atieh.formocr.safety.ExportGate.project(record,cells)
            check(projectedRecord.pageLabel?.startsWith("ACCEPTED | ")==true) { "Draft searchable PDF/hOCR refused; use labeled table draft" }
            context.contentResolver.openOutputStream(uri)?.use { out ->
                if (!writeSearchablePage(context, record, acceptedCells, out)) {
                    Exporter.writePdf(record, cells, 595, 842, out, File(context.filesDir, "pages"))
                }
            } ?: error("cannot open output stream")
        }

    /**
     * The recognised cells of this record as one hOCR file.
     *
     * The same input as the searchable PDF and a different artifact: that one is
     * the scanned page with an invisible layer only a PDF reader can read, this
     * one is XHTML with a box around every recognised value, which is what
     * annotation and correction tools read.  The mapping lives in
     * `Hocr.fromCells` so it can be tested without a Context.
     */
    suspend fun hocr(context: Context, record: Record, cells: List<Cell>, uri: Uri) =
        withContext(Dispatchers.IO) {
            val (projectedRecord,acceptedCells)=ir.atieh.formocr.safety.ExportGate.project(record,cells)
            check(projectedRecord.pageLabel?.startsWith("ACCEPTED | ")==true) { "Draft searchable PDF/hOCR refused; use labeled table draft" }
            val (w, h) = pageSize(context, record, cells)
            val html = Hocr.build(listOf(Hocr.fromCells(acceptedCells, w, h, record.imagePath ?: "page")))
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(html.toByteArray(Charsets.UTF_8))
            } ?: error("cannot open output stream")
        }

    /** The stored page's pixel size, or the extent of the cell boxes as a fallback. */
    private fun pageSize(context: Context, record: Record, cells: List<Cell>): Pair<Int, Int> {
        val name = record.imagePath
        if (name != null) {
            val file = if (File(name).isAbsolute) File(name) else File(File(context.filesDir, "pages"), name)
            if (file.isFile && file.length() > 0L) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                if (bounds.outWidth > 0 && bounds.outHeight > 0) return bounds.outWidth to bounds.outHeight
            }
        }
        val w = cells.maxOfOrNull { it.cellRight ?: 0 } ?: 0
        val h = cells.maxOfOrNull { it.cellBottom ?: 0 } ?: 0
        return w.coerceAtLeast(1) to h.coerceAtLeast(1)
    }

    /** True when the searchable page was written; false means "use the table PDF". */
    private fun writeSearchablePage(
        context: Context,
        record: Record,
        cells: List<Cell>,
        out: OutputStream
    ): Boolean {
        val name = record.imagePath ?: return false
        val file = if (File(name).isAbsolute) File(name) else File(File(context.filesDir, "pages"), name)
        if (!file.isFile || file.length() <= 0L) return false
        val jpeg = runCatching { file.readBytes() }.getOrNull() ?: return false
        // Only a JPEG can go in untouched; anything else would have to be
        // re-encoded, and then the table PDF is the better answer.
        if (jpeg.size < 4 || jpeg[0] != 0xFF.toByte() || jpeg[1] != 0xD8.toByte()) return false
        // Bounds only: the bitmap itself is never decoded.
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
        val runs = ArrayList<SearchablePdf.Run>(cells.size)
        for (c in cells) {
            val left = c.cellLeft ?: continue
            val top = c.cellTop ?: continue
            val right = c.cellRight ?: continue
            val bottom = c.cellBottom ?: continue
            val text = c.effectiveText.trim()
            if (text.isEmpty()) continue
            runs.add(SearchablePdf.Run(text, left, top, right, bottom))
        }
        return SearchablePdf.write(jpeg, bounds.outWidth, bounds.outHeight, runs, out)
    }
}
