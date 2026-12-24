package ir.atieh.formocr.ui

import android.content.ClipData
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import ir.atieh.formocr.export.DiagnosticPdf
import ir.atieh.formocr.pipeline.AppLog
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** User-initiated exports only. Never share a report or attach forms automatically. */
@Composable
fun DiagnosticsPdfActions(report: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var pendingPath by rememberSaveable { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val path = pendingPath
        if (uri == null) {
            path?.let { File(it).delete() }
            pendingPath = null
            message = "ذخیرهٔ PDF لغو شد"
        } else {
            busy = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val file = path?.let(::File) ?: error("Report snapshot is no longer available")
                        check(file.isFile && file.parentFile?.canonicalFile == File(context.cacheDir, "exports").canonicalFile)
                        context.contentResolver.openOutputStream(uri, "w")?.use { out ->
                            file.inputStream().use { it.copyTo(out) }
                        } ?: error("Cannot open selected destination")
                    }
                    message = "گزارش PDF ذخیره شد"
                    AppLog.add("تشخیص: گزارش PDF در مقصد انتخابی ذخیره شد")
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    AppLog.add("ذخیرهٔ گزارش PDF ناموفق بود", error)
                    message = "ذخیره نشد؛ مقصد و فضای خالی را بررسی و دوباره تلاش کنید"
                } finally {
                    path?.let { File(it).delete() }
                    pendingPath = null
                    busy = false
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("گزارش PDF ممکن است شامل متن خوانده‌شده و مسیر فایل‌ها باشد؛ پیش از ارسال بررسی کنید.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = !busy && pendingPath == null, modifier = Modifier.weight(1f), onClick = saveClick@ {
                if (busy || pendingPath != null) return@saveClick
                val snapshot = report
                busy = true
                message = "در حال ساخت گزارش PDF…"
                scope.launch {
                    var file: File? = null
                    try {
                        file = withContext(Dispatchers.IO) { DiagnosticPdf.create(context, snapshot) }
                        pendingPath = file.absolutePath
                        save.launch("diagnostic_report_${System.currentTimeMillis()}.pdf")
                        message = "محل ذخیرهٔ گزارش PDF را انتخاب کنید"
                    } catch (cancel: CancellationException) {
                        file?.delete()
                        pendingPath = null
                        throw cancel
                    } catch (error: Exception) {
                        AppLog.add("ساخت گزارش PDF ناموفق بود", error)
                        file?.delete()
                        pendingPath = null
                        message = "ساخت یا بازکردن محل ذخیرهٔ PDF ناموفق بود؛ دوباره تلاش کنید"
                    } finally {
                        busy = false
                    }
                }
            }) { Text("ذخیره PDF") }
            OutlinedButton(enabled = !busy && pendingPath == null, modifier = Modifier.weight(1f), onClick = shareClick@ {
                if (busy || pendingPath != null) return@shareClick
                val snapshot = report
                busy = true
                message = "در حال ساخت گزارش PDF…"
                scope.launch {
                    var file: File? = null
                    try {
                        file = withContext(Dispatchers.IO) { DiagnosticPdf.create(context, snapshot) }
                        val uri = DiagnosticPdf.shareUri(context, file)
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "application/pdf"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            putExtra(Intent.EXTRA_SUBJECT, "گزارش فنی فرم‌خوان آتیه")
                            clipData = ClipData.newRawUri("گزارش فنی", uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(intent, "ارسال گزارش PDF").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        // Receiver reads asynchronously. Leave this unique file in app cache.
                        message = "گزارش PDF آماده شد؛ گیرنده را خودتان انتخاب کنید"
                    } catch (cancel: CancellationException) {
                        file?.delete()
                        throw cancel
                    } catch (error: Exception) {
                        AppLog.add("اشتراک گزارش PDF ناموفق بود", error)
                        file?.delete()
                        message = "اشتراک‌گذاری PDF انجام نشد؛ می‌توانید از گزینهٔ ذخیره استفاده کنید"
                    } finally {
                        busy = false
                    }
                }
            }) { Text("اشتراک PDF") }
        }
        if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        message?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
    }
}
