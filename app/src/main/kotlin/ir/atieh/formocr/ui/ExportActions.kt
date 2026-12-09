package ir.atieh.formocr.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import ir.atieh.formocr.data.Cell
import ir.atieh.formocr.data.Record
import ir.atieh.formocr.export.Exporter
import java.io.File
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
                "ir.atieh.formocr.fileprovider",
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
}
