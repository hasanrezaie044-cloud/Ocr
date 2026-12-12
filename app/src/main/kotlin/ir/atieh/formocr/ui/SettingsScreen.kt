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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material3.Switch
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import ir.atieh.formocr.FormOcrApp
import ir.atieh.formocr.ui.theme.FormOcrRadius
import ir.atieh.formocr.ui.theme.ReviewColors
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import ir.atieh.formocr.pipeline.AppLog
import kotlinx.coroutines.launch
import androidx.compose.material3.Button
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ir.atieh.formocr.pipeline.SelfTest
import androidx.compose.ui.graphics.Color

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
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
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
            Card(shape = RoundedCornerShape(FormOcrRadius.cardSmall), elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Lock, contentDescription = null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("حریم خصوصی", style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "این برنامه هیچ مجوز دسترسی به اینترنت ندارد. تصاویر فرم‌ها و " +
                            "مقادیر استخراج‌شده فقط روی همین گوشی ذخیره می‌شوند و " +
                            "به هیچ سروری فرستاده نمی‌شوند.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            Card(
                shape = RoundedCornerShape(FormOcrRadius.cardSmall),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Info, contentDescription = null, Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("دربارهٔ دقت", style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "هدف این پروژه دقت ۹۹٪ است، اما این عدد یک هدف است و ادعای " +
                            "عملکرد نیست. عددهای اندازه‌گیری‌شده روی پنج تصویر مرجع " +
                            "در فایل eval/results.json آمده است.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "• خواندن ارقام با یک شبکهٔ CRNN آموزش‌دیده روی همین فرم‌ها انجام می‌شود.\n" +
                            "• متن مقصد/مبداء با PaddleOCR آزمایشی (یا Tesseract جایگزین) و تطبیق با فهرست مکان‌ها؛ نتیجه باید بازبینی شود.\n" +
                            "• هر مقداری که مطمئن نباشد در صفحهٔ بازبینی با رنگ کهربایی نشان داده می‌شود.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            var autoProcess by remember {
                mutableStateOf(app.prefs.getBoolean(ir.atieh.formocr.FormOcrApp.PREF_AUTO_PROCESS, true))
            }
            Card(shape = RoundedCornerShape(FormOcrRadius.cardSmall), elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)) {
                Row(
                    Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.AutoFixHigh, contentDescription = null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text("پردازش خودکار", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "بعد از شاتر یا انتخاب فایل، بدون صفحهٔ برش، خواندن شروع شود " +
                                "(«خودش اسکن کنه و بخونه»). خاموش کنید تا اول کادر را تنظیم کنید.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = autoProcess,
                        onCheckedChange = {
                            autoProcess = it
                            app.prefs.edit().putBoolean(ir.atieh.formocr.FormOcrApp.PREF_AUTO_PROCESS, it).apply()
                        }
                    )
                }
            }

            Card(shape = RoundedCornerShape(FormOcrRadius.cardSmall), elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Backup, contentDescription = null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("پشتیبان‌گیری", style = MaterialTheme.typography.titleMedium)
                    }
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

            Card(shape = RoundedCornerShape(FormOcrRadius.cardSmall), elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Memory, contentDescription = null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("موتور OCR", style = MaterialTheme.typography.titleMedium)
                    }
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
                    val map = recs.associate { it.id to dao.cells(it.id) }
                    // Training samples and confirmed geometries travel with the
                    // records: a restore that only replayed documents left the
                    // training screen empty, because the crops are files and the
                    // lattices live outside the database.
                    val samples = app.database.trainingDao().all()
                    val payload = ir.atieh.formocr.data.Backup.Training(
                        samples = samples.map { s ->
                            ir.atieh.formocr.data.Backup.Sample(
                                text = s.text,
                                category = s.category,
                                groupId = s.groupId,
                                verified = s.verified,
                                source = s.source,
                                note = s.note,
                                createdAt = s.createdAt,
                                contentHash = s.contentHash,
                                cropBase64 = s.imagePath?.let { p ->
                                    runCatching {
                                        java.io.File(app.filesDir, p).readBytes()
                                    }.getOrNull()?.let { bytes ->
                                        android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                                    }
                                }
                            )
                        },
                        geometries = ir.atieh.formocr.data.TableGeometryStore.exportText(app.filesDir)
                    )
                    ctx.contentResolver.openOutputStream(uri)?.use { out ->
                        ir.atieh.formocr.data.Backup.write(recs, map, out, payload)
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
                        ir.atieh.formocr.data.Backup.restore(
                            input,
                            sink = { rec, cells -> dao.save(rec, cells) },
                            onTraining = { t ->
                                val tdao = app.database.trainingDao()
                                for (s in t.samples) {
                                    val path = s.cropBase64?.let { b64 ->
                                        runCatching {
                                            val bytes = android.util.Base64.decode(b64, android.util.Base64.NO_WRAP)
                                            ir.atieh.formocr.pipeline.training.SampleStorage
                                                .saveBytes(app.filesDir, bytes, "restored-" + System.nanoTime())
                                        }.getOrNull()
                                    }
                                    tdao.insert(
                                        ir.atieh.formocr.data.TrainingSampleEntity(
                                            text = s.text,
                                            category = s.category,
                                            groupId = s.groupId,
                                            imagePath = path,
                                            verified = s.verified,
                                            createdAt = s.createdAt,
                                            contentHash = s.contentHash,
                                            note = s.note,
                                            source = s.source
                                        )
                                    )
                                }
                                ir.atieh.formocr.data.TableGeometryStore
                                    .importText(app.filesDir, t.geometries)
                            }
                        )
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

/**
 * Technical diagnostics: exactly why the engine behaves the way it does.
 *
 * The whole report -- engine state, model sizes, the build's ABI list, and the
 * running [AppLog] -- is assembled into one string with a single copy button.
 * That is the point of the screen.  A user who reports "nothing happens" cannot
 * be helped by a screenshot of a spinner; a pasted log names the failing stage
 * in one line.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as FormOcrApp
    val clipboard = LocalClipboardManager.current

    val tessdata = remember { java.io.File(ctx.filesDir, "tessdata/fas.traineddata") }
    val model = remember { java.io.File(ctx.filesDir, "digits_crnn.onnx") }

    // Rebuilt on demand: the log grows while this screen is open, so a frozen
    // value at first composition would hide the very failure the user came for.
    var status by remember { mutableStateOf(engineStatus(app)) }
    var log by remember { mutableStateOf(AppLog.snapshot()) }
    var copied by remember { mutableStateOf(false) }

    // ---- live engine self-test -------------------------------------------
    //
    // Reading the file sizes on disk answers "are the assets there"; it cannot
    // answer "does recognition work on this phone".  Those were the same thing
    // until a build shipped whose native library had not loaded: both assets
    // showed green and every date came back empty.  The test below actually runs
    // each engine on a picture generated in memory, so a green line means the
    // device really read something just now.
    //
    // Null means "not run yet" so the screen stays honest about what it knows.
    var selfTest by remember { mutableStateOf<List<SelfTest.Line>?>(null) }
    var testing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // ---- environment + memory, captured once per composition ---------------
    //
    // "It crashed" without "on what memory pressure" is undiagnosable on low-RAM
    // phones.  These lines cost three syscalls and answer the two questions
    // every crash report ends with: how much room did the app have, and which
    // version dies.
    val env = remember {
        val pm = ctx.packageManager
        val info = runCatching { pm.getPackageInfo(ctx.packageName, 0) }.getOrNull()
        val versionCode = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 28) info?.longVersionCode else info?.versionCode?.toLong()
        }.getOrNull()
        val rt = Runtime.getRuntime()
        val am = ctx.getSystemService(android.content.Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        val mi = android.app.ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
        val statFs = runCatching { android.os.StatFs(ctx.filesDir.absolutePath) }.getOrNull()
        val storageFree = statFs?.availableBlocksLong?.times(statFs.blockSizeLong) ?: -1L
        mapOf(
            "نسخهٔ کد" to (versionCode?.toString() ?: "?"),
            "هیپ — مصرفی/حداکثر (مگابایت)" to "${(rt.totalMemory() - rt.freeMemory()) / 1048576} / ${rt.maxMemory() / 1048576}",
            "رم آزاد سیستم (مگابایت)" to (if (mi.availMem > 0) (mi.availMem / 1048576).toString() else "?") ,
            "کم‌بود رم؟" to (if (mi.lowMemory) "بله" else "خیر"),
            "فضای آزاد حافظهٔ داخلی (مگابایت)" to (if (storageFree >= 0) (storageFree / 1048576).toString() else "?")
        )
    }
    // Crash evidence from disk: survives the process dying.  Re-read on refresh.
    var crashSummary by remember { mutableStateOf(ir.atieh.formocr.pipeline.CrashLog.lastCrashSummary()) }
    var crashTrail by remember { mutableStateOf(ir.atieh.formocr.pipeline.CrashLog.recent()) }
    // Frozen-UI evidence: the stall guard writes the stack of every thread when
    // the main one stops answering, so "the app hung" arrives with a frame name.
    var stallTrail by remember { mutableStateOf(ir.atieh.formocr.pipeline.MainThreadGuard.recent()) }

    val report = buildString {
        appendLine("=== فرم‌خوان آتیه — گزارش تشخیص ===")
        appendLine("بسته: ${ctx.packageName}")
        appendLine("نسخه: ${runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"}")
        appendLine("اندروید: ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})")
        appendLine("گوشی: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} (${android.os.Build.DEVICE})")
        appendLine("معماری: ${android.os.Build.SUPPORTED_ABIS.joinToString(", ")}")
        env.forEach { (k, v) -> appendLine("$k: $v") }
        appendLine()
        appendLine("--- وضعیت موتور ---")
        status.forEach { (k, v) -> appendLine("$k: $v") }
        appendLine("مدل ارقام: ${model.length()} بایت (${model.absolutePath})")
        appendLine("دادهٔ آموزش فارسی: ${tessdata.length()} بایت (${tessdata.absolutePath})")
        appendLine()
        appendLine("--- آخرین خرابی (crash-log.txt) ---")
        appendLine(crashTrail)
        appendLine()
        appendLine("--- قفل‌شدن رابط کاربری (anr-log.txt) ---")
        appendLine(stallTrail)
        appendLine()
        appendLine("--- گزارش رویدادها ---")
        appendLine(
            "(شروع این فهرست از اجرای قبلی است: اگر برنامه را بستید، خط‌های پیش از " +
                "«اجرای فعلی» متعلق به همان اجرا است.)"
        )
        if (log.isEmpty()) appendLine("(خالی)")
        log.forEach { appendLine(it) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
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
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(report))
                        copied = true
                    }
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "کپی گزارش")
                }
                IconButton(
                    onClick = {
                        status = engineStatus(app)
                        log = AppLog.snapshot()
                        crashSummary = ir.atieh.formocr.pipeline.CrashLog.lastCrashSummary()
                        crashTrail = ir.atieh.formocr.pipeline.CrashLog.recent()
                        stallTrail = ir.atieh.formocr.pipeline.MainThreadGuard.recent()
                        copied = false
                    }
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = "تازه‌سازی")
                }
                Text(
                    if (copied) "گزارش کپی شد — می‌توانید آن را برای پشتیبانی بفرستید"
                    else "برای گزارش مشکل، گزارش را کپی و ارسال کنید",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.align(Alignment.CenterVertically)
                )
            }

            status.forEach { (k, v) ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(k, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        v,
                        style = MaterialTheme.typography.labelMedium,
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }
            }
            env.forEach { (k, v) ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(k, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        v,
                        style = MaterialTheme.typography.labelSmall,
                        textAlign = TextAlign.End,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Divider()

            // ---- self-test block ------------------------------------------
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    enabled = !testing,
                    onClick = {
                        testing = true
                        scope.launch {
                            selfTest = withContext(Dispatchers.Default) {
                                runCatching { SelfTest.run(app.engine()) }
                                    .getOrElse { t ->
                                        AppLog.add("آزمون خودکار موتور شکست خورد", t)
                                        listOf(
                                            SelfTest.Line(
                                                "آزمون موتور", false,
                                                "${t.javaClass.simpleName}: ${t.message ?: ""}"
                                            )
                                        )
                                    }
                            }
                            testing = false
                            log = AppLog.snapshot()
                        }
                    }
                ) { Text(if (testing) "در حال آزمون…" else "آزمون موتور OCR") }
                Text(
                    "هر موتور یک‌بار روی تصویر آزمایشی اجرا می‌شود",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.weight(1f)
                )
            }
            selfTest?.forEach { line ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (line.ok) Icons.Default.CheckCircle else Icons.Default.Warning,
                        contentDescription = null,
                        tint = if (line.ok) ReviewColors.confident else MaterialTheme.colorScheme.error
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(line.name, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            line.detail,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Divider()

            FileRow("مدل ارقام", model, 1000)
            FileRow("دادهٔ آموزش فارسی", tessdata, 100_000)

            Divider()

            // ---- crash evidence survives the process ------------------------
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("خرابی‌های ثبت‌شده (crash-log.txt)", style = MaterialTheme.typography.titleSmall)
                androidx.compose.material3.TextButton(
                    onClick = {
                        ir.atieh.formocr.pipeline.CrashLog.clear()
                        crashSummary = null
                        crashTrail = ir.atieh.formocr.pipeline.CrashLog.recent()
                        stallTrail = ir.atieh.formocr.pipeline.MainThreadGuard.recent()
                    }
                ) { Text("پاک کردن") }
            }
            Text(
                if (crashSummary != null) "آخرین خروج غیرعادی: $crashSummary"
                else "هیچ خروج غیرعادی‌ای ثبت نشده (یا پاک شده است).",
                style = MaterialTheme.typography.labelSmall,
                color = if (crashSummary != null) MaterialTheme.colorScheme.error
                       else MaterialTheme.colorScheme.onSurfaceVariant
            )
            SelectionContainer {
                Text(
                    crashTrail,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
            }

            Text("گزارش رویدادها", style = MaterialTheme.typography.titleSmall)
            Text(
                "این گزارش فقط در حافظهٔ همین گوشی و در پوشهٔ خصوصی برنامه ذخیره می‌شود؛ " +
                    "هیچ‌جا فرستاده نمی‌شود مگر وقتی خودتان آن را کپی و ارسال کنید. «شروع نشست» مرز بین هر اجرا را نشان می‌دهد.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            SelectionContainer {
                Text(
                    if (log.isEmpty()) "(خالی)" else log.joinToString("\n"),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

/** Engine state, or the construction error when the engine could not be built. */
private fun engineStatus(app: FormOcrApp): List<Pair<String, String>> = runCatching {
    app.engine().diagnostics()
}.getOrElse { t ->
    AppLog.add("ساخت موتور ناموفق", t)
    listOf(
        "موتور OCR" to "بارگذاری نشد",
        "خطا" to (t.message ?: t.javaClass.simpleName)
    )
}

@Composable
private fun FileRow(label: String, file: java.io.File, minimum: Long) {
    val ok = file.exists() && file.length() >= minimum
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            if (ok) Icons.Default.CheckCircle else Icons.Default.Warning,
            contentDescription = null,
            tint = if (ok) ReviewColors.confident else MaterialTheme.colorScheme.error
        )
        Spacer(Modifier.width(8.dp))
        Text("$label: ${file.length()} بایت")
    }
}
