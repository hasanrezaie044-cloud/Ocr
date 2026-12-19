// ScratchPad and TopAppBar in Material3 are still marked experimental; the
// opt-in is file-wide because three screens use them and a per-function
// annotation kept being forgotten.
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package ir.atieh.formocr.ui

import ir.atieh.formocr.ui.theme.FormOcrRadius
import ir.atieh.formocr.ui.theme.OverlayColors
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Image
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ir.atieh.formocr.data.TrainingSampleEntity
import ir.atieh.formocr.pipeline.Gray
import ir.atieh.formocr.pipeline.PersianText
import ir.atieh.formocr.pipeline.training.DatasetBuilder
import ir.atieh.formocr.pipeline.training.ModelCategory
import ir.atieh.formocr.pipeline.training.ModelStatus
import ir.atieh.formocr.pipeline.training.SampleCategory
import ir.atieh.formocr.pipeline.training.SplitName
import ir.atieh.formocr.ui.theme.ReviewColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun fa(s: Any): String = PersianText.toPersianDigits(s.toString())

private fun day(ms: Long): String =
    SimpleDateFormat("yyyy/MM/dd", Locale.US).format(Date(ms))

// ===========================================================================
// Training centre
// ===========================================================================

/**
 * The OCR Training Centre.
 *
 * It is a *collection* tool, and it says so on the screen: samples become
 * training data only after verification, a dataset is only buildable when the
 * verified counts are high enough, and the model that comes back from a training
 * run starts in trial mode.  Nothing here pretends that saving a picture teaches
 * the app anything.
 */
@Composable
fun TrainingCenterScreen(
    vm: TrainingViewModel,
    appVersion: String,
    onBack: () -> Unit,
    onNewSample: () -> Unit,
    onModels: () -> Unit,
    onLayoutEditor: () -> Unit = {},
    onCellWorkspace: () -> Unit = {},
    onFreeRegions: () -> Unit = {},
    onHistorySample: () -> Unit = {},
    onHome: () -> Unit = onBack,
    onScans: () -> Unit = onBack,
    onSettings: () -> Unit = onBack
) {
    val samples by vm.samples.collectAsStateWithLifecycle()
    val counts by vm.counts.collectAsStateWithLifecycle()
    val search by vm.search.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val dataset by vm.dataset.collectAsStateWithLifecycle()
    val busy by vm.editorBusy.collectAsStateWithLifecycle()

    var editing by remember { mutableStateOf<TrainingSampleEntity?>(null) }
    var lastExport by remember { mutableStateOf<String?>(null) }

    val zipPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? -> uri?.let { vm.exportDataset(it, appVersion) { msg -> lastExport = msg } } }

    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = {
                    Column {
                        Text("مرکز آموزش OCR", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "جمع‌آوری دادهٔ تأییدشده — آموزش روی رایانه انجام می‌شود",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowForward, contentDescription = "بازگشت")
                    }
                },
                actions = {
                    IconButton(onClick = { vm.refresh() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "تازه‌سازی")
                    }
                }
            )
        }
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (busy) {
                Text(
                    "در حال کار…",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = ir.atieh.formocr.ui.theme.FormOcrSpacing.screen,
                    end = ir.atieh.formocr.ui.theme.FormOcrSpacing.screen,
                    top = 8.dp,
                    bottom = ir.atieh.formocr.ui.theme.navContentInset()
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    MessageCard(message ?: lastExport, onDismiss = { vm.dismissMessage(); lastExport = null })
                }
                item {
                    OutlinedButton(onClick = onHistorySample, modifier = Modifier.fillMaxWidth()) { Text("افزودن نمونه از تصویر") }
                    WorkspaceCard(
                        onCells = onCellWorkspace,
                        onFree = onFreeRegions
                    )
                }
                item { CountsCard(counts) }
                item { TrainingStages(dataset != null, counts) }
                item {
                    ActionGrid(
                        onNewSample = onNewSample,
                        onBuild = { vm.buildDataset() },
                        onExport = { zipPicker.launch("formocr-dataset-${System.currentTimeMillis()}.zip") },
                        onModels = onModels,
                        onLayoutEditor = onLayoutEditor,
                        canExport = dataset != null
                    )
                }
                item { DatasetImportCard(vm) }
                item { TrainingSyncCard(vm, appVersion) }
                dataset?.let { d ->
                    item { DatasetCard(d) }
                }
                item {
                    OutlinedTextField(
                        value = search,
                        onValueChange = { vm.setSearch(it) },
                        label = { Text("جست‌وجو در نمونه‌ها") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (samples.isEmpty()) {
                    item {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("هنوز نمونه‌ای ندارید", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "سریع‌ترین راه: یک فرم را اسکن کنید، خانه‌های اشتباه را در صفحهٔ بازبینی اصلاح کنید " +
                                        "و همان خانه را با یک دکمه به‌عنوان نمونه ذخیره کنید. " +
                                        "یا از دکمهٔ «نمونهٔ تازه» یک ناحیه از تصویر را انتخاب کنید.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                items(samples, key = { it.id }) { row ->
                    SampleCard(
                        row = row,
                        onToggleVerified = { vm.setVerified(row.id, it) },
                        onEdit = { editing = row },
                        onDelete = { vm.delete(row.id) }
                    )
                }
            }
        }
    }

    ir.atieh.formocr.ui.theme.AppNavBar(
        items = ir.atieh.formocr.ui.MainNavItems,
        selected = 2,
        onSelect = { i ->
            when (i) {
                0 -> onHome()
                1 -> onScans()
                3 -> onSettings()
            }
        },
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(
                horizontal = ir.atieh.formocr.ui.theme.FormOcrSpacing.screen,
                vertical = ir.atieh.formocr.ui.theme.FormOcrSpacing.navMargin
            )
    )
    }

    editing?.let { row ->
        EditSampleDialog(
            row = row,
            onDismiss = { editing = null },
            onSave = { text, verified ->
                vm.setText(row.id, text, verified)
                editing = null
            }
        )
    }
}

@Composable
private fun MessageCard(message: String?, onDismiss: () -> Unit) {
    if (message == null) return
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = onDismiss) { Text("باشه") }
        }
    }
}

