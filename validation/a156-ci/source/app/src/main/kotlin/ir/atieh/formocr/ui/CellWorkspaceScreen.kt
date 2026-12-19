@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package ir.atieh.formocr.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Image
import ir.atieh.formocr.pipeline.Gray
import ir.atieh.formocr.pipeline.training.SampleCategory
import kotlinx.coroutines.launch
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The visual correction workspace.
 *
 * «یک تصویر دلخواه را باز کن، جدولش را خودش پیدا کند، روی هر خانه بزن، موتور OCR
 * واقعی همان خانه را بخواند، غلط را اصلاح کن و به‌عنوان نمونهٔ آموزش ذخیره کن.»
 *
 * Three separate mechanisms, and the screen keeps them separate on purpose:
 *
 *  1. **The grid** comes from `FormGridDetector` through
 *     `TrainingViewModel.detectCells` — the same detector the OCR pipeline uses,
 *     run on the rectified page, so a tap lands on the crop the engine will cut.
 *  2. **The reading** comes from `OcrEngine.readRegion` — the production reader,
 *     with the crop taken at full page resolution rather than from the preview.
 *  3. **The sample** is a labelled crop written to `training_samples`, carrying
 *     both the prediction and the human's text.
 *
 * There is no on-device training here and the screen never pretends otherwise:
 * the counter says how many *samples* were saved, and the training itself is the
 * dataset export → GitHub workflow described in `docs/TRAINING.md`.
 */
