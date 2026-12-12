package ir.atieh.formocr.ui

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.School
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ir.atieh.formocr.data.Record
import ir.atieh.formocr.pipeline.PersianText
import ir.atieh.formocr.ui.theme.FormOcrColors
import ir.atieh.formocr.ui.theme.FormOcrRadius
import ir.atieh.formocr.ui.theme.FormOcrSpacing
import ir.atieh.formocr.ui.theme.PillButton
import ir.atieh.formocr.ui.theme.ReviewColors
import ir.atieh.formocr.ui.theme.StatusChip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The list of scanned forms.
 *
 * Deliberately a dense list, not a gallery: the user is checking month totals,
 * so the month, page and number of uncertain cells are the important columns.
 * Every uncertain count is clickable-through to the review screen where the
 * flagged cells are filtered to the top.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    records: List<Record>,
    progress: AppViewModel.Progress?,
    onOpen: (Long) -> Unit,
    onCamera: () -> Unit,
    onImport: () -> Unit,
    onSettings: () -> Unit,
    onTraining: () -> Unit,
    onDelete: (Long) -> Unit,
    onSearch: suspend (String) -> List<Record>,
    onDismissProgress: () -> Unit,
    sessionCount: Int = 0,
    onSessionShare: () -> Unit = {},
    onSessionClear: () -> Unit = {}
) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Record>?>(null) }
    var confirmDelete by remember { mutableStateOf<Record?>(null) }
    val scope = rememberCoroutineScope()
    // The bottom bar used to be decoration: "آخرین اسکن‌ها" reset the search box
    // and left the user on the same screen, which is why the tab looked empty.
    // The selection is real now, and each tab renders its own content.
    var tab by remember { mutableStateOf(0) }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = {
                    Column {
                        Text(
                            when (tab) {
                                1 -> "آخرین اسکن‌ها"
                                2 -> "اعلان‌ها"
                                else -> "فرم‌خوان آتیه"
                            },
                            style = MaterialTheme.typography.titleLarge
                        )
                        Text(
                            when (tab) {
                                1 -> "${PersianText.toPersianDigits(records.size.toString())} فرم ذخیره‌شده"
                                2 -> "هشدارها و وضعیت پردازش"
                                else -> "سلام، خوش آمدید • آماده برای اسکن فرم جدید"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "تنظیمات")
                    }
                }
            )
        },
        bottomBar = {
            AppBottomBar(
                selected = tab,
                onSelect = { i ->
                    if (i == 3) onSettings() else tab = i
                }
            )
        }
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            when (tab) {
                1 -> RecentScansTab(records = results ?: records, onOpen = onOpen)
                2 -> NotificationsTab(
                    progress = progress,
                    sessionCount = sessionCount,
                    onDismiss = onDismissProgress,
                    onOpenLast = { records.firstOrNull()?.let { onOpen(it.id) } }
                )
                else -> HomeTab(
                    records = records,
                    results = results,
                    query = query,
                    onQuery = { q ->
                        query = q
                        scope.launch { results = if (q.isBlank()) null else onSearch(q) }
                    },
                    progress = progress,
                    sessionCount = sessionCount,
                    onCamera = onCamera,
                    onImport = onImport,
                    onOpen = onOpen,
                    onDelete = { confirmDelete = it },
                    onDismissProgress = onDismissProgress,
                    onSessionShare = onSessionShare,
                    onSessionClear = onSessionClear,
                    onTraining = onTraining
                )
            }
        }
    }

    confirmDelete?.let { rec ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            shape = RoundedCornerShape(FormOcrRadius.card),
            // The icon carries the warning so the title can stay short.
            icon = {
                Box(
                    Modifier
                        .size(56.dp)
                        .background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(18.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(26.dp)
                    )
                }
            },
            title = { Text("حذف فرم؟", style = MaterialTheme.typography.titleLarge) },
            text = {
                Text(
                    "فرم «${rec.pageLabel ?: "بدون شماره"}» و همهٔ مقادیر استخراج‌شده و اصلاحات آن حذف می‌شود. این کار برگشت‌پذیر نیست.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDelete(rec.id)
                        confirmDelete = null
                        results = results?.filterNot { it.id == rec.id }
                    },
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("حذف کن", style = MaterialTheme.typography.labelLarge)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }, shape = RoundedCornerShape(50)) {
                    Text("انصراف", style = MaterialTheme.typography.labelLarge)
                }
            }
        )
    }
}