@Composable
private fun CountsCard(counts: TrainingViewModel.Counts) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(fa(counts.verified), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(
                    "نمونهٔ تأییدشده از ${fa(counts.total)} نمونه",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatBox("تأییدشده", counts.verified, ReviewColors.confident, Modifier.weight(1f))
                StatBox("تأییدنشده", counts.unverified, ReviewColors.uncertain, Modifier.weight(1f))
            }
            Divider()
            Text("دسته‌ها", style = MaterialTheme.typography.labelMedium)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for (c in listOf(SampleCategory.TEXT, SampleCategory.DIGITS, SampleCategory.DATE)) {
                    AssistChip(
                        onClick = { },
                        label = { Text("${c.labelFa} ${fa(counts.byCategory[c] ?: 0)}", fontSize = 11.sp) }
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (c in listOf(SampleCategory.AMOUNT, SampleCategory.CODE, SampleCategory.TABLE)) {
                    AssistChip(
                        onClick = { },
                        label = { Text("${c.labelFa} ${fa(counts.byCategory[c] ?: 0)}", fontSize = 11.sp) }
                    )
                }
            }
        }
    }
}

@Composable
private fun StatBox(label: String, value: Int, color: Color, modifier: Modifier = Modifier) {
    Surface(color = color.copy(alpha = 0.14f), shape = RoundedCornerShape(18.dp), modifier = modifier) {
        Column(Modifier.padding(12.dp)) {
            Text(fa(value), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = color)
            Text(label, style = MaterialTheme.typography.labelSmall, color = color)
        }
    }
}

/**
 * The four stages, named separately on purpose.
 *
 * «ساخت مجموعه» and «آموزش» used to sit next to each other with no explanation,
 * which invited the reading that the button trained something. It does not: the
 * phone collects and audits data, the training run happens on a computer, and the
 * result comes back as an ONNX file that must pass the inspector before it is
 * even listed. The strip says exactly that, and each stage shows whether the
 * current state satisfies it.
 */
