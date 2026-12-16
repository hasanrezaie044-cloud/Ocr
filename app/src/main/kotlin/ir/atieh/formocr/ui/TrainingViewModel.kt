package ir.atieh.formocr.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import ir.atieh.formocr.FormOcrApp
import ir.atieh.formocr.data.TrainingSampleEntity
import ir.atieh.formocr.pipeline.AppLog
import ir.atieh.formocr.data.TableGeometryStore
import androidx.compose.ui.graphics.asAndroidBitmap
import ir.atieh.formocr.pipeline.FormGridDetector
import ir.atieh.formocr.pipeline.GeometryCell
import ir.atieh.formocr.pipeline.ScanPipeline
import ir.atieh.formocr.pipeline.TableGeometry
import ir.atieh.formocr.pipeline.Gray
import ir.atieh.formocr.pipeline.ImageLoader
import ir.atieh.formocr.pipeline.ImageOps
import ir.atieh.formocr.pipeline.training.Json
import ir.atieh.formocr.pipeline.PersianText
import ir.atieh.formocr.pipeline.layout.LayoutScorer
import ir.atieh.formocr.pipeline.training.DatasetBuilder
import ir.atieh.formocr.pipeline.training.DatasetExporter
import ir.atieh.formocr.pipeline.training.DatasetPackage
import ir.atieh.formocr.pipeline.training.DatasetUploader
import ir.atieh.formocr.pipeline.training.ModelIndex
import ir.atieh.formocr.pipeline.training.ModelStatus
import ir.atieh.formocr.pipeline.training.ModelUpdater
import ir.atieh.formocr.net.AccountStore
import ir.atieh.formocr.net.GitHubApi
import ir.atieh.formocr.pipeline.training.LayoutAnnotator
import ir.atieh.formocr.pipeline.training.LayoutAnnotationStore
import ir.atieh.formocr.pipeline.training.ModelCategory
import ir.atieh.formocr.pipeline.training.ModelStore
import ir.atieh.formocr.pipeline.training.OnnxInspector
import ir.atieh.formocr.pipeline.training.PersianNormalizer
import ir.atieh.formocr.pipeline.training.PromotionGate
import ir.atieh.formocr.pipeline.training.PromotionOutcome
import ir.atieh.formocr.pipeline.training.RegistryOps
import ir.atieh.formocr.pipeline.training.RegistryState
import ir.atieh.formocr.pipeline.training.RollbackOutcome
import ir.atieh.formocr.pipeline.training.SampleCategory
import ir.atieh.formocr.pipeline.training.SampleStorage
import ir.atieh.formocr.pipeline.training.SplitConfig
import ir.atieh.formocr.pipeline.training.TrainingSample
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/**
 * State and actions for the OCR Training Centre.
 *
 * Deliberately a second view model rather than more of [AppViewModel]: training
 * data has its own lifecycle (collected over weeks, exported occasionally) and
 * nothing it does may touch a scanned record.  The two share the database and
 * nothing else.
 *
 * What it does **not** do: train.  No Android device should spend twenty minutes
 * in a CTC training loop — the phone collects verified ground truth, builds a
 * leak-free dataset and exports it; `tools/training/` trains and evaluates, and
 * the resulting ONNX file is imported back and stays in trial mode until the
 * promotion gate accepts it.
 */
/**
 * What the model-import pipeline has actually done so far.
 *
 * The screen renders these steps as they are appended, so a refused import shows
 * exactly which check failed instead of a single sentence at the end. It is
 * deliberately a plain data class: the UI cannot invent a step the view model did
 * not record.
 */
data class ModelImportReport(
    val steps: List<Pair<String, String>> = emptyList(),
    val finished: Boolean = false,
    val ok: Boolean = false
)

class TrainingViewModel(app: Application) : AndroidViewModel(app) {

    private val appCtx get() = getApplication<FormOcrApp>()
    private val dao get() = appCtx.database.trainingDao()
    private val root: File get() = appCtx.filesDir
    private val modelsDir: File get() = File(root, ModelStore.DIR)

    // ---------------------------------------------------------------- list

    private val _samples = MutableStateFlow<List<TrainingSampleEntity>>(emptyList())
    val samples: StateFlow<List<TrainingSampleEntity>> = _samples.asStateFlow()

    private val _counts = MutableStateFlow(Counts())
    val counts: StateFlow<Counts> = _counts.asStateFlow()

    private val _search = MutableStateFlow("")
    val search: StateFlow<String> = _search.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _dataset = MutableStateFlow<DatasetBuilder.Result?>(null)
    val dataset: StateFlow<DatasetBuilder.Result?> = _dataset.asStateFlow()

    data class Counts(
        val total: Int = 0,
        val verified: Int = 0,
        val unverified: Int = 0,
        val byCategory: Map<SampleCategory, Int> = emptyMap()
    )

    fun refresh() {
        viewModelScope.launch {
            loadList()
            loadCounts()
        }
        refreshLayoutCounts()
    }

    // ------------------------------------------------------ layout annotation

    /** A page the user is annotating: the pixels and a bitmap of the same frame. */
    data class LayoutPage(val gray: Gray, val bitmap: Bitmap)

    private var ownedLabPage: LayoutPage? = null
    private var labPageGeneration = 0
    @Synchronized private fun labGeneration() = labPageGeneration
    @Synchronized fun releaseLabPage() {
        labPageGeneration++
        ownedLabPage?.bitmap?.let { bitmap ->
            if(!bitmap.isRecycled) bitmap.recycle()
            AppLog.add("Lab: released page bitmap, heap=${Runtime.getRuntime().totalMemory()/1024/1024}MB")
        }
        ownedLabPage = null
    }
    @Synchronized private fun ownLabPage(page: Gray, generation: Int): LayoutPage {
        if(generation != labPageGeneration) throw kotlinx.coroutines.CancellationException("Lab page closed/replaced")
        releaseLabPage()
        return LayoutPage(page, page.previewBitmap(1600).asAndroidBitmap()).also { ownedLabPage = it }
    }
    override fun onCleared() { releaseLabPage(); super.onCleared() }

    /**
     * The starting structure for one document.
     *
     * [seededFrom] is recorded with the saved annotation and is never upgraded
     * to "verified": the user's confirmation is the label, the proposal is only
     * where they started.
     */
    data class LayoutSession(
        val annotator: LayoutAnnotator,
        val snapRows: List<Float>,
        val snapCols: List<Float>,
        val seededFrom: String,
        val note: String
    )

    private val _layoutCounts = MutableStateFlow(LayoutAnnotationStore.Counts(0, 0, 0, 0))
    val layoutCounts: StateFlow<LayoutAnnotationStore.Counts> = _layoutCounts.asStateFlow()

    fun refreshLayoutCounts() {
        viewModelScope.launch {
            _layoutCounts.value = withContext(Dispatchers.IO) { LayoutAnnotationStore.counts(root) }
        }
    }

    /**
     * Decodes a picked photo **through the scan pipeline**, so the page the user
     * annotates is the page the OCR engine cuts cells from.
     *
     * Before this the editor showed the raw photo downscaled to 1600 px while OCR
     * worked on a rectified page at up to 2400 px.  Every line the user moved was
     * therefore measured in a different coordinate frame, and the row counts
     * disagreed (the reported 40 rows x 13 columns against 38 x 11).  Rectifying
     * first removes the whole class of mismatch rather than an index offset.
     */
    suspend fun loadLayoutPage(uri: Uri): LayoutPage? = withContext(Dispatchers.IO) {
        val generation = labGeneration()
        runCatching {
            // ImageLoader applies the EXIF rotation, the PDF rasterisation and
            // the working-width cap the rest of the app uses, so the editor
            // starts from the same pixels the import path would.
            val loaded = ImageLoader.fromUri(appCtx, uri) ?: return@withContext null
            val upright = loaded.gray
            // Then the *scan* pipeline: the page the user annotates must be the
            // page the OCR engine cuts cells from.  Before this the editor showed
            // the raw photo while OCR worked on a rectified page, so every line
            // the user moved was measured in a different frame -- the reported
            // 40x13 preview against a 38x11 OCR run.
            val page = runCatching { ScanPipeline.run(upright, allowExtent = true, deskew = ir.atieh.formocr.pipeline.OpenCvDeskew::apply) }.getOrNull()?.rectified
                ?: upright
            AppLog.add("آزمایشگاه: برگهٔ ویرایش ${page.w}x${page.h} (همان فریم OCR)")
            ownLabPage(page, generation)
        }.getOrNull()
    }

