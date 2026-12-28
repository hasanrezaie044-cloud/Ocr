package ir.atieh.formocr.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ir.atieh.formocr.FormOcrApp
import ir.atieh.formocr.pipeline.AppLog
import ir.atieh.formocr.pipeline.CrashLog
import ir.atieh.formocr.pipeline.MainThreadGuard
import ir.atieh.formocr.pipeline.ScanMode
import ir.atieh.formocr.pipeline.SelfTest
import ir.atieh.formocr.ui.theme.AppNavBar
import ir.atieh.formocr.ui.theme.FormOcrColors
import ir.atieh.formocr.ui.theme.FormOcrRadius
import ir.atieh.formocr.ui.theme.FormOcrSpacing
import ir.atieh.formocr.net.AccountStore
import ir.atieh.formocr.ui.theme.GlassIconButton
import ir.atieh.formocr.ui.theme.PrimaryPill
import ir.atieh.formocr.ui.theme.SectionRow
import ir.atieh.formocr.ui.theme.StateBlock
import ir.atieh.formocr.ui.theme.StateKind
import ir.atieh.formocr.ui.theme.Tag
import ir.atieh.formocr.ui.theme.navContentInset
import ir.atieh.formocr.ui.theme.statusBarInset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Processing and technical settings, v5.
 *
 * Two things this screen refuses to do any more:
 *
 *  * **pretend a switch is a pipeline.**  Automatic processing is one real
 *    switch (auto-confirm the detected corners instead of asking), the
 *    enhancement choice really changes the stored page, and the stage list is
 *    the *actual* trace of the last scan — measured numbers, not a diagram.
 *  * **hide destructive actions behind an unlabelled icon.**  Clearing reports
 *    asks first and is followed by an immediate refresh of what is on screen.
 */