@Composable
fun CellWorkspaceScreen(
    vm: TrainingViewModel,
    freeRegionsFirst: Boolean = false,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()

    var mode by remember { mutableStateOf(if (freeRegionsFirst) Mode.FREE else Mode.TABLE) }
    var page by remember { mutableStateOf<Gray?>(null) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var pagePath by remember { mutableStateOf<String?>(null) }
    val sessionId = remember { "ws-" + System.currentTimeMillis() }

    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var cells by remember { mutableStateOf<TrainingViewModel.TableCells?>(null) }
    var selected by remember { mutableStateOf(-1) }
    var prediction by remember { mutableStateOf<String?>(null) }
    var correction by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(SampleCategory.DIGITS) }
    var savedForSelection by remember { mutableStateOf<Long?>(null) }
    var savedCount by remember { mutableStateOf(0) }

    // Zoom/pan. transformOrigin is the content's top-left, so the inverse mapping
    // a tap needs is one subtraction and one division — worth the choice.
    var zoom by remember { mutableStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }

    val regions = remember { mutableStateListOf<FreeRegion>() }
    var activeRegion by remember { mutableStateOf(-1) }

    val stats by vm.predictionStats.collectAsStateWithLifecycle()

    LaunchedEffect(page) { if (page != null) vm.refreshPredictionStats() }

    DisposableEffect(vm) {
        onDispose { vm.releaseLabPage() }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        message = null
        scope.launch {
            preview = null
            page = null
            vm.releaseLabPage()
            val loaded = vm.loadLayoutPage(uri)
            if (loaded == null) {
                busy = false
                message = "تصویر خوانده نشد. اگر فایل PDF است، مطمئن شوید صفحه‌ای دارد."
                return@launch
            }
            page = loaded.gray
            preview = loaded.bitmap
            zoom = 1f
            pan = Offset.Zero
            selected = -1
            prediction = null
            correction = ""
            savedForSelection = null
            cells = null
            pagePath = vm.persistPage(loaded.gray, sessionId)
            regions.clear()
            if (mode == Mode.FREE) {
                // Three boxes, spread over the sheet, immediately usable without
                // touching a template: that is the whole point of this mode.
                listOf(
                    FreeRegion(0.06f, 0.08f, 0.52f, 0.12f, "ناحیهٔ ۱"),
                    FreeRegion(0.06f, 0.30f, 0.52f, 0.12f, "ناحیهٔ ۲"),
                    FreeRegion(0.06f, 0.52f, 0.52f, 0.12f, "ناحیهٔ ۳")
                ).forEach { regions.add(it) }
                activeRegion = 0
            } else {
                cells = vm.detectCells(loaded.gray)
                if (cells?.boxes.isNullOrEmpty()) {
                    message = "جدولی در این تصویر پیدا نشد؛ «سه ناحیهٔ آزاد» را امتحان کنید."
                }
            }
            busy = false
        }
    }

    fun loadReading(rect: IntArray) {
        val p = page ?: return
        scope.launch {
            busy = true
            val read = vm.readCell(p, rect, category)
            prediction = read.text
            correction = read.text.orEmpty()
            busy = false
            message = if (read.text == null) {
                "موتور «${read.engine}» چیزی نخواند (${read.millis}ms). می‌توانید خودتان تایپ کنید."
            } else {
                "خوانده شد با «${read.engine}» در ${read.millis}ms — اگر غلط است اصلاح کنید."
            }
        }
    }

    fun save(rect: IntArray, source: String, cellJson: String) {
        val p = page ?: return
        if (correction.isBlank()) {
            message = "متن درست را بنویسید؛ نمونهٔ خالی ذخیره نمی‌شود."
            return
        }
        scope.launch {
            busy = true
            val outcome = vm.saveCorrection(
                page = p,
                sessionId = sessionId,
                rect = rect,
                prediction = prediction,
                text = correction,
                category = category,
                source = source,
                cellJson = cellJson,
                pagePath = pagePath
            )
            busy = false
            outcome.fold(
                onSuccess = { saved ->
                    savedForSelection = saved.id
                    savedCount++
                    message = saved.duplicateOf
                        ?: "نمونه ذخیره شد (شناسهٔ ${TrainingViewModel.fa(saved.id.toInt())}) — " +
                        "پیش‌بینی «${saved.prediction ?: "خالی"}» و متن «${saved.text}» هر دو نگه داشته شدند."
                    if (activeRegion >= 0 && activeRegion < regions.size) {
                        regions[activeRegion] = regions[activeRegion].copy(savedId = saved.id)
                    }
                    vm.refreshPredictionStats()
                },
                onFailure = { t -> message = t.message ?: "ذخیره ناموفق بود." }
            )
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = { Text("کارگاه اصلاح و جمع‌آوری نمونه") },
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
                .navigationBarsPadding()
        ) {
            TabRow(selectedTabIndex = mode.ordinal) {
                Tab(
                    selected = mode == Mode.TABLE,
                    onClick = { mode = Mode.TABLE; activeRegion = -1 },
                    text = { Text("خانه‌های جدول") }
                )
                Tab(
                    selected = mode == Mode.FREE,
                    onClick = {
                        mode = Mode.FREE
                        cells = null
                        selected = -1
                        if (regions.isEmpty() && page != null) {
                            listOf(
                                FreeRegion(0.06f, 0.08f, 0.52f, 0.12f, "ناحیهٔ ۱"),
                                FreeRegion(0.06f, 0.30f, 0.52f, 0.12f, "ناحیهٔ ۲"),
                                FreeRegion(0.06f, 0.52f, 0.52f, 0.12f, "ناحیهٔ ۳")
                            ).forEach { regions.add(it) }
                            activeRegion = 0
                        }
                    },
                    text = { Text("سه ناحیه آزاد") }
                )
            }

            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    if (mode == Mode.TABLE)
                        "تصویری از هر فرمی را انتخاب کنید؛ ردیف و ستون خودکار پیدا می‌شود. " +
                            "روی هر خانه بزنید تا همان خانه با موتور OCR همین برنامه خوانده شود."
                    else
                        "سه ناحیهٔ مستقل روی تصویر؛ بدون هیچ قالبی. هر ناحیه را بکشید یا از گوشه " +
                            "تغییر اندازه بدهید، بخوانید، اصلاح کنید و جداگانه ذخیره کنید.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (page == null || preview == null) {
                    Card(Modifier.fillMaxWidth()) {
                        Column(
                            Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("گام ۱ — تصویر", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "از گالری یا فایل. چرخش EXIF، اصلاح پرسپکتیو و یکسان‌سازی روشنایی " +
                                    "همان مسیری است که اسکن معمولی استفاده می‌کند.",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Button(
                                onClick = { picker.launch("image/*") },
                                modifier = Modifier.fillMaxWidth().height(46.dp),
                                shape = RoundedCornerShape(16.dp)
                            ) { Text("انتخاب تصویر") }
                        }
                    }
                } else {
                    // Local copies: `page`/`preview` are delegated properties, so the
                    // compiler cannot smart-cast them and `!!` inside a lambda would
                    // be a crash waiting for a race.
                    val shownPage = page ?: return@Column
                    val shownPreview = preview ?: return@Column
                    PageView(
                        page = shownPage,
                        preview = shownPreview,
                        mode = mode,
                        cells = cells?.boxes.orEmpty(),
                        selected = selected,
                        regions = regions,
                        activeRegion = activeRegion,
                        zoom = zoom,
                        pan = pan,
                        onZoom = { z -> zoom = z.coerceIn(1f, 5f) },
                        onPan = { pan += it },
                        onTap = { x, y ->
                            if (mode == Mode.TABLE) {
                                val hit = cells?.boxes?.indexOfFirst {
                                    x in it.x0..it.x1 && y in it.y0..it.y1
                                } ?: -1
                                if (hit >= 0) {
                                    selected = hit
                                    prediction = null
                                    correction = ""
                                    savedForSelection = null
                                    val box = cells!!.boxes[hit]
                                    category = guessCategory(box)
                                    loadReading(box.rect())
                                } else {
                                    message = "داخل یکی از خانه‌های شبکه بزنید."
                                }
                            } else {
                                val hit = regions.indexOfFirst { it.contains(x, y, shownPage) }
                                if (hit >= 0) {
                                    activeRegion = hit
                                    prediction = null
                                    correction = ""
                                    savedForSelection = regions[hit].savedId
                                }
                            }
                        },
                        onRegionDrag = { index, dx, dy, handle ->
                            if (index in regions.indices) {
                                regions[index] = regions[index].moved(dx, dy, handle, shownPage)
                            }
                        }
                    )

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = { zoom = (zoom - 0.5f).coerceIn(1f, 5f) }) {
                            Text("−", style = MaterialTheme.typography.titleLarge)
                        }
                        Text("${(zoom * 100).roundToInt()}٪", style = MaterialTheme.typography.labelMedium)
                        TextButton(onClick = { zoom = (zoom + 0.5f).coerceIn(1f, 5f) }) {
                            Text("+", style = MaterialTheme.typography.titleLarge)
                        }
                        TextButton(onClick = { zoom = 1f; pan = Offset.Zero }) { Text("بازنشانی") }
                        TextButton(onClick = { picker.launch("image/*") }) { Text("تصویر دیگر") }
                    }

                    if (mode == Mode.TABLE) {
                        val tableInfo = cells?.let {
                            "${TrainingViewModel.fa(it.rows)} ردیف × ${TrainingViewModel.fa(it.cols)} ستون · " +
                                "${TrainingViewModel.fa(it.boxes.size)} خانه"
                        } ?: "در حال تشخیص…"
                        Text(
                            tableInfo,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            regions.forEachIndexed { i, r ->
                                FilterChip(
                                    selected = activeRegion == i,
                                    onClick = {
                                        activeRegion = i
                                        prediction = null
                                        correction = ""
                                        savedForSelection = r.savedId
                                    },
                                    label = { Text(r.name) }
                                )
                            }
                        }
                    }

                    SelectionPanel(
                        mode = mode,
                        label = when (mode) {
                            Mode.TABLE -> cells?.boxes?.getOrNull(selected)?.labelFa
                            Mode.FREE -> regions.getOrNull(activeRegion)?.name
                        },
                        prediction = prediction,
                        correction = correction,
                        onCorrection = { correction = it },
                        category = category,
                        onCategory = { category = it },
                        busy = busy,
                        alreadySaved = savedForSelection != null,
                        onRead = {
                            val rect = when (mode) {
                                Mode.TABLE -> cells?.boxes?.getOrNull(selected)?.rect()
                                Mode.FREE -> regions.getOrNull(activeRegion)?.pixels(shownPage)
                            }
                            if (rect == null) message = "اول یک خانه یا ناحیه انتخاب کنید." else loadReading(rect)
                        },
                        onSave = {
                            when (mode) {
                                Mode.TABLE -> cells?.boxes?.getOrNull(selected)?.let { b ->
                                    save(b.rect(), "cell", b.json("cell"))
                                }
                                Mode.FREE -> regions.getOrNull(activeRegion)?.let { r ->
                                    save(r.pixels(shownPage), "region", r.json())
                                }
                            }
                        },
                        onPrev = {
                            if (mode == Mode.TABLE) {
                                if (selected > 0) {
                                    selected--
                                    prediction = null
                                    correction = ""
                                    savedForSelection = null
                                    cells?.boxes?.getOrNull(selected)?.let { loadReading(it.rect()) }
                                }
                            } else if (activeRegion > 0) {
                                activeRegion--
                                prediction = null
                                correction = ""
                            }
                        },
                        onNext = {
                            if (mode == Mode.TABLE) {
                                val n = cells?.boxes?.size ?: 0
                                if (selected < n - 1) {
                                    selected++
                                    prediction = null
                                    correction = ""
                                    savedForSelection = null
                                    cells?.boxes?.getOrNull(selected)?.let { loadReading(it.rect()) }
                                }
                            } else if (activeRegion < regions.lastIndex) {
                                activeRegion++
                                prediction = null
                                correction = ""
                            }
                        }
                    )
                }

                if (message != null) {
                    Card(Modifier.fillMaxWidth()) {
                        Text(
                            message!!,
                            Modifier.padding(12.dp),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }

                Card(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            "جمع‌آوری در این نشست: ${TrainingViewModel.fa(savedCount)} نمونه",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            "با پیش‌بینی: ${TrainingViewModel.fa(stats.withPrediction)} · " +
                                "موتور همان را گفته بود: ${TrainingViewModel.fa(stats.agreed)} · " +
                                "کل نمونه‌ها: ${TrainingViewModel.fa(stats.total)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "ذخیرهٔ اصلاح، «آموزش» نیست: نمونه‌ها در پایگاه‌داده می‌مانند و در " +
                                "«مرکز آموزش» به بستهٔ داده تبدیل و برای آموزش واقعی فرستاده می‌شوند.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TextButton(onClick = { vm.refreshPredictionStats() }) {
                            Text("به‌روزرسانی شمارش")
                        }
                    }
                }
            }
        }
    }
}