/**
 * Tab 0: the scan-first home screen.
 *
 * Kept as a separate composable so the tab switch above stays readable; the
 * content is the one that was here before.
 */
@Composable
private fun HomeTab(
    records: List<Record>,
    results: List<Record>?,
    query: String,
    onQuery: (String) -> Unit,
    progress: AppViewModel.Progress?,
    sessionCount: Int,
    onCamera: () -> Unit,
    onImport: () -> Unit,
    onOpen: (Long) -> Unit,
    onDelete: (Record) -> Unit,
    onDismissProgress: () -> Unit,
    onSessionShare: () -> Unit,
    onSessionClear: () -> Unit,
    onTraining: () -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        HeroScanCard(onCamera = onCamera, onImport = onImport)

        // The training centre, one tap from the front door.  It is placed here
        // rather than buried in settings because it is the only part of the app
        // that makes the engine better over time, and a feature nobody finds
        // collects nothing.
        Card(
            onClick = onTraining,
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
        ) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.School,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "مرکز آموزش OCR",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Text(
                        "جمع‌آوری نمونهٔ تأییدشده، ساخت مجموعه و مدیریت مدل",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
        }

        // Scan session banner.  The scanner can hold several accepted pages
        // before they are filed; without this the pages would be invisible
        // until the user found the PDF button somewhere else.
        if (sessionCount > 0) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(FormOcrRadius.chip))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "${PersianText.toPersianDigits(sessionCount.toString())} صفحهٔ اسکن‌شده آمادهٔ PDF است",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onSessionShare) { Text("PDF") }
                TextButton(onClick = onSessionClear) { Text("پاک کردن") }
            }
        }

        OutlinedTextField(
            value = query,
            onValueChange = onQuery,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            label = { Text("جست‌وجو در مقصد، مبدأ، ماه، شماره صفحه") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(FormOcrRadius.chip)
        )

        if (progress != null && !progress.finished) {
            ProcessingBanner(progress)
        }
        if (progress?.error != null) {
            ErrorBanner(progress.error!!) { onDismissProgress() }
        }

        val list = results ?: records
        if (results == null && records.isNotEmpty()) {
            Text(
                "اسکن‌های اخیر",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 2.dp)
            )
        }
        RecordList(list = list, onOpen = onOpen, onDelete = onDelete, emptyHint = null)
    }
}

/**
 * Tab 1: the last scans, on their own screen.
 *
 * The device report says "in the last-scan tab there is nothing", and it was
 * right: the tab did not render anything. This is that tab — the same records
 * the home screen lists, with the count in the title bar and an empty state that
 * explains what to do rather than a blank page.
 */
@Composable
private fun RecentScansTab(records: List<Record>, onOpen: (Long) -> Unit) {
    if (records.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    Icons.Default.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(48.dp)
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    "هنوز اسکنی ذخیره نشده است",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "هر فرمی که تأیید کنید اینجا با تاریخ، تعداد ردیف و تعداد تاریخ‌های خوانده‌شده فهرست می‌شود.",
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(records, key = { it.id }) { rec ->
            RecordCard(rec = rec, onClick = { onOpen(rec.id) }, onDelete = {})
        }
    }
}