    /**
     * Proposes rows and columns for a page.
     *
     * Order is deliberate: the learned scorer first when one is in production,
     * then the geometric detector the app has always used, then a blank grid.
     * A missing or broken model therefore never leaves the user without a way to
     * annotate, and the fallback is never presented as a model's output.
     */
    suspend fun buildLayoutSession(page: Gray): LayoutSession = withContext(Dispatchers.Default) {
        // Order is the opposite of what it used to be, and that is the fix.
        //
        // The learned scorer used to propose first, so the structure screen showed
        // a 40x13 lattice while the OCR pipeline measured 38x11 lines from the
        // same page with FormGridDetector.  Two different algorithms, two
        // different tables, one document.  The geometric detector is what OCR
        // uses, so it has to be what the editor proposes; the model is a fallback
        // for pages the detector cannot see, and it says so in the note.
        val grid = runCatching { FormGridDetector().detect(page) }.getOrNull()
        if (grid != null && grid.rowTops.size >= 3 && grid.columnBounds.size >= 3) {
            val rows = grid.rowTops.map { it.toFloat() / (page.h - 1).coerceAtLeast(1) }
            val cols = grid.columnBounds.map { it.toFloat() / (page.w - 1).coerceAtLeast(1) }
            return@withContext LayoutSession(
                annotator = LayoutAnnotator(page.w, page.h, rows, cols),
                snapRows = rows,
                snapCols = cols,
                seededFrom = "geometry",
                note = "پیشنهاد از خطوط چاپی — همان الگوریتم OCR (${rows.size - 1} ردیف × ${cols.size - 1} ستون)؛ تأییدنشده"
            )
        }
        val proposal = runCatching {
            LayoutScorer.open(appCtx)?.use { it.propose(page) }
        }.getOrNull()
        if (proposal != null && proposal.rows.size >= 3 && proposal.columns.size >= 3) {
            return@withContext LayoutSession(
                annotator = LayoutAnnotator.seed(page.w, page.h, proposal),
                snapRows = proposal.rows.toList(),
                snapCols = proposal.columns.toList(),
                seededFrom = "model",
                note = "خطوط چاپی کافی نبود؛ پیشنهاد مدل ساختار (اعتماد ${fa((proposal.confidence * 100).roundToInt())}٪) — " +
                    "تأییدنشده؛ مرزها را بررسی کنید"
            )
        }
        LayoutSession(
            annotator = LayoutAnnotator.uniform(page.w, page.h, 10, 5),
            snapRows = emptyList(),
            snapCols = emptyList(),
            seededFrom = "blank",
            note = "ساختار خودکاری پیدا نشد؛ شبکهٔ خام است. خطوط را جابه‌جا کنید یا مرز بیفزایید."
        )
    }

    /** Saves a verified document-level layout annotation, pixels included. */
    fun saveLayoutAnnotation(
        page: Gray,
        annotator: LayoutAnnotator,
        seededFrom: String,
        onDone: (String) -> Unit
    ) {
        viewModelScope.launch {
            val problems = annotator.problems()
            if (problems.isNotEmpty()) {
                onDone("ذخیره نشد: " + problems.joinToString("، "))
                return@launch
            }
            val report = withContext(Dispatchers.IO) {
                runCatching {
                    val id = "layout-" + System.currentTimeMillis()
                    val saved = SampleStorage.savePng(root, page, id)
                    LayoutAnnotationStore.save(root, id, saved.path, annotator, seededFrom)
                    // The same lattice, in the form the OCR engine consumes.  This
                    // is the link that did not exist before: the annotation was
                    // stored as a picture of a grid and the engine never saw it.
                    val geometry = geometryOf(page, annotator)
                    val signature = TableGeometry.signature(page)
                    TableGeometryStore.save(
                        root = root,
                        geometry = geometry,
                        signature = signature,
                        exactFrame = ir.atieh.formocr.pipeline.GeometryFrame.of(page).key,
                        note = "ساختار تأییدشدهٔ کاربر ($seededFrom)",
                        id = "geo-$id"
                    )
                    val counts = LayoutAnnotationStore.counts(root)
                    "ذخیره شد: ${counts.documents} برگه، ${counts.cells} خانهٔ تأییدشده " +
                        "(${counts.merged} ادغام‌شده) — هندسهٔ OCR: ${geometry.summaryFa()}"
                }.getOrElse { "ذخیره ناموفق بود: ${it.message ?: "خطای نامعلوم"}" }
            }
            _layoutCounts.value = withContext(Dispatchers.IO) { LayoutAnnotationStore.counts(root) }
            AppLog.add("آزمایشگاه: $report")
            onDone(report)
        }
    }

    /**
     * Converts a confirmed annotation into the shared [TableGeometry].
     *
     * Rows and columns are stored as fractions of the page in the annotator and
     * as pixels here, which is the only place the conversion happens -- cell
     * cutting, the overlay and the export all read the pixel lines.
     */
    private fun geometryOf(page: Gray, annotator: LayoutAnnotator): TableGeometry {
        val rowLines = annotator.rows.map { it * (page.h - 1).coerceAtLeast(1) }.toFloatArray()
        val colLines = annotator.cols.map { it * (page.w - 1).coerceAtLeast(1) }.toFloatArray()
        val cells = annotator.cells.map {
            GeometryCell(it.row0, it.col0, it.rowSpan, it.colSpan)
        }
        return TableGeometry(
            pageWidth = page.w,
            pageHeight = page.h,
            rowLines = rowLines,
            colLines = colLines,
            cells = cells,
            confidence = 1f,
            confirmed = true,
            origin = "layout-editor"
        )
    }

    private suspend fun loadList() {
        val q = _search.value.trim()
        val rows = withContext(Dispatchers.IO) {
            if (q.isEmpty()) dao.all() else dao.search(q)
        }
        _samples.value = rows
    }

    private suspend fun loadCounts() {
        val rows = withContext(Dispatchers.IO) { dao.all() }
        val byCategory = rows.groupingBy { SampleCategory.of(it.category) }.eachCount()
        _counts.value = Counts(
            total = rows.size,
            verified = rows.count { it.verified },
            unverified = rows.count { !it.verified },
            byCategory = byCategory
        )
    }

    fun setSearch(q: String) {
        _search.value = q
        viewModelScope.launch { loadList() }
    }

    fun dismissMessage() {
        _message.value = null
    }

    // -------------------------------------------------------------- editor

    private val _editorImage = MutableStateFlow<Gray?>(null)
    val editorImage: StateFlow<Gray?> = _editorImage.asStateFlow()

    private val _editorRect = MutableStateFlow<IntArray?>(null)

    /** Selection in image pixels: left, top, right, bottom. */
    val editorRect: StateFlow<IntArray?> = _editorRect.asStateFlow()

    private val _editorText = MutableStateFlow("")
    val editorText: StateFlow<String> = _editorText.asStateFlow()

    private val _editorCategory = MutableStateFlow(SampleCategory.TEXT)
    val editorCategory: StateFlow<SampleCategory> = _editorCategory.asStateFlow()

    private val _editorBusy = MutableStateFlow(false)
    val editorBusy: StateFlow<Boolean> = _editorBusy.asStateFlow()

    private val _editorEngine = MutableStateFlow<String?>(null)
    val editorEngine: StateFlow<String?> = _editorEngine.asStateFlow()

    /** Document the crops from this image belong to (defaults to the file name). */
    private var editorGroup: String = ""