private enum class Mode { TABLE, FREE }

/**
 * A freely placed box, in fractions of the page.
 *
 * Fractions rather than pixels, because the same region has to survive the page
 * being re-decoded for display at a different width — which is exactly what
 * happens between the preview and the OCR crop.
 */
private data class FreeRegion(
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    val name: String,
    val savedId: Long? = null
) {
    fun contains(px: Int, py: Int, page: Gray): Boolean =
        px in (x * page.w).toInt()..((x + w) * page.w).toInt() &&
            py in (y * page.h).toInt()..((y + h) * page.h).toInt()

    fun pixels(page: Gray): IntArray {
        val x0 = (x * page.w).roundToInt().coerceIn(0, page.w - 2)
        val y0 = (y * page.h).roundToInt().coerceIn(0, page.h - 2)
        val x1 = ((x + w) * page.w).roundToInt().coerceIn(x0 + 2, page.w)
        val y1 = ((y + h) * page.h).roundToInt().coerceIn(y0 + 2, page.h)
        return intArrayOf(x0, y0, x1, y1)
    }

    fun json(): String = "{\"kind\":\"region\",\"x\":$x,\"y\":$y,\"w\":$w,\"h\":$h}"

    /** [dx]/[dy] are page fractions; [handle] is 0 for the body, 1..4 for corners. */
    fun moved(dx: Float, dy: Float, handle: Int, page: Gray): FreeRegion {
        val minSize = 12f / min(page.w, page.h)
        var nx = x
        var ny = y
        var nw = w
        var nh = h
        when (handle) {
            0 -> { nx += dx; ny += dy }
            1 -> { nx += dx; ny += dy; nw -= dx; nh -= dy }   // top-left
            2 -> { ny += dy; nw += dx; nh -= dy }             // top-right
            3 -> { nx += dx; nw -= dx; nh += dy }             // bottom-left
            4 -> { nw += dx; nh += dy }                       // bottom-right
        }
        nw = nw.coerceAtLeast(minSize)
        nh = nh.coerceAtLeast(minSize)
        nx = nx.coerceIn(0f, 1f - nw)
        ny = ny.coerceIn(0f, 1f - nh)
        return copy(x = nx, y = ny, w = nw, h = nh)
    }
}

