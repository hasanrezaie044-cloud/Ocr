package ir.atieh.formocr.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import ir.atieh.formocr.FormOcrApp
import ir.atieh.formocr.data.Record
import ir.atieh.formocr.pipeline.RowRecovery
import kotlin.math.abs

/** A learned count is review evidence, never a command to add/remove rows. */
@Composable
internal fun RowTemplatePanel(record: Record?, columnKeys: List<String>) {
    if(record == null || columnKeys.isEmpty()) return
    val app = LocalContext.current.applicationContext as FormOcrApp
    val prefs = remember { app.getSharedPreferences("learned_row_templates", android.content.Context.MODE_PRIVATE) }
    val key = remember(columnKeys) { "columns:" + columnKeys.sorted().joinToString(",") }
    var expected by remember(record.id, key) { mutableStateOf(prefs.getInt(key, -1).takeIf { it >= 20 }) }
    var ask by remember(record.id, key) { mutableStateOf(expected?.let { abs(record.rowCount - it) > 2 } ?: false) }
    var confirmed by remember(record.id) { mutableStateOf(false) }
    fun confirm() {
        prefs.edit().putInt(key, record.rowCount).apply()
        expected = record.rowCount
        confirmed = true
        ask = false
    }
    val warning = RowRecovery.warning(record.rowCount, expected)
    Surface(color = if(record.rowCount < 38) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer) {
        Column(Modifier.fillMaxWidth().padding(10.dp)) {
            Text("${record.rowCount} ردیف داده" + (expected?.let { " • قالب تأییدشده: $it" } ?: " • قالب هنوز آموزش ندیده است"))
            warning?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            TextButton(enabled = !confirmed && record.rowCount >= 20, onClick = {
                if(expected?.let { abs(record.rowCount-it) > 2 } == true) ask = true else confirm()
            }) { Text(if(confirmed) "تعداد ردیف‌ها تأیید و ذخیره شد" else "تأیید تعداد ردیف‌ها و یادگیری قالب") }
        }
    }
    if(ask) AlertDialog(onDismissRequest = { ask = false }, title = { Text("بازبینی تعداد ردیف‌ها") },
        text = { Text("این اسکن ${record.rowCount} ردیف دارد اما قالب $expected ردیف است. مطمئنید؟") },
        confirmButton = { TextButton(onClick = { confirm() }) { Text("بله، تأیید و یادگیری") } },
        dismissButton = { TextButton(onClick = { ask = false }) { Text("بازبینی می‌کنم") } })
}