@Composable
fun SettingsV5(
    records: List<ir.atieh.formocr.data.Record>,
    lastScanTrace: List<Pair<String, String>>,
    presentMode: ScanMode,
    onPresentMode: (ScanMode) -> Unit,
    modeOptions: List<ScanMode>,
    onBack: () -> Unit,
    onDiagnostics: () -> Unit,
    onModels: () -> Unit,
    onHome: () -> Unit,
    onScans: () -> Unit,
    onTraining: () -> Unit
) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as FormOcrApp
    var autoProcess by remember {
        mutableStateOf(app.prefs.getBoolean(FormOcrApp.PREF_AUTO_PROCESS, true))
    }

    var cameraQuality by remember { mutableStateOf(CameraQuality.from(app.prefs.getString(CameraQuality.KEY, null))) }
    var previewEnabled by remember { mutableStateOf(app.prefs.getBoolean("scan_preview_enabled", true)) }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = FormOcrSpacing.screen,
                end = FormOcrSpacing.screen,
                top = 12.dp + statusBarInset(),
                bottom = navContentInset()
            ),
            verticalArrangement = Arrangement.spacedBy(FormOcrSpacing.cardGap)
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GlassIconButton(Icons.Default.ArrowForward, "بازگشت", onBack)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("تنظیمات", style = MaterialTheme.typography.headlineMedium)
                        Text(
                            "پردازش، موتور، گزارش‌ها",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item {
                SettingsCard(icon = Icons.Default.Info, title = "کیفیت عکس") {
                    Text("کیفیت بالاتر برای خواندن ارقام؛ وضوح واقعی به دوربین گوشی بستگی دارد.")
                    CameraQuality.entries.forEach { quality ->
                        androidx.compose.material3.FilterChip(
                            selected = cameraQuality == quality,
                            onClick = {
                                cameraQuality = quality
                                app.prefs.edit().putString(CameraQuality.KEY, quality.name).apply()
                            },
                            label = { Text(quality.label) }
                        )
                    }
                }
            }

            // ---- processing -------------------------------------------------
            item { SectionRow("پردازش", action = null) }
            item {
                SettingsCard(icon = Icons.Default.Info, title = "پیش‌نمایش اسکن") {
                    Text("پیش از OCR، فیلتر را انتخاب کنید یا تصویر را در گالری ذخیره کنید.")
                    Switch(checked = previewEnabled, onCheckedChange = {
                        previewEnabled = it
                        app.prefs.edit().putBoolean("scan_preview_enabled", it).apply()
                    })
                }
            }
            item {
                SettingsCard(icon = Icons.Default.Refresh, title = "پردازش خودکار") {
                    Text(
                        "روشن باشد: بعد از شاتر یا انتخاب فایل، برگه خودکار پیدا و کادرش " +
                            "تأیید می‌شود؛ سپس پیش‌نمایش (اگر روشن باشد) نشان داده می‌شود. " +
                            "خاموش باشد: پیش از خواندن، کادر را خودتان تنظیم می‌کنید.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Tag(
                            if (autoProcess) "روشن" else "خاموش",
                            if (autoProcess) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            if (autoProcess) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
                        )
                        Spacer(Modifier.weight(1f))
                        Switch(
                            checked = autoProcess,
                            onCheckedChange = {
                                autoProcess = it
                                app.prefs.edit().putBoolean(FormOcrApp.PREF_AUTO_PROCESS, it).apply()
                                AppLog.add("تنظیمات: پردازش خودکار = ${if (it) "روشن" else "خاموش"}")
                            }
                        )
                    }
                }
            }
            item {
                SettingsCard(icon = Icons.Default.Memory, title = "تصویر نمایش و PDF") {
                    Text(
                        "این انتخاب همان تصویری را می‌سازد که در بازبین و PDF می‌بینید " +
                            "(پردازش صفحه پس از برش). ورودی خواندن OCR جدا است، پس دقت " +
                            "خواندن با این گزینه کم و زیاد نمی‌شود.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        modeOptions.chunked(2).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                row.forEach { mode ->
                                    val selected = mode == presentMode
                                    Surface(
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .clip(RoundedCornerShape(18.dp))
                                            .clickable(onClickLabel = mode.labelFa) { onPresentMode(mode) },
                                        shape = RoundedCornerShape(18.dp),
                                        color = if (selected) MaterialTheme.colorScheme.primaryContainer
                                        else MaterialTheme.colorScheme.surfaceVariant,
                                        border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                                        else BorderStroke(1.dp, Color.Transparent)
                                    ) {
                                        Row(
                                            Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            if (selected) {
                                                Icon(
                                                    Icons.Default.Check,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(Modifier.width(6.dp))
                                            }
                                            Text(
                                                mode.labelFa,
                                                style = MaterialTheme.typography.labelMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                                if (row.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
            item {
                SettingsCard(icon = Icons.Default.Info, title = "آخرین اسکن — مراحل واقعی") {
                    if (lastScanTrace.isEmpty()) {
                        Text(
                            "هنوز اسکنی در این اجرا انجام نشده است. پس از اولین اسکن، " +
                                "همین‌جا می‌بینید چه مراحلی روی همین صفحه اجرا شد و چقدر طول کشید.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            lastScanTrace.forEach { (stage, value) ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        stage,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.width(96.dp)
                                    )
                                    Text(
                                        value,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f),
                                        textAlign = TextAlign.End
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "مراحل تشخیص جدول، استخراج سلول‌ها و OCR فارسی همیشه اجرا می‌شوند؛ " +
                                "خاموش‌کردنشان نتیجه را ناقص می‌کند، پس سوئیچ جدا ندارند.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // ---- engine -----------------------------------------------------
            item { SectionRow("موتور و مدل") }
            item {
                SettingsCard(icon = Icons.Default.Memory, title = "موتور OCR") {
                    Text(
                        app.engineError ?: "موتور در حال آماده‌سازی است.",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (app.engineError != null) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallAction("تشخیص فنی", Icons.Default.Info, onDiagnostics, Modifier.weight(1f))
                        SmallAction("مدیریت مدل‌ها", Icons.Default.Memory, onModels, Modifier.weight(1f))
                    }
                }
            }

            // ---- training sync ---------------------------------------------
            item { SectionRow("همگام‌سازی آموزش (اختیاری)") }
            item { TrainingSyncSettingsCard() }

            // ---- backup -----------------------------------------------------
            item { SectionRow("پشتیبان‌گیری") }
            item {
                SettingsCard(icon = Icons.Default.Backup, title = "پشتیبان کامل") {
                    Text(
                        "همهٔ فرم‌ها، خانه‌ها، نمونه‌های آموزشی و هندسه‌های تأییدشده در یک " +
                            "فایل JSON ذخیره می‌شوند و با همان فایل بازگردانده می‌شوند.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(12.dp))
                    FullBackupPanel(app)
                    Spacer(Modifier.height(12.dp))
                    Text("پشتیبان JSON قدیمی (سازگاری با نسخه‌های قبل)", style = MaterialTheme.typography.labelSmall)
                    BackupButtons(app)
                }
            }

            // ---- privacy / accuracy ----------------------------------------
            item {
                SettingsCard(icon = Icons.Default.Lock, title = "حریم خصوصی") {
                    Text(
                        "خواندن فرم‌ها، اسکن، ذخیره و خروجی‌ها کاملاً روی همین گوشی انجام " +
                            "می‌شود؛ هیچ تصویری برای OCR به هیچ سروری نمی‌رود. " +
                            "دسترسی اینترنت فقط برای دو کار اختیاری است: بارگذاری مجموعهٔ " +
                            "آموزشی که خودتان تأیید کرده‌اید، و دریافت مدل تازهٔ تأییدشده از " +
                            "مخزن GitHub خودتان. اگر میزبان را در بالا خالی بگذارید، " +
                            "برنامه هیچ اتصالی برقرار نمی‌کند.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            item {
                SettingsCard(icon = Icons.Default.Info, title = "دربارهٔ دقت", tint = MaterialTheme.colorScheme.tertiaryContainer) {
                    Text(
                        "هدف ۹۹٪ است و ادعای عملکرد نیست. عددهای اندازه‌گیری‌شده روی " +
                            "تصاویر مرجع در eval/results.json آمده و هر مقدار نامطمئن در " +
                            "بازبینی با رنگ کهربایی نشان داده می‌شود.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            item {
                Text(
                    "نسخهٔ ${versionLabel(ctx)} • ${records.size} فرم ذخیره‌شده",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        AppNavBar(
            items = MainNavItems,
            selected = 3,
            onSelect = { i ->
                when (i) {
                    0 -> onHome()
                    1 -> onScans()
                    2 -> onTraining()
                }
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = FormOcrSpacing.screen, vertical = FormOcrSpacing.navMargin)
        )
    }
}

@Composable
private fun SettingsCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    tint: Color = MaterialTheme.colorScheme.surface,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(FormOcrRadius.card),
        color = tint,
        border = BorderStroke(1.dp, FormOcrColors.hairline)
    ) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun SmallAction(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClickLabel = label, onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun versionLabel(ctx: android.content.Context): String = runCatching {
    val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
    val code = if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
    "${info.versionName} ($code)"
}.getOrDefault("?")

/* ------------------------------------------------------------------------ */
/* Technical diagnostics                                                    */
/* ------------------------------------------------------------------------ */

/**
 * Technical reports.
 *
 * Every action is labelled and every action answers: copy says whether the
 * clipboard write succeeded (the old build flipped a flag and hoped), refresh
 * rebuilds the report from the live sources, and «پاک کردن گزارش‌ها» asks first,
 * then clears memory *and* the on-disk mirror so nothing reappears after a
 * restart.
 */
@Composable
fun DiagnosticsV5(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as FormOcrApp
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    val tessdata = remember { java.io.File(ctx.filesDir, "tessdata/fas.traineddata") }
    val model = remember { java.io.File(ctx.filesDir, "digits_crnn.onnx") }

    var status by remember { mutableStateOf(engineStatus(app)) }
    var log by remember { mutableStateOf(AppLog.snapshot()) }
    var crashTrail by remember { mutableStateOf(CrashLog.recent()) }
    var crashSummary by remember { mutableStateOf(CrashLog.lastCrashSummary()) }
    var stallTrail by remember { mutableStateOf(MainThreadGuard.recent()) }
    var selfTest by remember { mutableStateOf<List<SelfTest.Line>?>(null) }
    var testing by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }

    var pendingPdfReport by remember { mutableStateOf<String?>(null) }
    var pdfExportBusy by remember { mutableStateOf(false) }
    val pdfLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        val snapshot = pendingPdfReport
        pendingPdfReport = null
        if (uri == null) {
            pdfExportBusy = false
        } else if (snapshot == null) {
            pdfExportBusy = false
            toast = "گزارش در دسترس نیست؛ دوباره ذخیرهٔ PDF را بزنید"
        } else {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        ctx.contentResolver.openOutputStream(uri, "w")?.use { output ->
                            ir.atieh.formocr.export.DiagnosticReportPdf.write(snapshot, output)
                        } ?: error("Cannot open selected PDF destination")
                    }
                    toast = "PDF گزارش ذخیره شد؛ می‌توانید آن را از محل انتخاب‌شده ارسال کنید"
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    toast = "ذخیرهٔ PDF ناموفق بود؛ فایل مقصد ممکن است ناقص باشد. کپی گزارش همچنان در دسترس است"
                } finally {
                    pdfExportBusy = false
                }
            }
        }
    }

    val env = remember { environment(ctx) }

    fun refresh() {
        status = engineStatus(app)
        log = AppLog.snapshot()
        crashTrail = CrashLog.recent()
        crashSummary = CrashLog.lastCrashSummary()
        stallTrail = MainThreadGuard.recent()
        toast = "تازه شد — ${log.size} خط گزارش"
    }

    val report = buildString {
        appendLine("=== فرم‌خوان آتیه — گزارش تشخیص ===")
        appendLine("بسته: ${ctx.packageName}")
        appendLine("نسخه: ${versionLabel(ctx)}")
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
        if (log.isEmpty()) appendLine("(خالی)") else log.forEach { appendLine(it) }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(
                    start = FormOcrSpacing.screen,
                    end = FormOcrSpacing.screen,
                    top = 12.dp + statusBarInset(),
                    bottom = 10.dp
                ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassIconButton(Icons.Default.ArrowForward, "بازگشت", onBack)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("گزارش فنی", style = MaterialTheme.typography.headlineMedium, maxLines = 1)
                    Text(
                        "${log.size} خط رویداد • ${status.size} سنجهٔ موتور",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState())
                    .padding(horizontal = FormOcrSpacing.screen)
            ) {
                // ---- labelled actions
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionChip(
                        label = "کپی گزارش",
                        icon = Icons.Default.ContentCopy,
                        modifier = Modifier.weight(1f)
                    ) {
                        val ok = runCatching {
                            clipboard.setText(AnnotatedString(report))
                        }.isSuccess
                        toast = if (ok) "گزارش کپی شد — آمادهٔ ارسال" else "کپی نشد؛ دوباره تلاش کنید"
                        if (ok) AppLog.add("تشخیص: گزارش در کلیپ‌بورد کپی شد")
                    }
                    ActionChip(
                        label = "تازه‌سازی",
                        icon = Icons.Default.Refresh,
                        modifier = Modifier.weight(1f)
                    ) { refresh() }
                }
                Spacer(Modifier.height(8.dp))
                ActionChip(
                    label = if (pdfExportBusy) "در حال ذخیرهٔ PDF…" else "ذخیره PDF گزارش",
                    icon = Icons.Default.ContentCopy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (!pdfExportBusy) {
                        // Freeze the same report text as Copy before opening the system picker.
                        pendingPdfReport = report
                        pdfExportBusy = true
                        try {
                            pdfLauncher.launch("FormOCR_diagnostics_${System.currentTimeMillis()}.pdf")
                        } catch (_: Exception) {
                            pendingPdfReport = null
                            pdfExportBusy = false
                            toast = "انتخاب محل ذخیره باز نشد؛ کپی گزارش همچنان در دسترس است"
                        }
                    }
                }
                if (toast != null) {
                    Spacer(Modifier.height(8.dp))
                    Tag(
                        toast!!,
                        MaterialTheme.colorScheme.onPrimaryContainer,
                        MaterialTheme.colorScheme.primaryContainer
                    )
                }
                Spacer(Modifier.height(12.dp))

                // ---- engine self-test
                Surface(
                    shape = RoundedCornerShape(FormOcrRadius.cardSmall),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, FormOcrColors.hairline)
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("آزمون موتور", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            Text(
                                if (testing) "در حال اجرا…" else "روی تصویر آزمایشی",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "هر موتور یک‌بار واقعاً اجرا می‌شود؛ سبز یعنی همین حالا چیزی خوانده شد.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(10.dp))
                        PrimaryPill(
                            text = if (testing) "در حال آزمون…" else "اجرای آزمون",
                            onClick = {
                                if (!testing) {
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
                                        toast = "آزمون تمام شد"
                                    }
                                }
                            },
                            enabled = !testing,
                            height = 48.dp
                        )
                        selfTest?.forEach { line ->
                            Spacer(Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    if (line.ok) Icons.Default.Check else Icons.Default.Warning,
                                    contentDescription = if (line.ok) "سالم" else "خراب",
                                    tint = if (line.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(line.name, style = MaterialTheme.typography.bodySmall)
                                    Text(
                                        line.detail,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                SectionRow("وضعیت موتور")
                KeyValueCard(status)
                Spacer(Modifier.height(12.dp))
                SectionRow("محیط اجرا")
                KeyValueCard(env)
                Spacer(Modifier.height(12.dp))
                SectionRow("فایل‌های مدل")
                KeyValueCard(
                    listOf(
                        "مدل ارقام" to fileState(model, 1000),
                        "دادهٔ آموزش فارسی" to fileState(tessdata, 100_000)
                    )
                )

                Spacer(Modifier.height(12.dp))
                SectionRow("خرابی‌ها و قفل‌شدن‌ها")
                Surface(
                    shape = RoundedCornerShape(FormOcrRadius.cardSmall),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, FormOcrColors.hairline)
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            if (crashSummary != null) "آخرین خروج غیرعادی: $crashSummary"
                            else "هیچ خروج غیرعادی‌ای ثبت نشده است.",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (crashSummary != null) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        SelectionContainer {
                            Text(
                                crashTrail.ifBlank { "(خالی)" },
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.heightIn(max = 180.dp)
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text("قفل‌شدن رابط کاربری (anr-log.txt)", style = MaterialTheme.typography.labelSmall)
                        SelectionContainer {
                            Text(
                                stallTrail.ifBlank { "(خالی)" },
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.heightIn(max = 140.dp)
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionChip("پاک کردن گزارش‌ها", Icons.Default.Warning, Modifier.weight(1f)) {
                                confirmClear = true
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                SectionRow("گزارش رویدادها", count = log.size.toString())
                Surface(
                    shape = RoundedCornerShape(FormOcrRadius.cardSmall),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, FormOcrColors.hairline)
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(
                            "فقط روی همین گوشی ذخیره می‌شود و جایی فرستاده نمی‌شود. " +
                                "«شروع نشست» مرز میان اجراها است.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        SelectionContainer {
                            Text(
                                if (log.isEmpty()) "(خالی)" else log.joinToString("\n"),
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
                Spacer(Modifier.height(navContentInset()))
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("همهٔ گزارش‌ها پاک شود؟") },
            text = {
                Text(
                    "گزارش رویدادها، خرابی‌ها و قفل‌شدن‌ها پاک می‌شوند — هم از حافظه و هم " +
                        "از فایل. فرم‌ها و مدل‌ها دست‌نخورده می‌مانند و پس از راه‌اندازی مجدد " +
                        "چیزی برنمی‌گردد."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    AppLog.clearAll()
                    CrashLog.clear()
                    MainThreadGuard.clear()
                    confirmClear = false
                    refresh()
                    toast = "گزارش‌ها پاک شد"
                }) { Text("پاک کن", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("انصراف") } }
        )
    }
}

@Composable
private fun ActionChip(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClickLabel = label, onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun KeyValueCard(rows: List<Pair<String, String>>) {
    Surface(
        shape = RoundedCornerShape(FormOcrRadius.cardSmall),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, FormOcrColors.hairline)
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            rows.forEachIndexed { index, (k, v) ->
                if (index > 0) Divider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp)
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        k,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        v,
                        style = MaterialTheme.typography.labelMedium,
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(1f),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

private fun fileState(file: java.io.File, minimum: Long): String =
    if (file.exists() && file.length() >= minimum) "${file.length()} بایت — سالم"
    else if (file.exists()) "${file.length()} بایت — کوچک‌تر از انتظار"
    else "پیدا نشد"

private fun environment(ctx: android.content.Context): List<Pair<String, String>> {
    val rt = Runtime.getRuntime()
    val am = ctx.getSystemService(android.content.Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
    val mi = android.app.ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
    val statFs = runCatching { android.os.StatFs(ctx.filesDir.absolutePath) }.getOrNull()
    val storageFree = statFs?.availableBlocksLong?.times(statFs.blockSizeLong) ?: -1L
    return listOf(
        "هیپ — مصرفی/حداکثر (مگابایت)" to "${(rt.totalMemory() - rt.freeMemory()) / 1048576} / ${rt.maxMemory() / 1048576}",
        "رم آزاد سیستم (مگابایت)" to (if (mi.availMem > 0) (mi.availMem / 1048576).toString() else "?"),
        "کم‌بود رم؟" to (if (mi.lowMemory) "بله" else "خیر"),
        "فضای آزاد حافظهٔ داخلی (مگابایت)" to (if (storageFree >= 0) (storageFree / 1048576).toString() else "?")
    )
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

/**
 * GitHub repository + token for the automatic training lane.
 *
 * The card is explicit about the three things a user needs to know before typing
 * a secret into a phone: what the token is for, which permissions it must have,
 * and how it is stored.  The token field is masked, the stored value is never
 * shown back, and «پاک کردن توکن» leaves every collected sample untouched.
 */
@Composable
private fun TrainingSyncSettingsCard() {
    val context = LocalContext.current
    var loaded by remember { mutableStateOf(AccountStore.load(context)) }
    var owner by remember { mutableStateOf(loaded.owner) }
    var repo by remember { mutableStateOf(loaded.repo) }
    var branch by remember { mutableStateOf(loaded.branch.ifBlank { "main" }) }
    var token by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }

    SettingsCard(icon = Icons.Default.Sync, title = "مخزن GitHub") {
        Text(
            "برای آموزش خودکار، مجموعهٔ تأییدشده به این مخزن فرستاده می‌شود و مدل تازه از " +
                "همان‌جا برمی‌گردد. توکن را از GitHub بسازید (Fine-grained) و فقط این مجوزها را " +
                "بدهید: Contents: read/write، Actions: read/write، Metadata: read — روی همین مخزن.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = owner,
            onValueChange = { owner = it },
            label = { Text("نام کاربری یا سازمان") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = repo,
            onValueChange = { repo = it },
            label = { Text("نام مخزن") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = branch,
            onValueChange = { branch = it },
            label = { Text("شاخه") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = token,
            onValueChange = { token = it },
            label = { Text(if (loaded.canWrite) "توکن (ذخیره شده — برای تعویض وارد کنید)" else "توکن دسترسی") },
            singleLine = true,
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    AccountStore.save(context, owner, repo, branch, token.ifBlank { null })
                    loaded = AccountStore.load(context)
                    token = ""
                    message = if (loaded.canWrite) "ذخیره شد؛ توکن رمزنگاری‌شده روی همین گوشی نگه داشته می‌شود."
                    else "نام مخزن ذخیره شد؛ برای بارگذاری، توکن هم لازم است."
                },
                modifier = Modifier.weight(1f).height(46.dp),
                shape = RoundedCornerShape(16.dp)
            ) { Text("ذخیره", maxLines = 1) }
            OutlinedButton(
                onClick = {
                    AccountStore.clearToken(context)
                    loaded = AccountStore.load(context)
                    message = "توکن پاک شد؛ نمونه‌ها دست‌نخورده روی گوشی مانده‌اند."
                },
                modifier = Modifier.weight(1f).height(46.dp),
                shape = RoundedCornerShape(16.dp)
            ) { Text("پاک کردن توکن", maxLines = 1) }
        }
        message?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            if (loaded.configured) {
                "مخزن: ${loaded.slug} · شاخه ${loaded.branch} · " +
                    (if (loaded.canWrite) "توکن ذخیره شده" else "بدون توکن")
            } else {
                "مخزن تنظیم نشده است؛ بارگذاری و به‌روزرسانی مدل غیرفعال می‌مانند."
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
