package ir.atieh.formocr.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import ir.atieh.formocr.FormOcrApp
import kotlinx.coroutines.launch

/**
 * Backup / restore.
 *
 * Both actions report what happened in one line under the buttons: a backup that
 * silently wrote nothing (no room, revoked Uri) and one that worked looked
 * identical before.
 */
@Composable
internal fun BackupButtons(app: FormOcrApp) {
    val ctx = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var message by remember { mutableStateOf <String?>(null) }
    var failed by remember { mutableStateOf(false) }
    val backupLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    ctx.contentResolver.openOutputStream(uri)?.use { out ->
                        ir.atieh.formocr.safety.SafetyArchive.write(app.database,out)
                    } ?: error("Cannot write")
                }
                }.onSuccess {
                    message = "پشتیبان نوشته شد و آمادهٔ نگهداری است"
                    failed = false
                    ir.atieh.formocr.pipeline.AppLog.add("پشتیبان: نوشته شد")
                }.onFailure { t ->
                    message = "پشتیبان نوشته نشد: ${t.message ?: t.javaClass.simpleName}"
                    failed = true
                    ir.atieh.formocr.pipeline.AppLog.add("پشتیبان: ناموفق", t)
                }
            }
        } else {
            message = "پشتیبان‌گیری لغو شد"
            failed = false
        }
    }
    val restoreLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    ctx.contentResolver.openInputStream(uri)?.use { input ->
                        ir.atieh.formocr.safety.SafetyArchive.restore(app.database,input)
                    } ?: error("Cannot read")
                }
                }.onSuccess {
                    message = "بازگردانی انجام شد"
                    failed = false
                    ir.atieh.formocr.pipeline.AppLog.add("بازگردانی: انجام شد")
                }.onFailure { t ->
                    message = "بازگردانی ناموفق: ${t.message ?: t.javaClass.simpleName}"
                    failed = true
                    ir.atieh.formocr.pipeline.AppLog.add("بازگردانی: ناموفق", t)
                }
            }
        } else {
            message = "بازگردانی لغو شد"
            failed = false
        }
    }
    androidx.compose.foundation.layout.Column {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { backupLauncher.launch("formocr-backup.json") }
            ) { Text("پشتیبان شواهد دیتابیس (بدون تصاویر)") }
            OutlinedButton(
                onClick = { restoreLauncher.launch(arrayOf("application/json", "*/*")) }
            ) { Text("بازگردانی") }
        }
        if (message != null) {
            androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.height(6.dp))
            Text(
                message!!,
                style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                color = if (failed) androidx.compose.material3.MaterialTheme.colorScheme.error
                else androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
