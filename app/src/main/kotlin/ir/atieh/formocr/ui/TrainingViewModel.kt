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
import ir.atieh.formocr.pipeline.PersianText
import ir.atieh.formocr.pipeline.layout.LayoutScorer
import ir.atieh.formocr.pipeline.training.DatasetBuilder
import ir.atieh.formocr.pipeline.training.DatasetExporter
import ir.atieh.formocr.pipeline.training.LayoutAnnotator
import ir.atieh.formocr.pipeline.training.LayoutAnnotationStore
import ir.atieh.formocr.pipeline.training.ModelCategory
import ir.atieh.formocr.pipeline.training.ModelStore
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
            val page = runCatching { ScanPipeline.run(upright, allowExtent = true) }.getOrNull()?.rectified
                ?: upright
            AppLog.add("آزمایشگاه: برگهٔ ویرایش ${page.w}x${page.h} (همان فریم OCR)")
            LayoutPage(page, page.previewBitmap(1600).asAndroidBitmap())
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
        val category = _editorCategory.value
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
    fun addCellSample(
        recordId: Long,
        imagePath: String?,
        cell: ir.atieh.formocr.data.Cell,
        correctedText: String
    ) {
        if (imagePath.isNullOrBlank()) {
            _message.value = "تصویر صفحه ذخیره نشده؛ نمونه ساخته نشد."
            return
        }
        if (cell.cellLeft == null || cell.cellTop == null || cell.cellRight == null || cell.cellBottom == null) {
            _message.value = "مختصات خانه ثبت نشده؛ نمونه ساخته نشد."
            return
        }
        val category = categoryFor(cell.columnKey)
        val check = PersianNormalizer.check(correctedText, category)
        if (!check.ok) {
            _message.value = check.problem
            return
        }
        viewModelScope.launch {
            val id = withContext(Dispatchers.IO) {
                val page = runCatching { File(root, imagePath).let { f -> ImageLoader.fromFile(f)?.gray } }
                    .getOrNull()
                if (page == null) {
                    AppLog.add("آزمایشگاه: خواندن تصویر صفحه برای نمونه ناموفق بود ($imagePath)")
                    return@withContext null
                }
                val crop = ImageOps.crop(
                    page,
                    cell.cellLeft!!, cell.cellTop!!, cell.cellRight!!, cell.cellBottom!!
                )
                val stored = runCatching {
                    SampleStorage.savePng(root, crop, "cell-${recordId}-${cell.rowIndex}-${cell.columnKey}")
                }.getOrNull()
                dao.insert(
                    TrainingSampleEntity(
                        text = correctedText,
                        category = category.key,
                        groupId = "record-$recordId",
                        imagePath = stored?.path,
                        verified = true,
                        contentHash = stored?.hash ?: "",
                        note = "اصلاح دستی خانهٔ ${cell.columnKey}",
                        source = "cell"
                    )
                )
            }
            if (id == null) {
                _message.value = "نمونه ذخیره نشد؛ تصویر صفحه در دسترس نبود."
            } else {
                AppLog.add("آزمایشگاه: خانهٔ ${cell.columnKey} ردیف ${cell.rowIndex} به نمونه‌ها اضافه شد")
                _message.value = "خانه به‌عنوان نمونهٔ آموزش ذخیره شد."
                refresh()
            }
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

    // -------------------------------------------------------------- models

    private val _registry = MutableStateFlow(RegistryState())
    val registry: StateFlow<RegistryState> = _registry.asStateFlow()

    fun refreshModels() {
        viewModelScope.launch {
            _registry.value = withContext(Dispatchers.IO) { ModelStore.load(modelsDir) }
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
                        runCatching { appCtx.engine().reloadTextReader() }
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
        when (val outcome = RegistryOps.rollback(_registry.value, category)) {
            is RollbackOutcome.RolledBack -> {
                viewModelScope.launch {
                    withContext(Dispatchers.IO) { ModelStore.update(modelsDir, outcome.state) }
                    _registry.value = outcome.state
                    AppLog.add("مدل: بازگشت به ${outcome.card.id} (${category.key})")
                    val active = withContext(Dispatchers.IO) {
                        runCatching { appCtx.engine().reloadTextReader() }
                            .getOrElse { "?" }
                    }
                    _message.value = "به نسخهٔ قبلی «${outcome.card.name}» برگشتیم. خواننده: $active"
                }
            }
            is RollbackOutcome.Nothing -> _message.value = outcome.messageFa
        }
    }

    /**
     * Imports a model produced by `tools/training/`.
     *
     * A zip with `model.onnx`, `charset.txt` (text models) and `model_card.json`
     * is what the trainer exports.  The card is installed as **trial**: it is
     * listed, evaluated and comparable, but the recogniser keeps using the
     * current model until [promoteModel] accepts it.
     */
    fun importModel(uri: Uri) {
        viewModelScope.launch {
            _editorBusy.value = true
            val report = withContext(Dispatchers.IO) {
                runCatching {
                    val tmpDir = File(appCtx.cacheDir, "model-import-${System.currentTimeMillis()}")
                    tmpDir.mkdirs()
                    appCtx.contentResolver.openInputStream(uri)?.use { input ->
                        java.util.zip.ZipInputStream(input.buffered()).use { zip ->
                            var entry = zip.nextEntry
                            while (entry != null) {
                                val name = entry.name.substringAfterLast('/')
                                if (name.isNotBlank() && !entry.isDirectory) {
                                    val target = File(tmpDir, name)
                                    target.outputStream().use { zip.copyTo(it) }
                                }
                                zip.closeEntry()
                                entry = zip.nextEntry
                            }
                        }
                    } ?: error("فایل باز نشد")
                    val onnx = tmpDir.listFiles()?.firstOrNull { it.name.endsWith(".onnx") }
                        ?: error("فایل onnx در بسته نبود")
                    val charset = tmpDir.listFiles()?.firstOrNull { it.name.endsWith(".txt") }
                    val cardFile = File(tmpDir, "model_card.json")
                    val parsed = ModelStore.fromCardText(
                        runCatching { cardFile.readText() }.getOrElse { "" },
                        fallbackName = onnx.nameWithoutExtension
                    )
                    val card = parsed.copy(
                        file = "${parsed.id}.onnx",
                        charsetFile = charset?.let { "${parsed.id}.charset.txt" },
                        status = ir.atieh.formocr.pipeline.training.ModelStatus.TRIAL
                    )
                    val next = ModelStore.install(modelsDir, _registry.value, card, onnx, charset)
                    tmpDir.deleteRecursively()
                    _registry.value = next
                    "مدل آزمایشی «${card.name}» نصب شد (CER ${card.cer ?: "?"})"
                }.getOrElse { t ->
                    AppLog.add("مدل: نصب ناموفق", t)
                    "نصب مدل ناموفق: ${t.message ?: t.javaClass.simpleName}"
                }
            }
            _editorBusy.value = false
            _message.value = report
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