@Composable
private fun TrainingStages(datasetBuilt: Boolean, counts: TrainingViewModel.Counts) {
    val verified = counts.verified
    val stages = listOf(
        Triple("۱ دادهٔ آموزشی", "$verified نمونهٔ تأییدشده", verified > 0),
        Triple("۲ ساخت مجموعه", if (datasetBuilt) "آماده روی دیسک" else "ساخته نشده", datasetBuilt),
        Triple("۳ آموزش", "روی رایانه (tools/training)", false),
        Triple("۴ نصب و ارزیابی", "فایل ONNX از حافظه", false)
    )
    Surface(
        shape = RoundedCornerShape(ir.atieh.formocr.ui.theme.FormOcrRadius.cardSmall),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, ir.atieh.formocr.ui.theme.FormOcrColors.hairline)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("مسیر چهارمرحله‌ای", style = MaterialTheme.typography.titleSmall)
            stages.forEach { (name, detail, done) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (done) Icons.Default.CheckCircle else Icons.Default.Info,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = if (done) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        name,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.width(104.dp),
                        maxLines = 1
                    )
                    Text(
                        detail,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Text(
                "این گوشی هیچ آموزشی اجرا نمی‌کند و نوار پیشرفتی هم نشان نمی‌دهد؛ " +
                    "شمارش نمونه‌ها و سنجه‌ها واقعی است و مدل تازه فقط پس از نصبِ سنجیده‌شده فعال می‌شود.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ActionGrid(
    onNewSample: () -> Unit,
    onBuild: () -> Unit,
    onExport: () -> Unit,
    onModels: () -> Unit,
    onLayoutEditor: () -> Unit,
    canExport: Boolean
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // The first button is the flow the user actually asked for: scan a form,
        // have the table proposed for you, then tap cells and write the correct
        // text.  The free-region editor still exists for a crop that has no
        // table in it, but it is no longer the way in.
        Button(
            onClick = onLayoutEditor,
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = RoundedCornerShape(18.dp)
        ) {
            Icon(Icons.Default.Edit, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("۱ برگه را اسکن کن، خانه‌ها را برچسب بزن")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = onBuild,
                modifier = Modifier.weight(1f).height(46.dp),
                shape = RoundedCornerShape(18.dp)
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("۲ ساخت مجموعه", fontSize = 13.sp)
            }
            OutlinedButton(
                onClick = onExport,
                enabled = canExport,
                modifier = Modifier.weight(1f).height(46.dp),
                shape = RoundedCornerShape(18.dp)
            ) {
                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("۴ برون‌بری زیپ", fontSize = 13.sp)
            }
        }
        OutlinedButton(
            onClick = onNewSample,
            modifier = Modifier.fillMaxWidth().height(46.dp),
            shape = RoundedCornerShape(18.dp)
        ) {
            Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("۳ ناحیهٔ آزاد از تصویر (بدون جدول‌بندی)", fontSize = 13.sp)
        }
        OutlinedButton(
            onClick = onModels,
            modifier = Modifier.fillMaxWidth().height(46.dp),
            shape = RoundedCornerShape(18.dp)
        ) {
            Icon(Icons.Default.School, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("نصب و مدیریت مدل", fontSize = 13.sp)
        }
    }
}

@Composable
private fun DatasetCard(d: DatasetBuilder.Result) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("مجموعهٔ ساخته‌شده", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SplitBox("آموزش", d.count(SplitName.TRAIN), Modifier.weight(1f))
                SplitBox("اعتبارسنجی", d.count(SplitName.VALIDATION), Modifier.weight(1f))
                SplitBox("آزمون", d.count(SplitName.TEST), Modifier.weight(1f))
            }
            Text(
                "برگه‌ها: ${fa(d.groups)} • تکراری: ${fa(d.duplicates.size)} • ردشده: ${fa(d.rejected.size)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!d.ready) {
                Text(
                    "هیچ نمونهٔ تأییدشده‌ای نیست. یک برگه بارگذاری کنید یا یک خانه را ثبت کنید.",
                    style = MaterialTheme.typography.labelSmall,
                    color = ReviewColors.uncertain
                )
            } else {
                // Counts are always shown, and the recommendation is labelled as
                // a recommendation — it no longer blocks collection or runs.
                Text(
                    "نمونه‌ها: " + d.readiness.joinToString("، ") {
                        "${it.category.labelFa} ${fa(it.count)}" +
                            (if (!it.ok) " (پیشنهاد ${fa(it.needed)})" else "")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            for (w in d.warnings) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = ReviewColors.uncertain, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(w, style = MaterialTheme.typography.labelSmall, color = ReviewColors.uncertain)
                }
            }
            if (d.rejected.isNotEmpty()) {
                Text(
                    "نمونه‌های ردشده: " + d.rejected.take(4)
                        .joinToString("، ") { "#${fa(it.id)} ${it.reason}" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun SplitBox(label: String, value: Int, modifier: Modifier = Modifier) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(18.dp), modifier = modifier) {
        Column(Modifier.padding(10.dp)) {
            Text(fa(value), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun SampleCard(
    row: TrainingSampleEntity,
    onToggleVerified: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val category = SampleCategory.of(row.category)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AssistChip(onClick = onEdit, label = { Text(category.labelFa, fontSize = 11.sp) })
                Spacer(Modifier.width(8.dp))
                Text(
                    row.groupId,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Text(day(row.createdAt), style = MaterialTheme.typography.labelSmall)
            }
            Text(row.text, style = MaterialTheme.typography.bodyLarge, maxLines = 3)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("تأییدشده", style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.width(6.dp))
                Switch(checked = row.verified, onCheckedChange = onToggleVerified)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onEdit, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.Edit, contentDescription = "ویرایش", modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.Delete, contentDescription = "حذف", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun EditSampleDialog(
    row: TrainingSampleEntity,
    onDismiss: () -> Unit,
    onSave: (String, Boolean) -> Unit
) {
    var text by remember { mutableStateOf(row.text) }
    var verified by remember { mutableStateOf(row.verified) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("اصلاح متن نمونه #${fa(row.id)}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    SampleCategory.of(row.category).labelFa + " • " + row.groupId,
                    style = MaterialTheme.typography.labelSmall
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("متن صحیح") },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("تأییدشده", style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = verified, onCheckedChange = { verified = it })
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(text, verified) }) { Text("ذخیره") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("انصراف") } }
    )
}

// ===========================================================================
// Sample editor
// ===========================================================================

/**
 * Picks a region out of a picture, asks the shipped engine what it reads, and
 * stores the pair (crop, corrected transcript).
 *
 * The reading is always shown *next to* the image and always editable: the app
 * never stores its own output as ground truth.
 */
@Composable
fun SampleEditorScreen(vm: TrainingViewModel, onBack: () -> Unit) {
    val image by vm.editorImage.collectAsStateWithLifecycle()
    val text by vm.editorText.collectAsStateWithLifecycle()
    val category by vm.editorCategory.collectAsStateWithLifecycle()
    val busy by vm.editorBusy.collectAsStateWithLifecycle()
    val rect by vm.editorRect.collectAsStateWithLifecycle()
    val engine by vm.editorEngine.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? -> uri?.let { vm.loadEditor(it) } }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = { Text("نمونهٔ تازه", style = MaterialTheme.typography.titleMedium) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowForward, contentDescription = "بازگشت")
                    }
                }
            )
        }
    ) { pad ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(pad)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MessageCard(message, onDismiss = { vm.dismissMessage() })

            if (image == null) {
                Button(
                    onClick = { picker.launch("image/*") },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Icon(Icons.Default.PhotoLibrary, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("انتخاب تصویر")
                }
                Text(
                    "بعد از انتخاب تصویر، با کشیدن انگشت یک ناحیه (یک خط متن یا یک خانه) را انتخاب کنید.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                RegionPicker(
                    image = image!!,
                    committed = rect,
                    onCommit = { l, t, r, b -> vm.setRect(l, t, r, b) }
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { picker.launch("image/*") },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(18.dp)
                    ) { Text("تصویر دیگر", fontSize = 12.sp) }
                    Button(
                        onClick = { vm.recognizeSelection() },
                        enabled = rect != null && !busy,
                        modifier = Modifier.weight(1.4f),
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("خواندن با موتور", fontSize = 12.sp)
                    }
                }
                Text(
                    if (rect == null) "ناحیه‌ای انتخاب نشده" else
                        "ناحیه: ${fa(rect!![2] - rect!![0])}×${fa(rect!![3] - rect!![1])} پیکسل" +
                            (engine?.let { " • موتور: $it" } ?: ""),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Text("دسته", style = MaterialTheme.typography.labelMedium)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (c in listOf(SampleCategory.TEXT, SampleCategory.DIGITS, SampleCategory.DATE)) {
                        FilterChip(
                            selected = category == c,
                            onClick = { vm.setCategory(c) },
                            label = { Text(c.labelFa, fontSize = 11.sp) }
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (c in listOf(SampleCategory.AMOUNT, SampleCategory.CODE, SampleCategory.TABLE)) {
                        FilterChip(
                            selected = category == c,
                            onClick = { vm.setCategory(c) },
                            label = { Text(c.labelFa, fontSize = 11.sp) }
                        )
                    }
                }

                OutlinedTextField(
                    value = text,
                    onValueChange = { vm.setEditorText(it) },
                    label = { Text("متن صحیح (زمینهٔ حقیقت)") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2
                )
                Text(
                    "چیزی که موتور خوانده فقط پیشنهاد است؛ متن نهایی همان است که شما تأیید می‌کنید.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = { vm.saveSelection(verified = true) },
                    enabled = rect != null && text.isNotBlank() && !busy,
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Icon(Icons.Default.Check, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("ذخیره به‌عنوان نمونهٔ تأییدشده")
                }
            }
        }
    }
}

/**
 * Drag a rectangle over the picture and return it in **image pixels**.
 *
 * The scale between the drawn size and the source is computed from the box the
 * image actually occupies (aspect-fit), because a rect stored in screen pixels
 * would crop the wrong part of the page on any other screen size.
 */
@Composable
private fun RegionPicker(
    image: Gray,
    committed: IntArray?,
    onCommit: (Int, Int, Int, Int) -> Unit
) {
    var box by remember { mutableStateOf(IntSize.Zero) }
    var startPoint by remember { mutableStateOf<Offset?>(null) }
    var endPoint by remember { mutableStateOf<Offset?>(null) }

    val bitmap = remember(image) { image.previewBitmap(1400) }

    fun toImage(p: Offset): Offset {
        if (box.width == 0 || box.height == 0) return Offset.Zero
        val scale = minOf(box.width.toFloat() / image.w, box.height.toFloat() / image.h)
        val dispW = image.w * scale
        val dispH = image.h * scale
        val offX = (box.width - dispW) / 2f
        val offY = (box.height - dispH) / 2f
        val ix = ((p.x - offX) / scale).coerceIn(0f, image.w.toFloat())
        val iy = ((p.y - offY) / scale).coerceIn(0f, image.h.toFloat())
        return Offset(ix, iy)
    }

    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(image.w.toFloat() / image.h.toFloat())
            .background(OverlayColors.panel, RoundedCornerShape(FormOcrRadius.chip))
            .onSizeChanged { box = it }
            .pointerInput(image) {
                detectDragGestures(
                    onDragStart = { p ->
                        startPoint = p
                        endPoint = p
                    },
                    onDrag = { change, _ -> endPoint = change.position },
                    onDragEnd = {
                        val a = startPoint
                        val b = endPoint
                        startPoint = null
                        endPoint = null
                        if (a != null && b != null) {
                            val ia = toImage(a)
                            val ib = toImage(b)
                            val l = minOf(ia.x, ib.x).toInt()
                            val t = minOf(ia.y, ib.y).toInt()
                            val r = maxOf(ia.x, ib.x).toInt()
                            val bt = maxOf(ia.y, ib.y).toInt()
                            if (r - l >= 8 && bt - t >= 8) onCommit(l, t, r, bt)
                        }
                    }
                )
            }
    ) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
        )
        Canvas(Modifier.fillMaxSize()) {
            val scale = minOf(size.width / image.w, size.height / image.h)
            val offX = (size.width - image.w * scale) / 2f
            val offY = (size.height - image.h * scale) / 2f
            val a = startPoint
            val b = endPoint
            if (a != null && b != null) {
                drawRect(
                    color = OverlayColors.detecting,
                    topLeft = Offset(minOf(a.x, b.x), minOf(a.y, b.y)),
                    size = Size(kotlin.math.abs(b.x - a.x), kotlin.math.abs(b.y - a.y)),
                    style = Stroke(width = 3f)
                )
            }
            committed?.let { r ->
                drawRect(
                    color = OverlayColors.caution,
                    topLeft = Offset(offX + r[0] * scale, offY + r[1] * scale),
                    size = Size((r[2] - r[0]) * scale, (r[3] - r[1]) * scale),
                    style = Stroke(width = 3f)
                )
            }
        }
        Text(
            "برای انتخاب ناحیه، انگشت را روی تصویر بکشید",
            style = MaterialTheme.typography.labelSmall,
            color = Color(0xCCFFFFFF),
            modifier = Modifier.align(Alignment.TopCenter).padding(6.dp)
        )
    }
}

