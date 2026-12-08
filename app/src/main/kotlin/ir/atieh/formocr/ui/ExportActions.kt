package ir.atieh.formocr.ui

import android.content.Context
import android.net.Uri
import ir.atieh.formocr.data.Cell
import ir.atieh.formocr.data.Record
import ir.atieh.formocr.export.Exporter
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

    suspend fun pdf(context: Context, record: Record, cells: List<Cell>, uri: Uri, ) =
        withContext(Dispatchers.IO) {
            // A4 at 72 dpi is 595 x 842 points
            context.contentResolver.openOutputStream(uri)?.use { out ->
                Exporter.writePdf(record, cells, 595, 842, out)
            } ?: error("cannot open output stream")
        }
}