    fun setRect(l: Int, t: Int, r: Int, b: Int) {
        val img = _editorImage.value ?: return
        _editorRect.value = intArrayOf(
            l.coerceIn(0, img.w - 1), t.coerceIn(0, img.h - 1),
            r.coerceIn(1, img.w), b.coerceIn(1, img.h)
        )
    }

    /**
     * Opens one table cell of a drawn grid for transcription.
     *
     * This is the "tap a cell, correct the file" route: the grid was produced by
     * the detector, the reviewer taps the cell that is wrong, sees its crop and
     * types the true text. The saved sample carries that crop, the text, the
     * category and the row/column it came from — nothing is synthesised.
     */
    fun labelCell(
        page: Gray,
        rect: IntArray,
        row: Int,
        column: Int,
        groupHint: String?,
        guess: SampleCategory,
        spanNote: String? = null
    ) {
        _editorImage.value = page
        _editorRect.value = intArrayOf(
            rect[0].coerceIn(0, page.w - 1),
            rect[1].coerceIn(0, page.h - 1),
            rect[2].coerceIn(1, page.w),
            rect[3].coerceIn(1, page.h)
        )
        _editorText.value = ""
        _editorEngine.value = null
        _editorCategory.value = guess
        if (editorGroup.isBlank() || groupHint != null) {
            editorGroup = groupHint ?: ("layout-" + System.currentTimeMillis())
        }
        _message.value = "خانهٔ ردیف ${PersianText.toPersianDigits((row + 1).toString())}، " +
            "ستون ${PersianText.toPersianDigits((column + 1).toString())}" +
            (spanNote?.let { " — $it" } ?: "") + " — متن صحیح را بنویسید."
        AppLog.add(
            "آزمایشگاه: خانهٔ r${row + 1}c${column + 1} برای برچسب‌گذاری باز شد " +
                "(برش ${rect[2] - rect[0]}×${rect[3] - rect[1]}، " +
                "کادر x=${rect[0]}..${rect[2]} y=${rect[1]}..${rect[3]} از ${page.w}×${page.h}" +
                (spanNote?.let { "؛ $it" } ?: "") + ")"
        )
    }

    fun clearEditorSelection() {
        _editorRect.value = null
        _editorText.value = ""
        _editorEngine.value = null
    }

    fun setCategory(c: SampleCategory) {
        _editorCategory.value = c
    }

    fun setEditorText(t: String) {
        _editorText.value = t
    }

    fun loadEditor(uri: Uri) {
        viewModelScope.launch {
            _editorBusy.value = true
            val loaded = withContext(Dispatchers.IO) {
                ImageLoader.fromUriDetailed(appCtx, uri)
            }
            _editorBusy.value = false
            loaded.fold(
                onSuccess = { l ->
                    _editorImage.value = l.gray
                    _editorRect.value = null
                    _editorText.value = ""
                    _editorEngine.value = null
                    editorGroup = "img-" + System.currentTimeMillis()
                    AppLog.add("آزمایشگاه: تصویر ${l.gray.w}×${l.gray.h} بارگذاری شد")
                },
                onFailure = { t ->
                    AppLog.add("آزمایشگاه: بارگذاری تصویر ناموفق", t)
                    _message.value = "تصویر خوانده نشد: ${t.message ?: t.javaClass.simpleName}"
                }
            )
        }
    }

    /** Runs the shipped engine over the selected region (real reading, not a guess). */
    fun recognizeSelection() {
        val img = _editorImage.value ?: return
        val rect = _editorRect.value
        if (rect == null) {
            _message.value = "اول ناحیهٔ متن را روی تصویر بکشید."
            return
        }
        viewModelScope.launch {
            _editorBusy.value = true
            val category = _editorCategory.value
            val reading = withContext(Dispatchers.Default) {
                runCatching {
                    val crop = ImageOps.crop(img, rect[0], rect[1], rect[2], rect[3])
                    appCtx.engine().readRegion(crop, category)
                }.getOrElse { t ->
                    AppLog.add("آزمایشگاه: خواندن ناحیه شکست خورد", t)
                    null
                }
            }
            _editorBusy.value = false
            _editorEngine.value = reading?.engine
            if (reading?.text != null) {
                _editorText.value = reading.text
            } else {
                _message.value = "موتور چیزی نخواند؛ متن صحیح را خودتان بنویسید."
            }
        }
    }

    /** Saves the current selection + transcript as a sample. */
    fun saveSelection(verified: Boolean = true) {
        val img = _editorImage.value
        val rect = _editorRect.value
        if (img == null || rect == null) {
            _message.value = "تصویر یا ناحیه انتخاب نشده است."
            return
        }
        val text = _editorText.value
        var category = _editorCategory.value
        // Categorise by what was typed, not only by the chip that happened to be
        // selected.  Every cell of an auto-tabulated form opened with the TABLE
        // chip, so a hand-written date was filed as table text and trained the
        // wrong model — the date column is exactly the part the CRNN and the
        // structural reader need samples for.  The human's chip still wins for
        // everything that is not unmistakably a date.
        if (category == ir.atieh.formocr.pipeline.training.SampleCategory.TABLE ||
            category == ir.atieh.formocr.pipeline.training.SampleCategory.TEXT
        ) {
            val latin = PersianNormalizer.toLatinDigits(PersianNormalizer.normalize(text))
            if (Regex("""\d{4}/\d{2}/\d{2}""").matches(latin)) {
                category = ir.atieh.formocr.pipeline.training.SampleCategory.DATE
            }
        }
        val check = PersianNormalizer.check(text, category)
        if (!check.ok) {
            _message.value = check.problem
            return
        }
        viewModelScope.launch {
            _editorBusy.value = true
            val saved = withContext(Dispatchers.IO) {
                val crop = ImageOps.crop(img, rect[0], rect[1], rect[2], rect[3])
                val name = "s${System.currentTimeMillis()}"
                val stored = runCatching { SampleStorage.savePng(root, crop, name) }.getOrNull()
                val entity = TrainingSampleEntity(
                    text = text,
                    category = category.key,
                    groupId = editorGroup,
                    imagePath = stored?.path,
                    verified = verified,
                    contentHash = stored?.hash ?: "",
                    source = "editor"
                )
                val id = dao.insert(entity)
                if (stored == null) AppLog.add("آزمایشگاه: ذخیرهٔ برش نمونه ناموفق بود")
                id
            }
            _editorBusy.value = false
            AppLog.add(
                "آزمایشگاه: نمونهٔ ${category.key} ذخیره شد (id=$saved، " +
                    "متن «${check.canonical}»، اندازهٔ برش ${rect[2] - rect[0]}×${rect[3] - rect[1]})"
            )
            _message.value = "نمونه ذخیره شد: ${check.canonical}"
            _editorRect.value = null
            _editorText.value = ""
            refresh()
        }
    }

    // --------------------------------------------------- from a review cell

    /**
     * Stores a corrected table cell as a training sample.
     *
     * This is the highest-value collection route in the app: the reviewer has
     * already looked at the paper and typed the right value, and the crop is a
     * rectangle the pipeline itself measured.  Nothing is invented — the crop
     * comes from the stored page photograph.
     */
    private val samplePageMutex = kotlinx.coroutines.sync.Mutex()