/**
 * The page, its overlay and the gestures, in one place.
 *
 * The image is laid out at a size that fits the box, and the zoom/pan transform is
 * applied to that laid-out content with `transformOrigin = (0,0)`.  A pointer
 * offset therefore maps back to page pixels with `(tap - origin - pan) / zoom`,
 * which is the only arithmetic the selection needs — no matrix inversion, no
 * "the tap is off by the scroll position" class of bug.
 */
@Composable
private fun PageView(
    page: Gray,
    preview: Bitmap,
    mode: Mode,
    cells: List<TrainingViewModel.CellBox>,
    selected: Int,
    regions: List<FreeRegion>,
    activeRegion: Int,
    zoom: Float,
    pan: Offset,
    onZoom: (Float) -> Unit,
    onPan: (Offset) -> Unit,
    onTap: (x: Int, y: Int) -> Unit,
    onRegionDrag: (index: Int, dx: Float, dy: Float, handle: Int) -> Unit
) {
    val image = remember(preview) { preview.asImageBitmap() }
    // The pointer handlers outlive the composition that created them, so they
    // must read the live transform rather than the value captured on first frame —
    // otherwise a second pinch starts from the first pinch's scale.
    val liveZoom by rememberUpdatedState(zoom)
    val livePan by rememberUpdatedState(pan)
    val density = LocalDensity.current
    val accent = MaterialTheme.colorScheme.primary
    val dim = MaterialTheme.colorScheme.error

    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .aspectRatio(page.w.toFloat() / page.h.toFloat())
            .background(Color(0xFF101010))
    ) {
        val boxW = with(density) { maxWidth.toPx() }
        val boxH = with(density) { maxHeight.toPx() }
        val fit = min(boxW / page.w, boxH / page.h)
        val contentW = page.w * fit
        val contentH = page.h * fit
        val originX = (boxW - contentW) / 2f
        val originY = (boxH - contentH) / 2f

        fun toPage(offset: Offset): Pair<Int, Int> {
            val c = (offset - Offset(originX, originY) - livePan) / liveZoom
            return Pair((c.x / fit).roundToInt(), (c.y / fit).roundToInt())
        }

        Box(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .graphicsLayer {
                        this.scaleX = zoom
                        this.scaleY = zoom
                        translationX = originX + pan.x
                        translationY = originY + pan.y
                        transformOrigin = TransformOrigin(0f, 0f)
                    }
                    .size(with(density) { contentW.toDp() }, with(density) { contentH.toDp() })
            ) {
                Image(
                    bitmap = image,
                    contentDescription = "برگه",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
                Canvas(Modifier.fillMaxSize()) {
                    val sx = size.width / page.w
                    val sy = size.height / page.h
                    if (mode == Mode.TABLE) {
                        cells.forEachIndexed { i, b ->
                            val isSel = i == selected
                            drawRect(
                                color = if (isSel) dim else accent.copy(alpha = 0.55f),
                                topLeft = Offset(b.x0 * sx, b.y0 * sy),
                                size = Size((b.x1 - b.x0) * sx, (b.y1 - b.y0) * sy),
                                style = Stroke(width = if (isSel) 4f else 1.5f)
                            )
                            if (isSel) {
                                drawRect(
                                    color = dim.copy(alpha = 0.14f),
                                    topLeft = Offset(b.x0 * sx, b.y0 * sy),
                                    size = Size((b.x1 - b.x0) * sx, (b.y1 - b.y0) * sy)
                                )
                            }
                        }
                    } else {
                        regions.forEachIndexed { i, r ->
                            val isSel = i == activeRegion
                            val tl = Offset(r.x * size.width, r.y * size.height)
                            val sz = Size(r.w * size.width, r.h * size.height)
                            drawRect(
                                color = if (isSel) accent else accent.copy(alpha = 0.5f),
                                topLeft = tl,
                                size = sz,
                                style = Stroke(width = if (isSel) 4f else 2f)
                            )
                            if (isSel) {
                                drawRect(
                                    color = accent.copy(alpha = 0.12f),
                                    topLeft = tl,
                                    size = sz
                                )
                                // Corner handles, so "resize" is discoverable.
                                listOf(
                                    Offset(tl.x, tl.y),
                                    Offset(tl.x + sz.width, tl.y),
                                    Offset(tl.x, tl.y + sz.height),
                                    Offset(tl.x + sz.width, tl.y + sz.height)
                                ).forEach { c ->
                                    drawCircle(accent, radius = 7f, center = c)
                                }
                            }
                        }
                    }
                }
            }

            // Gestures sit on the untransformed box: coordinates arrive in screen
            // space and are mapped back explicitly above.
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTransformGestures { _, p, z, _ ->
                            onZoom(liveZoom * z)
                            onPan(p)
                        }
                    }
                    .pointerInput(page, mode, cells, regions.toList(), activeRegion) {
                        detectTapGestures { off ->
                            val (px, py) = toPage(off)
                            onTap(px, py)
                        }
                    }
                    .pointerInput(mode, regions.toList(), activeRegion) {
                        if (mode == Mode.FREE) {
                            detectDragGestures(
                                onDragStart = { off ->
                                    val (px, py) = toPage(off)
                                    val hit = regions.indexOfFirst { it.contains(px, py, page) }
                                    if (hit >= 0) onTap(px, py)
                                },
                                onDrag = { change, drag ->
                                    change.consume()
                                    val handle = dragHandle(regions, activeRegion, toPage(
                                        change.position - drag
                                    ), page)
                                    onRegionDrag(activeRegion, drag.x / (contentW * zoom),
                                        drag.y / (contentH * zoom), handle)
                                }
                            )
                        }
                    }
            )
        }
    }
}