/** Tab 2: what the app wants to tell the operator, in one place. */
@Composable
private fun NotificationsTab(
    progress: AppViewModel.Progress?,
    sessionCount: Int,
    onDismiss: () -> Unit,
    onOpenLast: () -> Unit
) {
    val items = ArrayList<Pair<String, String>>(3)
    if (progress?.error != null) items.add("خطای آخرین پردازش" to progress.error!!)
    if (progress != null && !progress.finished) items.add("در حال پردازش" to progress.stage)
    if (sessionCount > 0) {
        items.add(
            "صفحه‌های تأییدشده" to
                "${PersianText.toPersianDigits(sessionCount.toString())} صفحه در نشست جاری آمادهٔ PDF است."
        )
    }
    if (items.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text(
                "اعلانی نیست.\nخطاها و وضعیت پردازش اینجا نشان داده می‌شوند.",
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for ((title, body) in items) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(FormOcrRadius.chip))
                    .padding(14.dp)
            ) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(4.dp))
                Text(body, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (progress?.error != null) {
            TextButton(onClick = onDismiss) { Text("پاک کردن اعلان") }
        }
        TextButton(onClick = onOpenLast) { Text("باز کردن آخرین اسکن") }
    }
}

/**
 * The list of records, shared by the home and recent tabs.
 *
 * @param emptyHint null hides the empty state entirely (the home tab has the
 *   hero card above it and does not need a second "nothing here" message)
 */
@Composable
private fun RecordList(
    list: List<Record>,
    onOpen: (Long) -> Unit,
    onDelete: (Record) -> Unit,
    emptyHint: String?
) {
    if (list.isEmpty()) {
        if (emptyHint == null) return
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                emptyHint,
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(list, key = { it.id }) { rec ->
            RecordCard(rec = rec, onClick = { onOpen(rec.id) }, onDelete = { onDelete(rec) })
        }
    }
}

