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
        OutlinedButton(enabled = !busy, onClick = { picker.launch(arrayOf("application/zip", "application/octet-stream")) }) { Text("انتخاب ZIP قدیمی از حافظه") }
        OutlinedButton(enabled = !busy, onClick = { run { choices = app.backups.available(); "پشتیبان را انتخاب کنید" } }) { Text("بازیابی از پشتیبان") }
        OutlinedButton(enabled = !busy, onClick = {
            run {
                val share = app.backups.shareUri()
                val intent = Intent(Intent.ACTION_SEND).setType("application/zip")
                    .putExtra(Intent.EXTRA_STREAM, share)
                    .apply { clipData = android.content.ClipData.newRawUri("backup", share) }
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                val chooser = Intent.createChooser(intent, "اشتراک پشتیبان")
                    .apply { clipData = intent.clipData }
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                app.startActivity(chooser)
                "آخرین ZIP برای اشتراک آماده شد؛ فایل رمزگذاری نشده است"
            }
        }) { Text("اشتراک‌گذاری آخرین ZIP") }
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
            text = { Text("صفحات و رکوردها به‌صورت ادغام قرنطینه وارد می‌شوند؛ مدل‌ها و تنظیمات فعال تغییر نمی‌کنند. هنگام بازیابی اسکن نکنید. ZIPهای قدیمی را از انتخاب فایل باز کنید؛ پوشهٔ مشترک قدیمی خودکار استفاده نمی‌شود.") },
            confirmButton = { TextButton(onClick = { selected = null; run { app.backups.restore(uri); "صفحات و رکوردها به صورت ادغام قرنطینه وارد شدند؛ مدل‌ها و تنظیمات تغییر نکردند. شناسهٔ عملیات در safety-restore-journal ثبت شد." } }) { Text("بازیابی") } },
            dismissButton = { TextButton(onClick = { selected = null }) { Text("انصراف") } })
    }
}