// ===========================================================================
// Dataset lane and model delivery
// ===========================================================================

/**
 * «بررسی بستهٔ مجموعه» — the dataset lane.
 *
 * A dataset zip arrives from another phone, a backup or a colleague, and it is
 * checked here: manifest, images, labels, categories, splits, per-model counts,
 * and whether anything would leak from training into the test set.  Nothing is
 * installed and nothing is copied into the app; the report is the whole product
 * of this button, which is why the button does not say «وارد کردن».
 */
/**
 * The entry to the visual workspace.
 *
 * The two buttons are the two modes, and the free-region one carries the exact
 * label the request asked for — «سه ناحیه آزاد از تصویر (بدون جدول‌بندی)» — because
 * that sentence is the promise: no template, no row/column counts, three regions.
 */
@Composable
private fun WorkspaceCard(onCells: () -> Unit, onFree: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Edit, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.size(8.dp))
                Text("کارگاه تصویری", style = MaterialTheme.typography.titleSmall)
            }
            Text(
                "یک تصویر دلخواه باز کنید؛ جدول خودکار پیدا می‌شود و روی هر خانه که بزنید همان " +
                    "خانه با موتور OCR همین برنامه خوانده می‌شود. غلط را اصلاح کنید تا نمونهٔ " +
                    "آموزش ساخته شود.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                onClick = onCells,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(16.dp)
            ) { Text("خانه‌های جدول (تشخیص خودکار)", maxLines = 1) }
            OutlinedButton(
                onClick = onFree,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(16.dp)
            ) { Text("سه ناحیه آزاد از تصویر (بدون جدول‌بندی)", maxLines = 2) }
        }
    }
}