    fun addCellSample(
        recordId: Long,
        imagePath: String?,
        cell: ir.atieh.formocr.data.Cell,
        correctedText: String,
        memoryPage: Gray? = null,
        memoryScale: Float = 1f,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        val category = categoryFor(cell.columnKey)
        val check = PersianNormalizer.check(correctedText, category)
        if (!check.ok) {
            val message = check.problem ?: "متن نامعتبر است"
            _message.value = message
            onResult(false, message)
            return
        }
        viewModelScope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { samplePageMutex.lock()
                try {
                // Prefer the already-open page. No Binder/Bundle bitmap size limit,
                // no disk reload after navigation, and geometry keeps its scale.
                if(memoryPage != null && !imagePath.isNullOrBlank()) {
                    val file = TrainingPageImages.resolve(root, imagePath)
                    AppLog.add("Lab: attempting to load from ${file.absolutePath} (exists: ${file.isFile}); using in-memory page")
                }
                val loaded = if(memoryPage == null) TrainingPageImages.load(root, imagePath) else null
                val page = memoryPage ?: loaded?.gray ?: error("تصویر صفحه در دسترس نبود؛ سند را دوباره باز کنید")
                val scale = if(memoryPage != null) memoryScale else loaded!!.gray.w.toFloat() / loaded.originalWidth
                val crop = TrainingPageImages.crop(page, scale, cell)
                val stored = SampleStorage.savePng(root, crop, "cell-${recordId}-${cell.rowIndex}-${cell.columnKey}-${System.nanoTime()}")
                dao.insert(TrainingSampleEntity(
                    text = correctedText, category = category.key, groupId = "record-$recordId",
                    imagePath = stored.path, verified = true, contentHash = stored.hash,
                    note = "اصلاح دستی خانهٔ ${cell.columnKey}", source = "cell",
                    prediction = cell.rawText,
                    cellBox = org.json.JSONObject().put("left", cell.cellLeft).put("top", cell.cellTop)
                        .put("right", cell.cellRight).put("bottom", cell.cellBottom).toString(),
                    pagePath = imagePath?.let { "pages/" + File(it).name }
                ))
                } finally {
                    samplePageMutex.unlock()
                    AppLog.add("Lab: released sample page reference, heap=${Runtime.getRuntime().totalMemory()/1024/1024}MB (review page borrowed, not recycled)")
                }
            } }
            val message = result.fold(
                onSuccess = { refresh(); "نمونه با موفقیت ذخیره شد" },
                onFailure = { AppLog.add("آزمایشگاه: ذخیرهٔ نمونه ناموفق", it); "نمونه ذخیره نشد؛ ${it.message}" }
            )
            _message.value = message
            onResult(result.isSuccess, message)
        }
    }

    private fun categoryFor(columnKey: String): SampleCategory = when (columnKey) {
        "date" -> SampleCategory.DATE
        "km", "hours", "rownum" -> SampleCategory.DIGITS
        "toll", "food", "hotel", "highway" -> SampleCategory.AMOUNT
        "serial" -> SampleCategory.CODE
        "dest", "origin" -> SampleCategory.TEXT
        else -> SampleCategory.TABLE
    }

    // ------------------------------------------------------------- editing

    fun setVerified(id: Long, verified: Boolean) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { dao.setVerified(id, verified) }
            refresh()
        }
    }

    fun setText(id: Long, text: String, verified: Boolean) {
        val row = _samples.value.firstOrNull { it.id == id } ?: return
        val check = PersianNormalizer.check(text, SampleCategory.of(row.category))
        if (!check.ok) {
            _message.value = check.problem
            return
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { dao.setText(id, text, verified) }
            refresh()
        }
    }

    fun delete(id: Long) {
        val row = _samples.value.firstOrNull { it.id == id }
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                dao.delete(id)
                row?.let { SampleStorage.delete(root, it.imagePath) }
            }
            refresh()
        }
    }

    // ------------------------------------------------------------- dataset

    fun buildDataset() {
        viewModelScope.launch {
            _editorBusy.value = true
            val rows = withContext(Dispatchers.IO) { dao.all() }
            val samples = rows.map { it.toSample() }
            val hasImage: (TrainingSample) -> Boolean = { SampleStorage.exists(root, it.imagePath) }
            val result = withContext(Dispatchers.Default) {
                DatasetBuilder.build(samples, SplitConfig(), hasImage)
            }
            _dataset.value = result
            _editorBusy.value = false
            AppLog.add("آزمایشگاه: مجموعه ساخته شد — ${DatasetBuilder.describe(result)}")
            if (!result.ready) {
                _message.value = "هیچ نمونهٔ تأییدشده‌ای نیست؛ ابتدا یک برگه را تأیید کنید."
            } else if (result.small) {
                // The run is allowed.  Saying so, with the real counts, is the
                // difference between "the app works" and "the app pretends".
                _message.value = "مجموعهٔ کوچک ساخته شد — ${DatasetBuilder.describe(result)}. " +
                    "اعداد آزمون در این اندازه نشانه‌اند، نه شاهد."
            } else {
                _message.value = "مجموعه آماده است — ${DatasetBuilder.describe(result)}"
            }
        }
    }

    /** Writes the built dataset to [uri] (the user picked the destination). */
    fun exportDataset(uri: Uri, appVersion: String, onDone: (String?) -> Unit) {
        val result = _dataset.value
        if (result == null) {
            onDone("اول مجموعه را بسازید.")
            return
        }
        viewModelScope.launch {
            _editorBusy.value = true
            val report = withContext(Dispatchers.IO) {
                runCatching {
                    val tmp = File(appCtx.cacheDir, "dataset-${System.currentTimeMillis()}.zip")
                    val summary = DatasetExporter.export(
                        out = tmp,
                        result = result,
                        appVersion = appVersion,
                        bytesOf = { s -> SampleStorage.readBytes(root, s.imagePath ?: "") }
                    )
                    appCtx.contentResolver.openOutputStream(uri)?.use { out ->
                        tmp.inputStream().use { it.copyTo(out) }
                    } ?: error("نوشتن فایل ممکن نشد")
                    tmp.delete()
                    "مجموعه برون‌بری شد: ${summary.samples} تصویر، ${summary.zipBytes / 1024} کیلوبایت"
                }.getOrElse { t ->
                    AppLog.add("آزمایشگاه: برون‌بری مجموعه ناموفق", t)
                    "برون‌بری ناموفق: ${t.message ?: t.javaClass.simpleName}"
                }
            }
            _editorBusy.value = false
            AppLog.add("آزمایشگاه: $report")
            onDone(report)
        }
    }

    // ---------------------------------------------- dataset lane (import)
    //
    // A dataset zip and a model zip are different objects and travel different
    // roads.  This section is the dataset road: it never installs anything, it
    // never touches the model registry, and it exists because 1.13.1 sent an
    // exported dataset into the ONNX installer and produced
    // "IllegalStateException: No .onnx file found in package".

    private val _datasetReport = MutableStateFlow<DatasetPackage.Report?>(null)
    val datasetReport: StateFlow<DatasetPackage.Report?> = _datasetReport.asStateFlow()

    /** Reads and validates a dataset zip.  Nothing is installed, nothing is copied. */
    fun inspectDataset(uri: Uri) {
        viewModelScope.launch {
            _editorBusy.value = true
            val outcome: Result<DatasetPackage.Report> = withContext(Dispatchers.IO) {
                val name = queryName(uri) ?: "dataset.zip"
                val tmp = File(appCtx.cacheDir, "inspect-${System.currentTimeMillis()}.zip")
                runCatching {
                    appCtx.contentResolver.openInputStream(uri)?.use { input ->
                        tmp.outputStream().use { input.copyTo(it) }
                    } ?: error("فایل باز نشد")
                    val kind = DatasetPackage.sniff(tmp)
                    when (kind) {
                        // The `when` yields the report itself, or throws with a
                        // message that says which lane the file belongs to — the
                        // enclosing runCatching turns that into a failure, so
                        // there is exactly one Result and no double wrapping.
                        DatasetPackage.Kind.DATASET -> {
                            val report = DatasetPackage.read(tmp)
                            AppLog.add("مجموعه: ${report.summaryFa()}")
                            report.problems.forEach { AppLog.add("مجموعه: ایراد — $it") }
                            report
                        }
                        DatasetPackage.Kind.MODEL -> throw IllegalStateException(
                            "این بسته یک «مدل» است، نه مجموعهٔ آموزش. برای نصب آن از " +
                                "«نصب مدل ONNX» استفاده کنید."
                        )
                        DatasetPackage.Kind.UNKNOWN -> throw IllegalStateException(
                            "این بسته نه مجموعهٔ آموزش است و نه مدل: نه manifest.json و " +
                                "samples.jsonl دارد، نه فایل .onnx. محتوای آن: " +
                                DatasetPackage.entryNames(tmp).joinToString("، ").ifBlank { "(خالی)" }
                        )
                    }
                }.also { runCatching { tmp.delete() } }
            }
            _editorBusy.value = false
            outcome.fold(
                onSuccess = { report ->
                    _datasetReport.value = report
                    _message.value = when {
                        !report.trainable -> "این مجموعه برای آموزش آماده نیست: " + report.problems.first()
                        report.small -> "مجموعه معتبر است ولی کوچک: ${report.summaryFa()}. " +
                            "آموزش اجرا می‌شود، ولی اعداد آزمون شاهد نیستند."
                        else -> "مجموعه معتبر است: ${report.summaryFa()}"
                    }
                },
                onFailure = { t ->
                    _datasetReport.value = null
                    _message.value = t.message ?: "بستهٔ مجموعه خوانده نشد."
                    AppLog.add("مجموعه: بررسی بسته ناموفق بود")
                }
            )
        }
    }

    fun clearDatasetReport() {
        _datasetReport.value = null
    }

    // ------------------------------------------- dataset lane (upload+train)

    private val uploader by lazy { DatasetUploader(appCtx) }
    private val _upload = MutableStateFlow<DatasetUploader.State?>(null)
    val upload: StateFlow<DatasetUploader.State?> = _upload.asStateFlow()
    private val _uploadSteps = MutableStateFlow<List<DatasetUploader.Step>>(emptyList())
    val uploadSteps: StateFlow<List<DatasetUploader.Step>> = _uploadSteps.asStateFlow()

    fun refreshUploadState() {
        viewModelScope.launch {
            _upload.value = withContext(Dispatchers.IO) { uploader.state() }
        }
    }

    fun uploadReadiness(): Pair<Boolean, String> = uploader.readiness()

    /**
     * The whole automatic lane, from the phone's side: build the dataset, zip it,
     * upload it, and start the training workflow.
     *
     * The samples are never removed — not after a success, and certainly not
     * before one.
     */
    fun uploadDataset(appVersion: String) {
        viewModelScope.launch {
            _editorBusy.value = true
            _uploadSteps.value = emptyList()
            val rows = withContext(Dispatchers.IO) { dao.all() }
            val samples = rows.map { it.toSample() }
            val hasImage: (TrainingSample) -> Boolean = { SampleStorage.exists(root, it.imagePath) }
            val result = withContext(Dispatchers.Default) {
                DatasetBuilder.build(samples, SplitConfig(), hasImage)
            }
            _dataset.value = result
            if (!result.ready) {
                _editorBusy.value = false
                _message.value = "هیچ نمونهٔ تأییدشده‌ای برای آموزش نیست."
                return@launch
            }
            val outcome = withContext(Dispatchers.IO) {
                uploader.upload(result, appVersion, { s -> SampleStorage.readBytes(root, s.imagePath ?: "") }) { step ->
                    _uploadSteps.value = _uploadSteps.value + step
                }
            }
            _editorBusy.value = false
            when (outcome) {
                is DatasetUploader.Outcome.Done -> {
                    _upload.value = outcome.state
                    _message.value = "مجموعه بارگذاری شد و آموزش در GitHub شروع شد. " +
                        "پس از پایان، در «مدیریت مدل‌ها» مدل تازه را بررسی کنید."
                }
                is DatasetUploader.Outcome.Failed -> {
                    _upload.value = outcome.state
                    _message.value = outcome.messageFa
                }
            }
            _upload.value = withContext(Dispatchers.IO) { uploader.state() }
        }
    }

    // ------------------------------------- visual correction workspace (1.16.0)
    //
    // Three jobs, deliberately separate all the way down to the function names:
    //   readCell()        runs the production OCR engine on one crop;
    //   saveCorrection()  stores a labelled sample (crop + prediction + label);
    //   refresh()         recounts the dataset.
    // Nothing here trains anything, and nothing here says the model improved.

    /** One cell of a detected grid, in page pixels. */
    data class CellBox(
        val row: Int,
        val col: Int,
        val x0: Int,
        val y0: Int,
        val x1: Int,
        val y1: Int,
        val labelFa: String
    ) {
        fun rect(): IntArray = intArrayOf(x0, y0, x1, y1)
        fun json(kind: String): String = Json.writeCompact(
            Json.obj(
                "kind" to kind, "row" to row, "col" to col,
                "x0" to x0, "y0" to y0, "x1" to x1, "y1" to y1
            )
        )
    }

    data class TableCells(
        val boxes: List<CellBox>,
        val rows: Int,
        val cols: Int,
        val seededFrom: String,
        val note: String
    )

    data class CellRead(
        val text: String?,
        val engine: String,
        val millis: Long,
        val category: SampleCategory
    )

    data class SavedCorrection(
        val id: Long,
        val text: String,
        val prediction: String?,
        val duplicateOf: String?
    )

    /** Rows of a detected table, in page pixels, for the overlay. */
    suspend fun detectCells(page: Gray): TableCells = withContext(Dispatchers.Default) {
        val session = buildLayoutSession(page)
        val rowsF = session.annotator.rows
        val colsF = session.annotator.cols
        val spans = session.annotator.cells
        val px = { f: Float, max: Int -> (f * (max - 1)).roundToInt().coerceIn(0, max - 1) }
        val boxes = spans.map { c ->
            val x0 = px(colsF[c.col0.coerceIn(0, colsF.size - 1)], page.w)
            val x1 = px(colsF[c.col1.coerceIn(0, colsF.size - 1)], page.w)
            val y0 = px(rowsF[c.row0.coerceIn(0, rowsF.size - 1)], page.h)
            val y1 = px(rowsF[c.row1.coerceIn(0, rowsF.size - 1)], page.h)
            CellBox(
                row = c.row0, col = c.col0,
                x0 = minOf(x0, x1), y0 = minOf(y0, y1),
                x1 = maxOf(x0, x1), y1 = maxOf(y0, y1),
                labelFa = "ردیف ${fa(c.row0 + 1)} · ستون ${fa(c.col0 + 1)}"
            )
        }.filter { it.x1 - it.x0 > 6 && it.y1 - it.y0 > 6 }
        AppLog.add(
            "کارگاه: ${boxes.size} خانه از ${rowsF.size - 1} ردیف × ${colsF.size - 1} ستون " +
                "(${session.seededFrom})"
        )
        TableCells(
            boxes = boxes,
            rows = rowsF.size - 1,
            cols = colsF.size - 1,
            seededFrom = session.seededFrom,
            note = session.note
        )
    }

    /**
     * Recognises one crop with the engine the app actually uses.
     *
     * The crop is taken from the rectified page at full resolution — not from the
     * downscaled preview — because a 9 px Persian digit cannot survive a preview.
     * The reading is returned together with the reader's name and the time it
     * took, both of which are written into the sample and the log.
     */
    suspend fun readCell(page: Gray, rect: IntArray, category: SampleCategory): CellRead =
        withContext(Dispatchers.Default) {
            val x0 = rect[0].coerceIn(0, page.w - 1)
            val y0 = rect[1].coerceIn(0, page.h - 1)
            val x1 = rect[2].coerceIn(x0 + 1, page.w)
            val y1 = rect[3].coerceIn(y0 + 1, page.h)
            val started = System.currentTimeMillis()
            val result = runCatching {
                val crop = ImageOps.crop(page, x0, y0, x1, y1)
                val engine = (appCtx as FormOcrApp).engine()
                val reading = engine.readRegion(crop, category)
                CellRead(
                    text = reading.text?.takeIf { it.isNotBlank() },
                    engine = reading.engine,
                    millis = System.currentTimeMillis() - started,
                    category = category
                )
            }.getOrElse { t ->
                AppLog.add("کارگاه: خواندن خانه ناموفق بود", t)
                CellRead(null, "none", System.currentTimeMillis() - started, category)
            }
            AppLog.add(
                "کارگاه: ${category.key} ${x1 - x0}×${y1 - y0} با ${result.engine} در " +
                    "${result.millis}ms → «${result.text ?: "خالی"}»"
            )
            result
        }

    /** Saves the page once per session so its crops can be traced back to it. */
    suspend fun persistPage(page: Gray, sessionId: String): String? = withContext(Dispatchers.IO) {
        runCatching { SampleStorage.savePng(root, page, "page-$sessionId").path }.getOrNull()
    }

    /**
     * Stores one correction as a real training sample.
     *
     * The crop is written as a PNG next to the other samples, and the row keeps
     * both texts: `prediction` (what the engine said) and `text` (what the human
     * typed).  A duplicate — same crop hash, same label — is not inserted twice,
     * but it is reported, because silently doing nothing looks like a lost save.
     */
    suspend fun saveCorrection(
        page: Gray,
        sessionId: String,
        rect: IntArray,
        prediction: String?,
        text: String,
        category: SampleCategory,
        source: String,
        cellJson: String,
        pagePath: String?
    ): Result<SavedCorrection> = withContext(Dispatchers.IO) {
        runCatching {
            val check = PersianNormalizer.check(text, category)
            require(check.ok) { check.problem ?: "متن معتبر نیست." }
            val crop = ImageOps.crop(
                page,
                rect[0].coerceIn(0, page.w - 1),
                rect[1].coerceIn(0, page.h - 1),
                rect[2].coerceIn(1, page.w),
                rect[3].coerceIn(1, page.h)
            )
            val name = "w${System.currentTimeMillis()}"
            val stored = SampleStorage.savePng(root, crop, name)
            val existing = dao.byGroup(sessionId)
                .firstOrNull { it.contentHash == stored.hash && it.text == check.canonical }
            if (existing != null) {
                return@runCatching SavedCorrection(
                    existing.id, existing.text, existing.prediction,
                    duplicateOf = "نمونهٔ یکسان از قبل وجود دارد (شناسهٔ ${fa(existing.id.toInt())})."
                )
            }
            val id = dao.insert(
                TrainingSampleEntity(
                    text = check.canonical,
                    category = category.key,
                    groupId = sessionId,
                    imagePath = stored.path,
                    verified = true,
                    contentHash = stored.hash,
                    note = if (prediction.isNullOrBlank() || prediction == check.canonical) null
                    else "پیش‌بینی موتور: $prediction",
                    source = source,
                    prediction = prediction,
                    cellBox = cellJson,
                    pagePath = pagePath
                )
            )
            refresh()
            SavedCorrection(id, check.canonical, prediction, null)
        }
    }

    /** Corrections already made on this page, so a saved cell can be revisited. */
    suspend fun correctionsFor(sessionId: String): List<TrainingSampleEntity> =
        withContext(Dispatchers.IO) { runCatching { dao.byGroup(sessionId) }.getOrDefault(emptyList()) }

    /** Edits a saved label; the original prediction is left untouched. */
    fun relabel(sampleId: Long, text: String, category: SampleCategory, onDone: (String) -> Unit) {
        viewModelScope.launch {
            val check = PersianNormalizer.check(text, category)
            if (!check.ok) {
                onDone(check.problem ?: "متن معتبر نیست.")
                return@launch
            }
            withContext(Dispatchers.IO) { runCatching { dao.setTextAndVerify(sampleId, check.canonical) } }
            refresh()
            onDone("برچسب ویرایش شد: ${check.canonical}")
        }
    }

    /** How many samples carry a prediction, and how many the engine already got right. */
    data class PredictionStats(val withPrediction: Int, val agreed: Int, val total: Int)

    private val _predictionStats = MutableStateFlow(PredictionStats(0, 0, 0))
    val predictionStats: StateFlow<PredictionStats> = _predictionStats.asStateFlow()

    fun refreshPredictionStats() {
        viewModelScope.launch {
            _predictionStats.value = withContext(Dispatchers.IO) {
                runCatching {
                    PredictionStats(dao.predictedCount(), dao.agreedCount(), dao.totalCount())
                }.getOrDefault(PredictionStats(0, 0, 0))
            }
        }
    }

    /** Reopens a page that was imported in an earlier session. */
    suspend fun loadPageFromFile(relativePath: String): LayoutPage? = withContext(Dispatchers.IO) {
        val generation = labGeneration()
        runCatching {
            val gray = SampleStorage.load(root, relativePath) ?: return@withContext null
            ownLabPage(gray, generation)
        }.getOrNull()
    }

    // --------------------------------------------- model delivery (updates)

    private val updater by lazy { ModelUpdater(appCtx) }

    sealed class UpdateState {
        object Idle : UpdateState()
        data class Checking(val message: String) : UpdateState()
        data class Available(
            val entry: ModelIndex.Entry,
            val installed: String?,
            val messageFa: String
        ) : UpdateState()
        data class UpToDate(val messageFa: String) : UpdateState()
        data class Working(val steps: List<ModelUpdater.Step>) : UpdateState()
        data class Done(
            val messageFa: String,
            val promoted: Boolean,
            val reasons: List<String>
        ) : UpdateState()
        data class Failed(val messageFa: String) : UpdateState()
    }

    private val _update = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val update: StateFlow<UpdateState> = _update.asStateFlow()

    /** Asks GitHub whether a newer *validated* model exists.  Read-only. */
    fun checkModelUpdate(silent: Boolean = false) {
        viewModelScope.launch {
            if (!silent) _update.value = UpdateState.Checking("در حال خواندن فهرست مدل‌ها…")
            // updater.check() is already a Result; wrapping it again would make the
            // success branch a Result and silently lose every field below.
            val result: Result<ModelUpdater.Check> = withContext(Dispatchers.IO) { updater.check() }
            result.fold(
                onSuccess = { check ->
                    _update.value = if (check.updateAvailable && check.latest != null) {
                        UpdateState.Available(
                            entry = check.latest,
                            installed = check.installed?.version,
                            messageFa = check.messageFa
                        )
                    } else {
                        UpdateState.UpToDate(check.messageFa)
                    }
                    if (!silent) _message.value = check.messageFa
                },
                onFailure = { t ->
                    val text = t.message ?: "بررسی به‌روزرسانی ناموفق بود."
                    _update.value = UpdateState.Failed(text)
                    if (!silent) _message.value = text
                    AppLog.add("مدل: بررسی به‌روزرسانی ناموفق", t)
                }
            )
        }
    }

    /** Downloads, verifies and installs the model the last check found. */
    fun installLatestModel() {
        val available = _update.value as? UpdateState.Available ?: run {
            _message.value = "اول به‌روزرسانی را بررسی کنید."
            return
        }
        viewModelScope.launch {
            _update.value = UpdateState.Working(emptyList())
            val outcome = withContext(Dispatchers.IO) {
                // Named argument: install()'s last parameter is the retry policy,
                // so a bare trailing lambda would be taken as a Retry.
                updater.install(
                    available.entry,
                    onStep = { step ->
                        val current = (_update.value as? UpdateState.Working)?.steps.orEmpty()
                        _update.value = UpdateState.Working(current + step)
                    }
                )
            }
            when (outcome) {
                is ModelUpdater.Outcome.Installed -> {
                    _update.value = UpdateState.Done(
                        messageFa = if (outcome.promoted) {
                            "مدل «${outcome.card.name}» نصب و فعال شد."
                        } else {
                            "مدل «${outcome.card.name}» نصب شد ولی دروازهٔ ارتقا آن را فعال نکرد."
                        },
                        promoted = outcome.promoted,
                        reasons = outcome.reasonsFa
                    )
                    _message.value = (_update.value as UpdateState.Done).messageFa
                }
                is ModelUpdater.Outcome.Failed -> {
                    _update.value = UpdateState.Failed(outcome.messageFa)
                    _message.value = outcome.messageFa
                }
            }
            refreshModels()
        }
    }

    // -------------------------------------------------------------- models

    private val _importReport = MutableStateFlow(ModelImportReport())
    val importReport: StateFlow<ModelImportReport> = _importReport.asStateFlow()

    private val _registry = MutableStateFlow(RegistryState())
    val registry: StateFlow<RegistryState> = _registry.asStateFlow()

    fun refreshModels() {
        viewModelScope.launch {
            _registry.value = withContext(Dispatchers.IO) { ModelStore.load(modelsDir) }
        }
    }

    fun activatePrivateDigits(id: String) {
        viewModelScope.launch {
            val next = withContext(Dispatchers.IO) {
                ir.atieh.formocr.pipeline.training.PrivateDigitsExperiment.activate(
                    _registry.value, id, modelsDir, confirmed = true)
            }
            if (next == null) {
                _message.value = "فعال‌سازی رد شد؛ فایل یا نویسه‌ها با مدل عددی تأییدشده مطابقت ندارد."
                return@launch
            }
            val before = _registry.value
            try {
                withContext(Dispatchers.IO) {
                    ModelStore.update(modelsDir, next)
                    appCtx.engine().reloadDigitReader()
                }
                _registry.value = next
                _message.value = "مدل عددی آزمایشی فعال شد؛ آزمون فقط ۱۰ نمونه است. امکان پایان آزمایش و بازگشت وجود دارد."
            } catch (e: Exception) {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { ModelStore.update(modelsDir, before) }
                if (e is kotlinx.coroutines.CancellationException) throw e
                _message.value = "فعال‌سازی ناموفق بود؛ مدل قبلی حفظ شد."
            }
        }
    }

    fun stopPrivateDigits() {
        viewModelScope.launch {
            val before = _registry.value
            val next = ir.atieh.formocr.pipeline.training.PrivateDigitsExperiment.stop(before)
                ?: return@launch
            try {
                withContext(Dispatchers.IO) {
                    ModelStore.update(modelsDir, next)
                    appCtx.engine().reloadDigitReader()
                }
                _registry.value = next
                _message.value = "آزمایش عددی پایان یافت؛ خوانندهٔ قبلی بازگردانده شد."
            } catch (e: Exception) {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { ModelStore.update(modelsDir, before) }
                if (e is kotlinx.coroutines.CancellationException) throw e
                _message.value = "بازگشت ناموفق بود؛ دوباره تلاش کنید."
            }
        }
    }

    fun promoteModel(id: String) {
        val state = _registry.value
        when (val outcome = RegistryOps.promote(state, id)) {
            is PromotionOutcome.Promoted -> {
                viewModelScope.launch {
                    withContext(Dispatchers.IO) { ModelStore.update(modelsDir, outcome.state) }
                    _registry.value = outcome.state
                    AppLog.add("مدل: ${outcome.card.id} به‌عنوان مدل فعال انتخاب شد")
                    // A promotion that only takes effect after a restart is a
                    // promotion the user cannot see working.
                    val active = withContext(Dispatchers.IO) {
                        runCatching {
                                if (outcome.card.category == ModelCategory.DIGITS) appCtx.engine().reloadDigitReader()
                                else appCtx.engine().reloadTextReader()
                            }
                            .getOrElse { "?" }
                    }
                    _message.value = "مدل «${outcome.card.name}» فعال شد. خواننده: $active"
                }
            }
            is PromotionOutcome.Blocked -> {
                _message.value = "ارتقا انجام نشد: " + outcome.decision.reasonsFa.joinToString(" ")
            }
        }
    }

    fun rollbackModel(category: ModelCategory) {
        if (category == ModelCategory.DIGITS && _registry.value.production(category)?.let {
                ir.atieh.formocr.pipeline.training.PrivateDigitsExperiment.matches(it)
            } == true) {
            stopPrivateDigits()
            return
        }
        when (val outcome = RegistryOps.rollback(_registry.value, category)) {
            is RollbackOutcome.RolledBack -> {
                viewModelScope.launch {
                    withContext(Dispatchers.IO) { ModelStore.update(modelsDir, outcome.state) }
                    _registry.value = outcome.state
                    AppLog.add("مدل: بازگشت به ${outcome.card.id} (${category.key})")
                    val active = withContext(Dispatchers.IO) {
                        runCatching {
                                if (category == ModelCategory.DIGITS) appCtx.engine().reloadDigitReader()
                                else appCtx.engine().reloadTextReader()
                            }
                            .getOrElse { "?" }
                    }
                    _message.value = "به نسخهٔ قبلی «${outcome.card.name}» برگشتیم. خواننده: $active"
                }
            }
            is RollbackOutcome.Nothing -> _message.value = outcome.messageFa
        }
    }

    /**
     * Import an ONNX model from storage.
     *
     * Nothing about the APK is required for this to work: the file can come from
     * a USB stick, a chat download or a trainer run on a laptop. Two shapes are
     * accepted, both from the SAF picker:
     *
     *  * a **zip** with `*.onnx`, optionally `*.txt` (charset), `model_card.json`
     *    and any vocab/config files the exporter wrote;
     *  * a **bare `.onnx`**, with the charset picked separately when the model
     *    needs one.
     *
     * The install is gated on [OnnxInspector]: the graph must parse, its input
     * and output must match the reader's contract, and it must *run* on this
     * phone producing finite logits of the declared shape. Anything else is
     * refused with the reason, before a single byte is copied into the registry —
     * "installed but never ran" was how a previous build reported success for a
     * model that could not recognise one character.
     */
    fun importModel(uri: Uri, charsetUri: Uri? = null) {
        viewModelScope.launch {
            _editorBusy.value = true
            _importReport.value = ModelImportReport(steps = listOf("خواندن فایل" to "در جریان…"))
            val report = withContext(Dispatchers.IO) {
                val steps = ArrayList<Pair<String, String>>(6)
                fun step(name: String, detail: String) {
                    steps.add(name to detail)
                    _importReport.value = ModelImportReport(steps = steps.toList())
                    AppLog.add("مدل: $name — $detail")
                }
                runCatching {
                    val tmpDir = File(appCtx.cacheDir, "model-import-${System.currentTimeMillis()}").apply { mkdirs() }
                    val name = queryName(uri) ?: "model.onnx"
                    // ---- what is this, before anything is unpacked ----------
                    // A dataset exported by this very app is a zip without an
                    // .onnx in it.  Until 1.14.0 this lane unpacked all of it and
                    // then threw "No .onnx file found in package", which told the
                    // user their dataset was a broken model.  Read the central
                    // directory first and refuse by name.
                    if (name.endsWith(".zip", ignoreCase = true) || looksZipped(uri)) {
                        val probe = File(appCtx.cacheDir, "probe-${System.currentTimeMillis()}.zip")
                        appCtx.contentResolver.openInputStream(uri)?.use { input ->
                            probe.outputStream().use { input.copyTo(it) }
                        }
                        val kind = DatasetPackage.sniff(probe)
                        if (kind == DatasetPackage.Kind.DATASET) {
                            val report = DatasetPackage.read(probe)
                            probe.delete()
                            AppLog.add("مدل: بستهٔ مجموعه به مسیر نصب مدل داده شد — رد شد")
                            error(
                                "این بسته یک «مجموعهٔ آموزش» است، نه مدل ONNX — " + report.summaryFa() +
                                    ". نصب مدل فقط از بستهٔ حاوی model.onnx انجام می‌شود. " +
                                    "برای آموزش خودکار، همین مجموعه را از «بارگذاری مجموعه» بفرستید."
                            )
                        }
                        probe.delete()
                    }
                    var onnx: File
                    var charset: File? = null
                    var cardFile: File? = null
                    if (name.endsWith(".zip", ignoreCase = true) || looksZipped(uri)) {
                        appCtx.contentResolver.openInputStream(uri)?.use { input ->
                            var entries = 0
                            java.util.zip.ZipInputStream(input.buffered()).use { zip ->
                                var entry = zip.nextEntry
                                while (entry != null) {
                                    if (!entry.isDirectory) {
                                        // A zip entry name is attacker-controlled: `..` would
                                        // write outside tmpDir.  The package is refused rather
                                        // than filtered, because a model whose weights were
                                        // quietly dropped would fail much later, and less clearly.
                                        val entryName = DatasetPackage.safeEntryName(entry.name, tmpDir)
                                            ?: error("بستهٔ مدل یک نام فایل نامعتبر دارد: ${entry.name}")
                                        File(tmpDir, entryName).outputStream().use { out -> zip.copyTo(out) }
                                        entries++
                                    }
                                    zip.closeEntry()
                                    entry = zip.nextEntry
                                }
                            }
                            step("باز کردن بسته", "$entries فایل استخراج شد")
                        } ?: error("فایل باز نشد")
                        val files = tmpDir.listFiles().orEmpty().toList()
                        val names = files.joinToString("، ") { it.name }.take(400)
                        AppLog.add("مدل: محتوای بسته — $names")
                        onnx = files.filter { it.name.endsWith(".onnx", true) }
                            .maxByOrNull { it.length() }
                            ?: error(
                                "در بسته هیچ فایل .onnx نبود. فایل‌های داخل بسته: " +
                                    (names.ifBlank { "(خالی)" })
                            )
                        charset = files.filter { it.name.endsWith(".txt", true) }
                            .firstOrNull { it.name.contains("charset", true) || it.name.contains("vocab", true) }
                            ?: files.firstOrNull { it.name.endsWith(".txt", true) }
                        cardFile = files.firstOrNull { it.name.equals("model_card.json", true) }
                            ?: files.firstOrNull { it.name.endsWith(".json", true) }
                    } else {
                        onnx = File(tmpDir, name.substringAfterLast('/').ifBlank { "model.onnx" })
                        appCtx.contentResolver.openInputStream(uri)?.use { input ->
                            onnx.outputStream().use { input.copyTo(it) }
                        } ?: error("فایل باز نشد")
                        step("خواندن فایل", "${onnx.length() / 1024} کیلوبایت")
                    }
                    charsetUri?.let { cs ->
                        val csName = queryName(cs) ?: "charset.txt"
                        val target = File(tmpDir, csName.substringAfterLast('/').ifBlank { "charset.txt" })
                        appCtx.contentResolver.openInputStream(cs)?.use { input ->
                            target.outputStream().use { input.copyTo(it) }
                        }
                        charset = target
                    }
                    if (onnx.length() < 1024) {
                        error("فایل ONNX خیلی کوچک است (${onnx.length()} بایت) — احتمالاً ناقص است")
                    }

                    step("بررسی ساختار", "در حال خواندن گراف…")
                    val graph = OnnxInspector.parse(onnx)
                    if (graph == null) {
                        step("بررسی ساختار", "نامعتبر")
                        error("فایل ONNX خوانده نشد؛ ساختار آن معتبر نیست یا ناقص است.")
                    }
                    step(
                        "بررسی ساختار",
                        "${graph.inputs.size} ورودی، ${graph.outputs.size} خروجی، ${graph.nodeCount} گره" +
                            (graph.opset?.let { "، opset $it" } ?: "")
                    )

                    val charsetLines = charset?.let { f ->
                        f.readLines().map { it.trimEnd('\r') }.filter { it.isNotEmpty() || it == " " }
                    }
                    step(
                        "قرارداد ورودی/خروجی",
                        graph.inputs.firstOrNull()?.let { "${it.name} ${it.shapeFa} ${it.typeFa}" } ?: "بدون ورودی"
                    )
                    val verified = OnnxInspector.verify(graph, onnx, charsetLines)
                    if (!verified.ok) {
                        step("اجرای آزمایشی", "ناموفق")
                        error(verified.structureErrorFa ?: verified.runErrorFa ?: "مدل قابل استفاده نیست")
                    }
                    step(
                        "اجرای آزمایشی",
                        "موفق — ${verified.outputFrames} فریم، ${verified.outputClasses} کلاس، ${verified.latencyMs} میلی‌ثانیه"
                    )

                    val parsed = ModelStore.fromCardText(
                        runCatching { cardFile?.readText() ?: "" }.getOrElse { "" },
                        fallbackName = onnx.nameWithoutExtension
                    )
                    val id = parsed.id.ifBlank { "local-" + System.currentTimeMillis() }
                    val card = parsed.copy(
                        id = id,
                        file = "$id.onnx",
                        charsetFile = charset?.let { "$id.charset.txt" },
                        status = ir.atieh.formocr.pipeline.training.ModelStatus.TRIAL,
                        notes = buildString {
                            append("از فایل خارجی نصب شد. ")
                            verified.notesFa.forEach { append(it).append(" · ") }
                            append("اجرای آزمایشی ${verified.latencyMs} میلی‌ثانیه.")
                        }
                    )
                    step("نصب در حافظهٔ داخلی", "در جریان…")
                    val next = ModelStore.install(modelsDir, _registry.value, card, onnx, charset)
                    _registry.value = next
                    tmpDir.deleteRecursively()
                    step("ثبت در فهرست مدل‌ها", "«${card.name}» به‌صورت آزمایشی")
                    "مدل «${card.name}» نصب و آزمایش شد؛ برای فعال‌شدن باید از دروازهٔ ارتقا بگذرد."
                }.getOrElse { t ->
                    AppLog.add("مدل: نصب ناموفق", t)
                    steps.add("نتیجه" to "ناموفق")
                    "نصب مدل ناموفق: ${t.message ?: t.javaClass.simpleName}"
                }
            }
            _editorBusy.value = false
            _importReport.value = ModelImportReport(
                steps = _importReport.value.steps + ("نتیجه" to report),
                finished = true
            )
            _message.value = report
        }
    }

    /** A readable file name for a SAF Uri, which does not carry one. */
    private fun queryName(uri: Uri): String? = runCatching {
        appCtx.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        }
    }.getOrNull()

    /** True when the stream starts with the zip magic, whatever the name says. */
    private fun looksZipped(uri: Uri): Boolean = runCatching {
        appCtx.contentResolver.openInputStream(uri)?.use { input ->
            val head = ByteArray(4)
            val read = input.read(head)
            read == 4 && head[0] == 0x50.toByte() && head[1] == 0x4B.toByte()
        } ?: false
    }.getOrDefault(false)

    /**
     * Removes a trial model and its files.
     *
     * A model in production is refused by [RegistryOps.discard] and the user is
     * told to roll back first: deleting the file the recogniser is currently
     * using would leave the app reading with a missing graph until restart.
     */
    fun deleteModel(id: String) {
        val state = _registry.value
        val card = state.models.firstOrNull { it.id == id }
        val next = RegistryOps.discard(state, id)
        if (card == null || next == null) {
            _message.value = if (card?.status == ir.atieh.formocr.pipeline.training.ModelStatus.PRODUCTION)
                "این مدل در حال استفاده است؛ اول «بازگشت به نسخهٔ قبل» را بزنید."
            else "این مدل پیدا نشد."
            return
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                ModelStore.update(modelsDir, next)
                runCatching { ModelStore.fileOf(modelsDir, card).delete() }
                runCatching { card.charsetFile?.let { File(modelsDir, it).delete() } }
            }
            _registry.value = next
            AppLog.add("مدل: «${card.name}» حذف شد")
            _message.value = "مدل «${card.name}» حذف شد."
        }
    }

    /** Promotion-gate preview for the UI: why a trial model is or is not eligible. */
    fun gateFor(id: String): PromotionGate.Decision? {
        val state = _registry.value
        val card = state.models.firstOrNull { it.id == id } ?: return null
        return PromotionGate.decide(card, state.production(card.category))
    }

    init {
        // Both loads, once, after every property above exists.
        refresh()
        refreshModels()
    }

    companion object {
        /** Persian digit rendering used by the UI. */
        fun fa(n: Int): String = PersianText.toPersianDigits(n.toString())
        fun fa(s: String): String = PersianText.toPersianDigits(s)
    }
}