/** Which corner (1..4) or body (0) a press is on, in page fractions. */
private fun dragHandle(
    regions: List<FreeRegion>,
    active: Int,
    at: Pair<Int, Int>,
    page: Gray
): Int {
    val r = regions.getOrNull(active) ?: return 0
    val px = at.first.toFloat()
    val py = at.second.toFloat()
    val tol = min(page.w, page.h) * 0.05f
    val corners = listOf(
        Pair(r.x * page.w, r.y * page.h),
        Pair((r.x + r.w) * page.w, r.y * page.h),
        Pair(r.x * page.w, (r.y + r.h) * page.h),
        Pair((r.x + r.w) * page.w, (r.y + r.h) * page.h)
    )
    corners.forEachIndexed { i, c ->
        if (kotlin.math.abs(c.first - px) < tol && kotlin.math.abs(c.second - py) < tol) return i + 1
    }
    return 0
}

/** Prediction, correction, category and the buttons that act on them. */
@Composable
private fun SelectionPanel(
    mode: Mode,
    label: String?,
    prediction: String?,
    correction: String,
    onCorrection: (String) -> Unit,
    category: SampleCategory,
    onCategory: (SampleCategory) -> Unit,
    busy: Boolean,
    alreadySaved: Boolean,
    onRead: () -> Unit,
    onSave: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                label ?: if (mode == Mode.TABLE) "خانه‌ای انتخاب نشده" else "ناحیه‌ای انتخاب نشده",
                style = MaterialTheme.typography.titleSmall
            )
            Text(
                "خوانده‌شده توسط موتور: ${prediction ?: "—"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = correction,
                onValueChange = onCorrection,
                label = { Text("متن درست (زمینهٔ آموزش)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = false,
                minLines = 1,
                maxLines = 3
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SampleCategory.values()
                    .filter { it != SampleCategory.TABLE }
                    .take(5)
                    .forEach { c ->
                        FilterChip(
                            selected = category == c,
                            onClick = { onCategory(c) },
                            label = { Text(c.labelFa, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onRead, enabled = !busy, modifier = Modifier.weight(1f)) {
                    Text("خواندن مجدد")
                }
                Button(
                    onClick = onSave,
                    enabled = !busy && correction.isNotBlank(),
                    modifier = Modifier.weight(1.2f)
                ) {
                    Text(if (alreadySaved) "ذخیرهٔ اصلاح دوباره" else "ذخیرهٔ نمونه")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onPrev, enabled = !busy, modifier = Modifier.weight(1f)) {
                    Text("قبلی")
                }
                OutlinedButton(onClick = onNext, enabled = !busy, modifier = Modifier.weight(1f)) {
                    Text("بعدی")
                }
            }
        }
    }
}

/** A first guess at the model a cell belongs to, from its shape — never a claim. */
private fun guessCategory(box: TrainingViewModel.CellBox): SampleCategory {
    val w = box.x1 - box.x0
    val h = box.y1 - box.y0
    val aspect = w.toFloat() / h.coerceAtLeast(1)
    return when {
        aspect > 6f -> SampleCategory.TEXT
        aspect > 2.2f -> SampleCategory.DATE
        else -> SampleCategory.DIGITS
    }
}