/**
 * A dataset zip arriving from another phone, a backup or a colleague, checked
 * here: manifest, images, labels, categories, splits, per-model counts, and
 * whether anything would leak from training into the test set. Nothing is
 * installed and nothing is copied; the report is the whole product of this
 * button, which is why the button does not say «وارد کردن».
 */
@Composable
private fun DatasetImportCard(vm: TrainingViewModel) {
    val report by vm.datasetReport.collectAsStateWithLifecycle()
    val busy by vm.editorBusy.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri?.let { vm.inspectDataset(it) }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("مجموعهٔ آموزش (بستهٔ زیپ)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                "این مسیر فقط مجموعه را می‌خواند و بررسی می‌کند: manifest، فایل‌های تصویر، متن‌ها، " +
                    "دسته‌ها و بخش‌های آموزش/اعتبارسنجی/آزمون. هیچ مدلی اینجا نصب نمی‌شود و هیچ " +
                    "چیزی بیرون از گوشی نمی‌رود.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(
                onClick = { picker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(Icons.Default.Info, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("بررسی بستهٔ مجموعه", maxLines = 1)
            }
            report?.let { r ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(r.summaryFa(), style = MaterialTheme.typography.labelMedium)
                    Text(
                        "هدف: ${r.target} · برگه: ${TrainingViewModel.fa(r.groups)} · دسته‌ها: " +
                            r.categories.entries.joinToString("، ") { "${it.key}=${TrainingViewModel.fa(it.value)}" },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (r.trainable) {
                        Text(
                            "برای آموزش پذیرفتنی است" + (if (r.small) " (کوچک)" else ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    r.problems.forEach {
                        Text("• $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    }
                    r.warnings.forEach {
                        Text("• $it", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/**
 * «بارگذاری و آموزش خودکار» — the lane that replaces shipping an APK for every
 * model.
 *
 * The samples stay on the phone until GitHub has definitely received the zip; the
 * workflow then trains, evaluates against the production model, verifies the ONNX
 * with ONNX Runtime and publishes the result, which arrives back through
 * [ModelUpdateCard] without any new APK.
 */
@Composable
private fun TrainingSyncCard(vm: TrainingViewModel, appVersion: String) {
    val steps by vm.uploadSteps.collectAsStateWithLifecycle()
    val upload by vm.upload.collectAsStateWithLifecycle()
    val busy by vm.editorBusy.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var readiness by remember { mutableStateOf(false to "در حال خواندن تنظیمات…") }
    LaunchedEffect(upload) { readiness = vm.uploadReadiness() }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("آموزش خودکار (GitHub Actions)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                "مجموعهٔ تأییدشده به مخزن GitHub فرستاده می‌شود؛ آنجا آموزش، ارزیابی و بسته‌بندی " +
                    "انجام می‌شود و مدل تأییدشده بدون نصب APK تازه به گوشی می‌آید. " +
                    "نمونه‌ها تا تأیید بارگذاری روی گوشی می‌مانند.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                readiness.second,
                style = MaterialTheme.typography.labelSmall,
                color = if (readiness.first) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                onClick = { vm.uploadDataset(appVersion) },
                enabled = readiness.first && !busy,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (busy) "در حال بارگذاری…" else "بارگذاری مجموعه و شروع آموزش", maxLines = 1)
            }
            OutlinedButton(
                onClick = { vm.refreshUploadState() },
                modifier = Modifier.fillMaxWidth().height(44.dp),
                shape = RoundedCornerShape(16.dp)
            ) { Text("تازه‌سازی وضعیت بارگذاری", maxLines = 1) }
            upload?.let {
                Text(it.describeFa(), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (steps.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    steps.forEach { st ->
                        Text("• ${st.name}: ${st.detail}", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            Text(
                "تنظیمات مخزن و توکن: تنظیمات ← همگام‌سازی آموزش" +
                    if (readiness.first) "" else " (اکنون: ${context.applicationContext.packageName})",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * «به‌روزرسانی مدل» — the delivery half of the loop.
 *
 * Check → download → SHA-256 → ONNX Runtime trial run → install as trial →
 * promotion gate.  A model that fails any step never replaces the one that is
 * running, and the previous model stays available as the rollback.
 */
@Composable
private fun ModelUpdateCard(vm: TrainingViewModel) {
    val state by vm.update.collectAsStateWithLifecycle()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("به‌روزرسانی مدل OCR", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                "مدل تازه با نصب APK نمی‌آید: از GitHub دانلود می‌شود، اثر انگشت SHA-256 آن بررسی " +
                    "می‌شود، با ONNX Runtime روی همین گوشی اجرا می‌شود و تنها اگر از دروازهٔ ارتقا " +
                    "بگذرد فعال می‌شود؛ در غیر این صورت نسخهٔ فعلی سر جایش می‌ماند.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            when (val s = state) {
                is TrainingViewModel.UpdateState.Checking -> Text(s.message, style = MaterialTheme.typography.labelMedium)
                is TrainingViewModel.UpdateState.Available -> {
                    Text(s.messageFa, style = MaterialTheme.typography.labelMedium)
                    Text(
                        "نصب‌شده: ${s.installed ?: "—"} · منتشرشده: ${s.entry.version}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = { vm.installLatestModel() },
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) { Text("دانلود، بررسی و نصب", maxLines = 1) }
                }
                is TrainingViewModel.UpdateState.UpToDate ->
                    Text(s.messageFa, style = MaterialTheme.typography.labelMedium)
                is TrainingViewModel.UpdateState.Working -> {
                    Text("در حال کار…", style = MaterialTheme.typography.labelMedium)
                    s.steps.takeLast(6).forEach {
                        Text("• ${it.name}: ${it.detail}", style = MaterialTheme.typography.labelSmall)
                    }
                }
                is TrainingViewModel.UpdateState.Done -> {
                    Text(s.messageFa, style = MaterialTheme.typography.labelMedium,
                        color = if (s.promoted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    s.reasons.forEach {
                        Text("• $it", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                is TrainingViewModel.UpdateState.Failed -> {
                    Text(s.messageFa, style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error)
                }
                TrainingViewModel.UpdateState.Idle -> {}
            }
            OutlinedButton(
                onClick = { vm.checkModelUpdate() },
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(16.dp)
            ) { Text("بررسی به‌روزرسانی", maxLines = 1) }
        }
    }
}

// ===========================================================================
// Model manager
// ===========================================================================

/**
 * Model management: what is running, what is on trial, and how to go back.
 *
 * Every number shown here was written by the training run's evaluation.  A card
 * with no metrics is shown as «ارزیابی‌نشده» and the gate refuses it — an
 * unmeasured model is not a candidate.
 */
@Composable
fun ModelManagerScreen(vm: TrainingViewModel, onBack: () -> Unit) {
    val registry by vm.registry.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    var confirmRollback by remember { mutableStateOf(false) }

    // Two pickers, because a model is two files: the graph, and (for text) the
    // character table it was trained against. The graph is held until the user
    // either attaches the charset or explicitly installs without one.
    var pendingOnnx by remember { mutableStateOf<Uri?>(null) }
    var pendingName by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf<ir.atieh.formocr.pipeline.training.ModelCard?>(null) }
    val importReport by vm.importReport.collectAsStateWithLifecycle()
    val importer = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            pendingOnnx = uri
            pendingName = uri.lastPathSegment?.substringAfterLast('/')
        }
    }
    val charsetPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        val onnx = pendingOnnx
        if (uri != null && onnx != null) {
            vm.importModel(onnx, charsetUri = uri)
            pendingOnnx = null
            pendingName = null
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = { Text("مدیریت مدل‌ها", style = MaterialTheme.typography.titleMedium) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowForward, contentDescription = "بازگشت")
                    }
                }
            )
        }
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad).navigationBarsPadding(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { MessageCard(message, onDismiss = { vm.dismissMessage() }) }
            item { ModelUpdateCard(vm) }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("مدل‌ها", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(
                            "فایل ONNX را از حافظهٔ گوشی نصب کنید — به همراه فایل نویسه‌ها (charset) یا " +
                                "در یک بستهٔ zip. پیش از نصب، ساختار گراف خوانده می‌شود، ورودی/خروجی با " +
                                "قرارداد خواننده سنجیده می‌شود و مدل یک‌بار واقعاً اجرا می‌شود؛ اگر هر کدام " +
                                "رد شود، نصب انجام نمی‌شود.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (pendingOnnx != null) {
                            Card(
                                colors = androidx.compose.material3.CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer
                                )
                            ) {
                                Column(Modifier.padding(12.dp)) {
                                    Text(
                                        "فایل انتخاب‌شده: ${pendingName ?: "—"}",
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                    Text(
                                        "برای مدل متن، فایل نویسه‌ها لازم است؛ بدون آن تعداد کلاس‌ها " +
                                            "قابل بررسی نیست.",
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = { charsetPicker.launch(arrayOf("text/plain", "*/*")) },
                                            modifier = Modifier.fillMaxWidth().height(48.dp),
                                            shape = RoundedCornerShape(16.dp)
                                        ) { Text("انتخاب نویسه‌ها و نصب", maxLines = 1) }
                                        OutlinedButton(
                                            onClick = {
                                                vm.importModel(pendingOnnx!!)
                                                pendingOnnx = null
                                                pendingName = null
                                            },
                                            modifier = Modifier.fillMaxWidth().height(46.dp),
                                            shape = RoundedCornerShape(16.dp)
                                        ) { Text("نصب بدون نویسه‌ها", maxLines = 1) }
                                        OutlinedButton(
                                            onClick = { pendingOnnx = null; pendingName = null },
                                            modifier = Modifier.fillMaxWidth().height(44.dp),
                                            shape = RoundedCornerShape(16.dp)
                                        ) { Text("انصراف", maxLines = 1) }
                                    }
                                }
                            }
                        }
                        if (importReport.steps.isNotEmpty()) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .background(
                                        MaterialTheme.colorScheme.surfaceVariant,
                                        RoundedCornerShape(14.dp)
                                    )
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                importReport.steps.forEach { (step, detail) ->
                                    Column(Modifier.fillMaxWidth()) {
                                        Text(
                                            step,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1
                                        )
                                        Text(
                                            detail,
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 4,
                                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                        Button(
                            onClick = {
                                importer.launch(
                                    arrayOf("application/octet-stream", "application/zip", "*/*")
                                )
                            },
                            modifier = Modifier.fillMaxWidth().height(50.dp),
                            shape = RoundedCornerShape(18.dp)
                        ) {
                            Icon(Icons.Default.Upload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("نصب مدل از حافظه", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { confirmRollback = true },
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            shape = RoundedCornerShape(18.dp)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("بازگشت به نسخهٔ قبل", maxLines = 1)
                        }
                    }
                }
            }
            if (registry.models.isEmpty()) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Text(
                            "هیچ مدل نصب‌شده‌ای نیست؛ برنامه از مدل‌های همراهِ خودش استفاده می‌کند " +
                                "(PaddleOCR برای متن و CRNN برای ارقام).",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            }
            for (category in ModelCategory.entries) {
                val cards = registry.history(category)
                if (cards.isEmpty()) continue
                item {
                    Text(
                        category.labelFa,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
                items(cards, key = { it.id }) { card ->
                    val gate = if (card.status == ModelStatus.TRIAL) vm.gateFor(card.id) else null
                    ModelCardView(
                        card = card,
                        gate = gate,
                        onPromote = { vm.promoteModel(card.id) },
                        onExperiment = { vm.activatePrivateDigits(card.id) },
                        onStopExperiment = { vm.stopPrivateDigits() },
                        onDelete = { confirmDelete = card }
                    )
                }
            }
        }
    }

    if (confirmRollback) {
        AlertDialog(
            onDismissRequest = { confirmRollback = false },
            title = { Text("بازگشت به نسخهٔ قبلی") },
            text = {
                Text(
                    "برای هر دسته، آخرین نسخهٔ بایگانی‌شده دوباره فعال می‌شود. " +
                        "این کار دادهٔ شما را تغییر نمی‌دهد."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.rollbackModel(ModelCategory.TEXT)
                    vm.rollbackModel(ModelCategory.DIGITS)
                    vm.rollbackModel(ModelCategory.LAYOUT)
                    confirmRollback = false
                }) { Text("بازگردان") }
            },
            dismissButton = { TextButton(onClick = { confirmRollback = false }) { Text("انصراف") } }
        )
    }

    confirmDelete?.let { card ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("حذف مدل «${card.name}»؟") },
            text = {
                Text(
                    "فایل مدل و فایل نویسه‌های آن از حافظهٔ داخلی پاک می‌شوند. " +
                        "مدلی که در حال استفاده است حذف نمی‌شود؛ اول باید نسخهٔ قبلی را فعال کنید."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.deleteModel(card.id)
                    confirmDelete = null
                }) { Text("حذف", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("انصراف") } }
        )
    }
}

@Composable
private fun ModelCardView(
    card: ir.atieh.formocr.pipeline.training.ModelCard,
    gate: ir.atieh.formocr.pipeline.training.PromotionGate.Decision?,
    onPromote: () -> Unit,
    onExperiment: () -> Unit,
    onStopExperiment: () -> Unit,
    onDelete: () -> Unit = {}
) {
    var confirmExperiment by remember(card.id) { mutableStateOf(false) }
    val privateDigits = ir.atieh.formocr.pipeline.training.PrivateDigitsExperiment.matches(card)
    if (confirmExperiment) {
        AlertDialog(
            onDismissRequest = { confirmExperiment = false },
            title = { Text("فعال‌سازی آزمایشی ارقام") },
            text = { Text("این مدل فقط روی ۱۰ نمونهٔ واقعی آزموده شده؛ ۸ مورد کاملاً صحیح بوده است. بهتر بودن نسبت به مدل فعلی برنامه اثبات نشده و خطای عددی ممکن است رخ دهد. مدل متن تغییر نمی‌کند. با «پایان آزمایش» می‌توانید به خوانندهٔ قبلی برگردید. ادامه می‌دهید؟") },
            confirmButton = { TextButton(onClick = { confirmExperiment = false; onExperiment() }) { Text("می‌پذیرم؛ فعال کن") } },
            dismissButton = { TextButton(onClick = { confirmExperiment = false }) { Text("انصراف") } }
        )
    }
    val statusColor = when (card.status) {
        ModelStatus.PRODUCTION -> ReviewColors.confident
        ModelStatus.TRIAL -> ReviewColors.uncertain
        ModelStatus.ARCHIVED -> MaterialTheme.colorScheme.outline
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(card.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Surface(color = statusColor.copy(alpha = 0.18f), shape = RoundedCornerShape(8.dp)) {
                    Text(
                        if (privateDigits && !ir.atieh.formocr.pipeline.training.PrivateDigitsExperiment.INPUT_CONTRACT_SUPPORTED) "ناسازگار" else card.status.labelFa,
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
            Text(
                "نسخه ${fa(card.version)} • ${day(card.trainedAt)} • ${fa(card.sampleCount)} نمونه",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            val cer = card.cer
            val wer = card.wer
            Text(
                if (cer == null) "ارزیابی‌نشده — بدون سنجه"
                else "CER ${fa("%.3f".format(cer))} • WER ${wer?.let { fa("%.3f".format(it)) } ?: "—"} • " +
                    "آزمون ${fa(card.testSamples)} نمونه",
                style = MaterialTheme.typography.bodySmall
            )
            card.metrics["dates_exact"]?.let {
                Text("دقت تاریخ ${fa("%.2f".format(it * 100))}٪", style = MaterialTheme.typography.labelSmall)
            }
            gate?.let { d ->
                Text(
                    if (d.promote) "قابل‌ارتقا: " + d.notesFa.joinToString(" ")
                    else "ارتقا مسدود: " + d.reasonsFa.joinToString(" "),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (d.promote) ReviewColors.confident else ReviewColors.uncertain
                )
            }
            if (privateDigits && !ir.atieh.formocr.pipeline.training.PrivateDigitsExperiment.INPUT_CONTRACT_SUPPORTED) {
                Text("این بستهٔ آزمایشی با ورودی برنامه ناسازگار است؛ استفاده از آن متوقف شده و خوانندهٔ داخلی استفاده می‌شود.", color = ReviewColors.uncertain)
            }
            if (privateDigits && ir.atieh.formocr.pipeline.training.PrivateDigitsExperiment.INPUT_CONTRACT_SUPPORTED && card.status == ModelStatus.TRIAL) {
                OutlinedButton(onClick = { confirmExperiment = true }) { Text("فعال‌سازی آزمایشی با ۱۰ نمونه") }
            }
            if (privateDigits && card.status == ModelStatus.PRODUCTION) {
                Text("برای پاک‌کردن انتخاب آزمایشی و بازگشت از دکمهٔ زیر استفاده کنید.", color = ReviewColors.uncertain)
                OutlinedButton(onClick = onStopExperiment) { Text("پایان آزمایش و بازگشت") }
            }
            if (card.status == ModelStatus.TRIAL) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onPromote,
                        enabled = gate?.promote == true,
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("فعال‌سازی این نسخه", fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = onDelete, shape = RoundedCornerShape(18.dp)) {
                        Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("حذف", fontSize = 12.sp)
                    }
                }
            }
        }
    }
}