/**
 * The big teal call-to-action at the top of the list: the one verb this app
 * exists for.  Camera on the right (primary), gallery on the left (secondary),
 * CamScanner-style.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HeroScanCard(onCamera: () -> Unit, onImport: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // The one action the app exists for, at full contrast.  A flat fill
        // read as just another card; a gradient makes it the obvious target on
        // a screen that also carries two import routes and a record list.
        Card(
            onClick = onCamera,
            shape = RoundedCornerShape(30.dp),
            colors = CardDefaults.cardColors(containerColor = Color.Transparent),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.linearGradient(
                            listOf(FormOcrColors.heroTop, FormOcrColors.heroBottom)
                        )
                    )
                    .padding(horizontal = 20.dp, vertical = 22.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(54.dp).background(Color(0x26FFFFFF), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.CameraAlt,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(28.dp)
                    )
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("اسکن فرم جدید", style = MaterialTheme.typography.titleLarge, color = Color.White)
                    Text(
                        "دوربین را باز کنید و فرم را اسکن کنید",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.78f)
                    )
                }
                Spacer(Modifier.width(10.dp))
                // The lime pill is the one call to action on this screen, and it
                // is the only place the accent leaves the teal family.
                PillButton(
                    text = "شروع",
                    onClick = onCamera,
                    container = FormOcrColors.lime,
                    contentColor = FormOcrColors.limeInk,
                    icon = Icons.Default.CameraAlt,
                    height = 44.dp
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            ImportAction("ورود از گالری", "انتخاب تصویر", Icons.Default.PhotoLibrary, onImport, Modifier.weight(1f))
            ImportAction("ورود فایل PDF", "انتخاب فایل", Icons.Default.PictureAsPdf, onImport, Modifier.weight(1f))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImportAction(title: String, subtitle: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Card(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(FormOcrRadius.cardSmall),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(26.dp))
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun RecordCard(rec: Record, onClick: () -> Unit, onDelete: () -> Unit) {
    val ctx = LocalContext.current
    // Thumbnail decoded off the main thread; the page photo can be several MB.
    val thumb by produceState<Bitmap?>(initialValue = null, rec.id) {
        value = withContext(Dispatchers.IO) {
            val path = rec.imagePath ?: return@withContext null
            val file = java.io.File(java.io.File(ctx.filesDir, "pages"), path)
            if (!file.isFile) return@withContext null
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= 220 && bounds.outHeight / (sample * 2) >= 300) sample *= 2
                BitmapFactory.decodeFile(
                    file.absolutePath,
                    BitmapFactory.Options().apply { inSampleSize = sample }
                )
            }.getOrNull()
        }
    }
    val uncertainCount = remember(rec.engineNotes) {
        rec.engineNotes?.let { Regex("نامطمئن:\\s*(\\d+)").find(it)?.groupValues?.get(1)?.toIntOrNull() } ?: 0
    }
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(FormOcrRadius.card),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .width(72.dp)
                    .height(96.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                val bmp = thumb
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        Icons.Default.PhotoLibrary, contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    rec.pageLabel ?: "فرم بدون شماره",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "ماه ${PersianText.toPersianDigits(rec.monthKey ?: "—")} • " +
                        "${PersianText.toPersianDigits(rec.rowCount.toString())} ردیف • " +
                        fmt(rec.capturedAt),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!rec.engineNotes.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        rec.engineNotes!!,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2
                    )
                }
                if (uncertainCount > 0) {
                    Spacer(Modifier.height(8.dp))
                    StatusChip(
                        text = "$uncertainCount خانهٔ نامطمئن",
                        container = ReviewColors.uncertainBg,
                        contentColor = ReviewColors.uncertain
                    )
                }
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Default.Delete, contentDescription = "حذف",
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun ProcessingBanner(p: AppViewModel.Progress) {
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        shape = RoundedCornerShape(FormOcrRadius.cardSmall),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Text(p.stage, style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun ErrorBanner(message: String, onDismiss: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        shape = RoundedCornerShape(FormOcrRadius.cardSmall),
        colors = CardDefaults.cardColors(containerColor = ReviewColors.uncertainBg),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(Modifier.padding(14.dp)) {
            Text("پردازش انجام نشد", style = MaterialTheme.typography.titleMedium, color = ReviewColors.uncertain)
            Spacer(Modifier.height(4.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(6.dp))
            AssistChip(
                onClick = onDismiss,
                label = { Text("بستن") },
                colors = AssistChipDefaults.assistChipColors()
            )
        }
    }
}

private fun fmt(millis: Long): String =
    SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US).format(Date(millis))

/**
 * Bottom navigation from the approved `design/home.png`: خانه / آخرین اسکن‌ها /
 * اعلان‌ها / حساب کاربری. The two functional destinations (home, account) are
 * wired; recent-scroll and notifications scroll the list or are no-ops until
 * those screens exist — the bar itself is what the design approved.
 */
@Composable
private fun AppBottomBar(
    selected: Int,
    onSelect: (Int) -> Unit
) {
    // A floating pill instead of a full-width bar: the record list scrolls
    // underneath it, so the bar has to read as a separate object.
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 22.dp, vertical = 8.dp),
        shape = RoundedCornerShape(FormOcrRadius.nav),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 10.dp
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(FormOcrSpacing.navHeight)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            NavPillItem(Icons.Default.Home, "خانه", selected == 0, { onSelect(0) }, Modifier.weight(1f))
            NavPillItem(Icons.Default.History, "اسکن‌ها", selected == 1, { onSelect(1) }, Modifier.weight(1f))
            NavPillItem(Icons.Default.Notifications, "اعلان‌ها", selected == 2, { onSelect(2) }, Modifier.weight(1f))
            NavPillItem(Icons.Default.AccountCircle, "حساب", false, { onSelect(3) }, Modifier.weight(1f))
        }
    }
}

@Composable
private fun NavPillItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = MaterialTheme.colorScheme.primary
    val idle = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(FormOcrRadius.cardSmall))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            Modifier
                .width(56.dp)
                .height(30.dp)
                .clip(RoundedCornerShape(15.dp))
                .background(if (selected) accent else Color.Transparent),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                icon,
                contentDescription = label,
                tint = if (selected) MaterialTheme.colorScheme.onPrimary else idle,
                modifier = Modifier.size(20.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) accent else idle,
            maxLines = 1
        )
    }
}
