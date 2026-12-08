package ir.atieh.formocr.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import ir.atieh.formocr.FormOcrApp
import ir.atieh.formocr.ui.theme.ReviewColors
import androidx.compose.runtime.remember
import kotlinx.coroutines.launch

/**
 * Settings, backup/restore and the "about the accuracy" disclosure.
 *
 * The accuracy card is not decoration: the specification demands that 99 % is a
 * target and never a claim, so the app tells the user, in its own UI, what the
 * measured numbers are and where they came from.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, onDiagnostics: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as FormOcrApp
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("تنظیمات و درباره") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowForward, contentDescription = "بازگشت")
                    }
                }
            )
        }
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Card {
                Column(Modifier.padding(16.dp)) {
                    Text("حریم خصوصی", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "این برنامه هیچ مجوز دسترسی به اینترنت ندارد. تصاویر فرم‌ها و " +
                            "مقادیر استخراج‌شده فقط روی همین گوشی ذخیره می‌شوند و " +
                            "به هیچ سروری فرستاده نمی‌شوند.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Info, contentDescription = null, Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("دربارهٔ دقت", style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "هدف این پروژه دقت ۹۹٪ است، اما این عدد یک هدف است و ادعای " +
                            "عملکرد نیست. عددهای اندازه‌گیری‌شده روی چهار تصویر مرجع " +
                            "در فایل eval/REPORT.md آمده است.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "• خواندن ارقام با یک شبکهٔ CRNN آموزش‌دیده روی همین فرم‌ها انجام می‌شود.\n" +
                            "• متن مقصد/مبداء با Tesseract فارسی و سپس تطبیق با فهرست بستهٔ مکان‌ها.\n" +
                            "• هر مقداری که مطمئن نباشد در صفحهٔ بازبینی با رنگ کهربایی نشان داده می‌شود.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            Card {
                Column(Modifier.padding(16.dp)) {
                    Text("پشتیبان‌گیری", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "از صفحهٔ اصلی، پس از انتخاب یک فرم، می‌توانید خروجی Excel، CSV و PDF بگیرید. " +
                            "برای پشتیبان کامل پایگاه‌داده از ابزار زیر استفاده کنید.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(10.dp))
                    BackupButtons(app)
                }
            }

            Card {
                Column(Modifier.padding(16.dp)) {
                    Text("موتور OCR", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        app.engineError ?: "موتور در حال آماده‌سازی است.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = onDiagnostics) { Text("مشاهدهٔ تشخیص فنی") }
                }
            }

            Divider()
            Text(
                "نسخهٔ ۱.۰.۰ — ساخته‌شده برای فرم صورت‌حساب رانندهٔ شرکت آتیه تعاون سپاهان",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun BackupButtons(app: FormOcrApp) {
    val ctx = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val backupLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val dao = app.database.formDao()
                    val recs = dao.allRecords()
                    val map = recs.associate { it.id to dao.cellsSync(it.id) }
                    ctx.contentResolver.openOutputStream(uri)?.use { out ->
                        ir.atieh.formocr.data.Backup.write(recs, map, out)
                    }
                }
            }
        }
    }
    val restoreLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val dao = app.database.formDao()
                    ctx.contentResolver.openInputStream(uri)?.use { input ->
                        ir.atieh.formocr.data.Backup.restore(input) { rec, cells ->
                            dao.save(rec, cells)
                        }
                    }
                }
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        androidx.compose.material3.OutlinedButton(
            onClick = { backupLauncher.launch("formocr-backup.json") }
        ) { Text("تهیهٔ پشتیبان") }
        androidx.compose.material3.OutlinedButton(
            onClick = { restoreLauncher.launch(arrayOf("application/json", "*/*")) }
        ) { Text("بازگردانی") }
    }
}

/** Technical diagnostics: exactly why the engine behaves the way it does. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as FormOcrApp
    val engine = remember { runCatching { app.engine() }.getOrNull() }
    val tessdata = remember {
        java.io.File(ctx.filesDir, "tessdata/fas.traineddata")
    }
    val model = remember {
        java.io.File(ctx.filesDir, "digits_crnn.onnx")
    }
    val status = remember {
        engine?.diagnostics() ?: listOf("موتور بارگذاری نشد" to (app.engineError ?: "?"))
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("تشخیص فنی") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowForward, contentDescription = "بازگشت")
                    }
                }
            )
        }
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            status.forEach { (k, v) ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(k, style = MaterialTheme.typography.bodyMedium)
                    Text(v, style = MaterialTheme.typography.labelMedium)
                }
            }
            Divider()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (model.exists() && model.length() > 1000) Icons.Default.CheckCircle else Icons.Default.Warning,
                    contentDescription = null,
                    tint = if (model.exists()) ReviewColors.confident else MaterialTheme.colorScheme.error
                )
                Spacer(Modifier.width(8.dp))
                Text("مدل ارقام: ${model.length()} بایت")
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (tessdata.exists() && tessdata.length() > 100_000) Icons.Default.CheckCircle else Icons.Default.Warning,
                    contentDescription = null,
                    tint = if (tessdata.exists()) ReviewColors.confident else MaterialTheme.colorScheme.error
                )
                Spacer(Modifier.width(8.dp))
                Text("دادهٔ آموزش فارسی: ${tessdata.length()} بایت")
            }
        }
    }
}
