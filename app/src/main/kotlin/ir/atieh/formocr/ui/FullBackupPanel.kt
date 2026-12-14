package ir.atieh.formocr.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ir.atieh.formocr.FormOcrApp
import kotlinx.coroutines.launch

@Composable
internal fun FullBackupPanel(app: FormOcrApp) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var location by remember { mutableStateOf("در حال بررسی مسیر…") }
    var choices by remember { mutableStateOf<List<Pair<String, Uri>>?>(null) }
    var selected by remember { mutableStateOf<Uri?>(null) }
    fun run(action: suspend () -> String) {
        if(busy) return
        busy = true
        scope.launch {
            message = runCatching { action() }.getOrElse { "ناموفق: ${it.message ?: "خطای ذخیره‌سازی"}" }
            location = app.backups.location()
            busy = false
        }
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if(uri != null) run {
            app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            app.backups.select(uri)
            app.backups.syncScans()
            "پوشه انتخاب شد. برای ماندگاری پس از حذف برنامه، Documents را انتخاب کنید."
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> selected = uri }
    LaunchedEffect(Unit) {
        runCatching { app.backups.initialize(); location = app.backups.location() }
            .onFailure { message = "مسیر پشتیبان را دوباره انتخاب کنید: ${it.message}" }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("پشتیبان‌گیری", style = MaterialTheme.typography.titleMedium)
        Text("همهٔ اسکن‌ها، اصلاحات، تنظیمات و مدل‌ها؛ بدون کلید و توکن. فایل ZIP رمزگذاری نشده است؛ در جای امن نگه دارید.", style = MaterialTheme.typography.bodySmall)
        Text(location, style = MaterialTheme.typography.labelSmall)
        OutlinedButton(enabled = !busy, onClick = { folder.launch(null) }) { Text("انتخاب پوشهٔ Documents (ماندگار پس از حذف)") }
        OutlinedButton(enabled = !busy, onClick = { run { app.backups.create(); "پشتیبان ZIP کامل ایجاد شد" } }) { Text("ایجاد پشتیبان الان") }
        OutlinedButton(enabled = !busy, onClick = { run { choices = app.backups.available(); "پشتیبان را انتخاب کنید" } }) { Text("بازیابی از پشتیبان") }
        OutlinedButton(enabled = !busy, onClick = {
            run {
                val uri = app.backups.folderUri()
                if(uri.scheme == "file") {
                    val share = app.backups.shareUri()
                    val intent = Intent(Intent.ACTION_SEND).setType("application/zip")
                        .putExtra(Intent.EXTRA_STREAM, share)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    app.startActivity(Intent.createChooser(intent, "اشتراک پشتیبان").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    "آخرین ZIP برای اشتراک آماده شد"
                } else {
                    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "vnd.android.document/directory")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    app.startActivity(Intent.createChooser(intent, "پوشه پشتیبان").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    "پوشه باز شد"
                }
            }
        }) { Text("اشتراک‌گذاری پوشه پشتیبان / باز کردن") }
        if(busy) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("در حال کپی و بررسی فایل‌ها؛ لطفاً صبر کنید…") }
        if(message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall)
    }
    choices?.let { files ->
        AlertDialog(onDismissRequest = { choices = null }, title = { Text("بازیابی از پشتیبان") },
            text = { Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                if(files.isEmpty()) Text("پشتیبانی در این پوشه نیست؛ می‌توانید ZIP را از حافظه انتخاب کنید.")
                for((name, uri) in files) TextButton(onClick = { choices = null; selected = uri }) { Text(name) }
            } },
            confirmButton = { TextButton(onClick = { choices = null; picker.launch(arrayOf("application/zip", "application/octet-stream")) }) { Text("انتخاب ZIP از حافظه") } },
            dismissButton = { TextButton(onClick = { choices = null }) { Text("انصراف") } })
    }
    selected?.let { uri ->
        AlertDialog(onDismissRequest = { selected = null }, title = { Text("تأیید بازیابی کامل") },
            text = { Text("تاریخچه و تنظیمات فعلی با پشتیبان جایگزین می‌شوند. ابتدا پشتیبان فعلی بگیرید. هنگام بازیابی اسکن نکنید. مدل‌ها پس از بازکردن دوبارهٔ برنامه بارگذاری می‌شوند.") },
            confirmButton = { TextButton(onClick = { selected = null; run { app.backups.restore(uri); "بازیابی انجام شد؛ تاریخچه به‌روز شد. برنامه را برای مدل‌های بازیابی‌شده دوباره باز کنید." } }) { Text("بازیابی") } },
            dismissButton = { TextButton(onClick = { selected = null }) { Text("انصراف") } })
    }
}
