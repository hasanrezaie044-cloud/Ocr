@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package ir.atieh.formocr.ui

import ir.atieh.formocr.ui.theme.FormOcrRadius
import ir.atieh.formocr.ui.theme.OverlayColors
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.atieh.formocr.pipeline.Gray
import ir.atieh.formocr.pipeline.ImageOps
import ir.atieh.formocr.pipeline.training.CellSpan
import ir.atieh.formocr.pipeline.training.LayoutAnnotator
import ir.atieh.formocr.ui.theme.ReviewColors
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Where a document's structure becomes ground truth.
 *
 * The flow the user asked for, in order: pick a photo of a full form → the app
 * proposes rows and columns (layout model if one is in production, the geometric
 * detector otherwise) → the same image is shown with that proposal drawn over it
 * → the user drags a *whole* row or column boundary, snaps to the printed rule,
 * merges or splits a cell, and taps two cells to join them → verify.
 *
 * Nothing here is a shortcut around the annotation rules: the proposal is
 * labelled as a proposal, an unconfirmed document is not saved, and the counts
 * that appear in the training centre are documents and verified cells — never
 * "samples", which would let one photograph look like 418.
 */
@Composable
fun LayoutEditorScreen(vm: TrainingViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val message by vm.message.collectAsState()
    val layoutCounts by vm.layoutCounts.collectAsState()

    var page by remember { mutableStateOf<Gray?>(null) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var annotator by remember { mutableStateOf<LayoutAnnotator?>(null) }
    var snapRows by remember { mutableStateOf<List<Float>>(emptyList()) }
    var snapCols by remember { mutableStateOf<List<Float>>(emptyList()) }
    var seededFrom by remember { mutableStateOf("blank") }
    var note by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<CellSpan?>(null) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var dragRow by remember { mutableStateOf(-1) }
    var dragCol by remember { mutableStateOf(-1) }
    // The annotator is mutable on purpose (it is a small editing document), so
    // recomposition is driven by this counter rather than by instance identity.
    var frame by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    // Two modes, because one gesture cannot mean two things: in «مرزها» a tap
    // selects/merges cells, in «برچسب‌ها» a tap opens that cell's transcript.
    var labelMode by remember { mutableStateOf(true) }
    var labelling by remember { mutableStateOf<CellSpan?>(null) }

    DisposableEffect(vm) {
        onDispose { vm.releaseLabPage() }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            bitmap = null
            page = null
            vm.releaseLabPage()
            val loaded = vm.loadLayoutPage(uri)
            if (loaded == null) {
                note = "تصویر خوانده نشد."
                busy = false
                return@launch
            }
            page = loaded.gray
            bitmap = loaded.bitmap
            val session = vm.buildLayoutSession(loaded.gray)
            annotator = session.annotator
            snapRows = session.snapRows
            snapCols = session.snapCols
            seededFrom = session.seededFrom
            note = session.note
            selected = null
            frame++
            busy = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = { Text("ساختار جدول") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "بازگشت")
                    }
                }
            )
        }
    ) { pad ->
        Column(
            Modifier
                .padding(pad)
                .fillMaxSize()
                // The last buttons («ثبت ساختار») must clear the system bar: the
                // 1.13.0 screenshot shows them cut in half by the three-button
                // navigation bar.
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val a = annotator
            val bmp = bitmap
            if (a == null || bmp == null) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "یک عکس از کل برگه انتخاب کنید. برنامه ردیف‌ها و ستون‌ها را حدس می‌زند؛ " +
                                "شما فقط مرزهای اشتباه را جابه‌جا می‌کنید — نه خانه‌به‌خانه.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            "برگه‌های تأییدشده: ${TrainingViewModel.fa(layoutCounts.documents)} • " +
                                "خانه‌های تأییدشده: ${TrainingViewModel.fa(layoutCounts.cells)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = { picker.launch("image/*") },
                            enabled = !busy
                        ) { Text(if (busy) "در حال پردازش…" else "انتخاب عکس برگه") }
                        message?.let {
                            Text(it, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                return@Column
            }

            Text(
                "ردیف: ${TrainingViewModel.fa(a.rowCount)} • ستون: ${TrainingViewModel.fa(a.colCount)} • " +
                    "خانه: ${TrainingViewModel.fa(a.cells.size)} • " +
                    "ادغام‌شده: ${TrainingViewModel.fa(a.cells.count { it.isMerged })}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            note?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf(true to "برچسب‌گذاری خانه‌ها", false to "اصلاح مرزها").forEach { (on, label) ->
                    val active = labelMode == on
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (active) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceVariant
                            )
                            .clickable { labelMode = on }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                }
            }
            Text(
                if (labelMode) "روی هر خانه بزنید تا برش آن را ببینید و متن صحیح را بنویسید."
                else "خط را با انگشت بکشید تا روی خط چاپی بچسبد؛ برای ادغام، دو خانهٔ مجاور را لمس کنید.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat())
                    .background(OverlayColors.panel, RoundedCornerShape(FormOcrRadius.chip))
                    .onSizeChanged { canvasSize = it }
                    .pointerInput(a, frame, labelMode) {
                        detectTapGestures { off ->
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            val fx = off.x / w
                            val fy = off.y / h
                            val cell = a.cellAt(fx, fy)
                            if (labelMode) {
                                // Tap a cell → transcribe it. The rectangle is
                                // built from the *annotation's* own row/column
                                // boundaries and the page's pixel size, so the
                                // crop is exactly the cell that was tapped.
                                val pg = page
                                if (cell != null && pg != null) {
                                    val l = (a.cols[cell.col0] * pg.w).toInt()
                                    val r = (a.cols[cell.col1] * pg.w).toInt()
                                    val t = (a.rows[cell.row0] * pg.h).toInt()
                                    val b = (a.rows[cell.row1] * pg.h).toInt()
                                    if (r - l >= 6 && b - t >= 6) {
                                        // The coordinates reported to the user are
                                        // the ones *tapped*, and the crop is the
                                        // cell those coordinates fall in.  They are
                                        // the same thing for a single cell; for a
                                        // merged one the message also names the
                                        // span, so «خانهٔ r3» can never describe a
                                        // crop of rows 2-3 without saying so.
                                        val rr = a.rowIndexAt(fy) ?: cell.row0
                                        val cc = a.colIndexAt(fx) ?: cell.col0
                                        selected = cell
                                        frame++
                                        vm.labelCell(
                                            page = pg,
                                            rect = intArrayOf(l, t, r, b),
                                            row = rr,
                                            column = cc,
                                            spanNote = if (cell.row0 != rr || cell.col0 != cc ||
                                                cell.row1 - cell.row0 > 1 || cell.col1 - cell.col0 > 1
                                            ) {
                                                "خانهٔ ادغام‌شده: ردیف‌های " +
                                                    "${TrainingViewModel.fa(cell.row0 + 1)}–" +
                                                    "${TrainingViewModel.fa(cell.row1)}، ستون‌های " +
                                                    "${TrainingViewModel.fa(cell.col0 + 1)}–" +
                                                    TrainingViewModel.fa(cell.col1)
                                            } else null,
                                            groupHint = "layout-" + seededFrom,
                                            guess = ir.atieh.formocr.pipeline.training.SampleCategory.TABLE
                                        )
                                        labelling = cell
                                    }
                                }
                                return@detectTapGestures
                            }
                            if (cell != null && selected != null && cell != selected) {
                                val merged = a.merge(selected!!, cell)
                                if (merged != null) {
                                    selected = merged
                                    frame++
                                } else {
                                    selected = cell
                                    frame++
                                }
                            } else {
                                selected = cell
                                frame++
                            }
                        }
                    }
                    .pointerInput(a, frame) {
                        detectDragGestures(
                            onDragStart = { off ->
                                val w = canvasSize.width.toFloat().coerceAtLeast(1f)
                                val h = canvasSize.height.toFloat().coerceAtLeast(1f)
                                var row = -1
                                var rowDist = 22f
                                a.rows.forEachIndexed { i, v ->
                                    val d = abs(v * h - off.y)
                                    if (d < rowDist) { rowDist = d; row = i }
                                }
                                var col = -1
                                var colDist = 22f
                                a.cols.forEachIndexed { i, v ->
                                    val d = abs(v * w - off.x)
                                    if (d < colDist) { colDist = d; col = i }
                                }
                                if (row in 1 until a.rows.size - 1 && (col < 0 || rowDist <= colDist)) {
                                    dragRow = row
                                    dragCol = -1
                                } else if (col in 1 until a.cols.size - 1) {
                                    dragCol = col
                                    dragRow = -1
                                } else {
                                    dragRow = -1
                                    dragCol = -1
                                }
                            },
                            onDragEnd = { dragRow = -1; dragCol = -1 },
                            onDragCancel = { dragRow = -1; dragCol = -1 }
                        ) { change, _ ->
                            val w = canvasSize.width.toFloat().coerceAtLeast(1f)
                            val h = canvasSize.height.toFloat().coerceAtLeast(1f)
                            if (dragRow > 0) {
                                a.moveBoundary(
                                    isRowBoundary = true, index = dragRow,
                                    target = change.position.y / h,
                                    snapCandidates = snapRows
                                )
                                frame++
                            } else if (dragCol > 0) {
                                a.moveBoundary(
                                    isRowBoundary = false, index = dragCol,
                                    target = change.position.x / w,
                                    snapCandidates = snapCols
                                )
                                frame++
                            }
                        }
                    }
            ) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
                Canvas(Modifier.fillMaxSize()) {
                    // `frame` is read here so every edit repaints.
                    if (frame >= 0) {
                        val w = size.width
                        val h = size.height
                        for (i in a.rows.indices) {
                            val y = a.rows[i] * h
                            drawLine(
                                color = if (i == dragRow) OverlayColors.detecting else OverlayColors.danger,
                                start = Offset(0f, y),
                                end = Offset(w, y),
                                strokeWidth = if (i == dragRow) 3f else 1.5f
                            )
                        }
                        for (i in a.cols.indices) {
                            val x = a.cols[i] * w
                            drawLine(
                                color = if (i == dragCol) OverlayColors.detecting else OverlayColors.danger,
                                start = Offset(x, 0f),
                                end = Offset(x, h),
                                strokeWidth = if (i == dragCol) 3f else 1.5f
                            )
                        }
                        selected?.let { cell ->
                            val left = a.cols[cell.col0] * w
                            val right = a.cols[cell.col1] * w
                            val top = a.rows[cell.row0] * h
                            val bottom = a.rows[cell.row1] * h
                            drawLine(OverlayColors.caution, Offset(left, top), Offset(right, top), strokeWidth = 4f)
                            drawLine(OverlayColors.caution, Offset(right, top), Offset(right, bottom), strokeWidth = 4f)
                            drawLine(OverlayColors.caution, Offset(right, bottom), Offset(left, bottom), strokeWidth = 4f)
                            drawLine(OverlayColors.caution, Offset(left, bottom), Offset(left, top), strokeWidth = 4f)
                        }
                    }
                }
            }

            Text(
                "برای اصلاح: خط را با انگشت بکشید تا روی خط چاپی بچسبد. برای ادغام، دو خانهٔ مجاور را لمس کنید.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            selected?.let { cell ->
                val coordText = "خانهٔ انتخاب‌شده: ردیف ${TrainingViewModel.fa(cell.row0 + 1)}، " +
                    "ستون ${TrainingViewModel.fa(cell.col0 + 1)}"
                Text(coordText, style = MaterialTheme.typography.labelSmall)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { if (a.undo()) { selected = null; frame++ } }, enabled = a.canUndo) {
                    Text("واگرد")
                }
                TextButton(onClick = { if (a.redo()) { selected = null; frame++ } }, enabled = a.canRedo) {
                    Text("ازنو")
                }
                TextButton(onClick = { if (a.splitLine(true, a.rowCount / 2)) frame++ }) { Text("+ ردیف") }
                TextButton(onClick = { if (a.splitLine(false, a.colCount / 2)) frame++ }) { Text("+ ستون") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = { selected?.let { if (a.splitCell(it)) { selected = null; frame++ } } },
                    enabled = selected?.isMerged == true
                ) { Text("شکستن خانه") }
                TextButton(onClick = { selected = null; frame++ }, enabled = selected != null) { Text("لغو انتخاب") }
            }

            val problems = a.problems()
            if (problems.isNotEmpty()) {
                Text(
                    problems.joinToString(" • "),
                    style = MaterialTheme.typography.labelSmall,
                    color = ReviewColors.uncertain
                )
            }

            Button(
                onClick = {
                    val grayPage = page ?: return@Button
                    busy = true
                    vm.saveLayoutAnnotation(grayPage, a, seededFrom) { done ->
                        note = done
                        busy = false
                    }
                },
                enabled = !busy && a.isValid && a.rowCount >= 1 && a.colCount >= 1,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Check, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(if (busy) "در حال ذخیره…" else "تأیید و ذخیرهٔ این برگه")
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { picker.launch("image/*") }, enabled = !busy) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("برگهٔ دیگر")
                }
                Text(
                    "برگه‌های تأییدشده: ${TrainingViewModel.fa(layoutCounts.documents)}",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.align(Alignment.CenterVertically)
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
