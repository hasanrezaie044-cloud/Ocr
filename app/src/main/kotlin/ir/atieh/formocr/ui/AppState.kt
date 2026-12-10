package ir.atieh.formocr.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import ir.atieh.formocr.FormOcrApp
import ir.atieh.formocr.data.Cell
import ir.atieh.formocr.data.Record
import ir.atieh.formocr.pipeline.FormDocument
import ir.atieh.formocr.pipeline.Gray
import ir.atieh.formocr.pipeline.DocumentDetector
import ir.atieh.formocr.pipeline.ImageLoader
import ir.atieh.formocr.pipeline.Enhancer
import ir.atieh.formocr.pipeline.OcrEngine
import ir.atieh.formocr.pipeline.Perspective
import ir.atieh.formocr.pipeline.ScanMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Single view model for the whole flow.
 *
 * Keeping one holder avoids the classic bug where the review screen and the
 * export operate on different copies of the same document.  Every mutation
 * goes through the database so nothing can drift.
 */
class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val appCtx get() = getApplication<FormOcrApp>()
    private val dao get() = appCtx.database.formDao()

    // ------------------------------------------------------------- home list
    private val _records = MutableStateFlow<List<Record>>(emptyList())
    val records: StateFlow<List<Record>> = _records.asStateFlow()

    init {
        viewModelScope.launch {
            dao.observeAll().collect { _records.value = it }
        }
    }

    // ------------------------------------------------------------ processing
    data class Progress(
        val stage: String,
        val index: Int = 0,
        val total: Int = 0,
        val finished: Boolean = false,
        val error: String? = null
    )

    private val _progress = MutableStateFlow<Progress?>(null)
    val progress: StateFlow<Progress?> = _progress.asStateFlow()

    /** The document currently open in the review screen. */
    private val _openRecordId = MutableStateFlow<Long?>(null)
    val openRecordId: StateFlow<Long?> = _openRecordId.asStateFlow()

    private val _openCells = MutableStateFlow<List<Cell>>(emptyList())
    val openCells: StateFlow<List<Cell>> = _openCells.asStateFlow()

    private val _openRecord = MutableStateFlow<Record?>(null)
    val openRecord: StateFlow<Record?> = _openRecord.asStateFlow()

    private val _openImage = MutableStateFlow<Gray?>(null)
    val openImage: StateFlow<Gray?> = _openImage.asStateFlow()

    /**
     * The mode the review screen is showing.
     *
     * Presentation only.  Changing it re-renders the page and never re-runs OCR,
     * because the reading was taken from the original -- see [ScanMode] and
     * [Enhancer].  Switching modes therefore cannot change a single number in
     * the document, which is the property that makes the feature safe to offer.
     */
    private val _scanMode = MutableStateFlow(ScanMode.SMART)
    val scanMode: StateFlow<ScanMode> = _scanMode.asStateFlow()

    /**
     * A captured photo waiting for the crop screen.
     *
     * The capture never goes straight to OCR: the user first sees the shot with
     * the detected page outline and can pull the four corners before anything
     * is recognised.  That is the CamScanner contract — the scan is confirmed,
     * not guessed — and it is where the "page came out skewed" class of
     * failures is actually fixable.
     */
    private val _pendingCapture = MutableStateFlow<Gray?>(null)
    val pendingCapture: StateFlow<Gray?> = _pendingCapture.asStateFlow()

    /** Where the pending capture came from (camera label or file name). */
    private val _pendingSource = MutableStateFlow("")
    val pendingSource: StateFlow<String> = _pendingSource.asStateFlow()

    fun setPendingCapture(gray: Gray, sourceLabel: String) {
        _pendingCapture.value = gray
        _pendingSource.value = sourceLabel
    }

    fun clearPendingCapture() {
        _pendingCapture.value = null
        _pendingSource.value = ""
    }

    /**
     * Confirms the crop and runs the pipeline on the result.
     *
     * [quad] is in the pending capture's coordinate frame; null means "keep the
     * whole frame", which is what happens when no page outline was found and
     * the user did not drag one out either.
     */
    fun confirmCrop(quad: DocumentDetector.Quad?, onDone: (Long?) -> Unit) {
        val pending = _pendingCapture.value ?: run { onDone(null); return }
        val label = _pendingSource.value
        viewModelScope.launch {
            // The warp is best-effort: a degenerate quad must never take the
            // process down.  On any failure the unwarped capture goes to the
            // pipeline, which still handles it (or fails with a banner).
            // A quad whose corners the user crossed (TL dragged past TR, a
            // bow-tie, collinear points) would warp into a folded page and the
            // grid detector would fail for a reason that has nothing to do with
            // the form.  Detect that here and fall back to the raw frame.
            val quadUsable = quad != null && isQuadUsable(quad)
            if (quad != null && !quadUsable) {
                ir.atieh.formocr.pipeline.AppLog.add("برش: کادر وارد شده غیرمقعر بود؛ از تصویر خام استفاده می‌شود")
            }
            val page = withContext(Dispatchers.Default) {
                if (quad == null || !quadUsable) {
                    pending
                } else {
                    try {
                        Perspective.rectify(pending, quad)?.let { Perspective.flattenLighting(it) } ?: pending
                    } catch (t: Throwable) {
                        ir.atieh.formocr.pipeline.CrashLog.record("برش صفحه (warp) شکست خورد؛ از تصویر خام استفاده می‌شود", t)
                        pending
                    }
                }
            }
            process(page, label, alreadyRectified = page !== pending, onDone = onDone)
            clearPendingCapture()
        }
    }

    /** Presentation image for [scanMode]; computed off the main thread. */
    private val _displayImage = MutableStateFlow<Gray?>(null)
    val displayImage: StateFlow<Gray?> = _displayImage.asStateFlow()

    private var displayMode: ScanMode? = null

    fun setScanMode(mode: ScanMode) {
        if (_scanMode.value == mode) return
        _scanMode.value = mode
        // Launched, not called: the enhancement runs on Dispatchers.Default and
        // takes a second on a full page, so it cannot occupy the click handler.
        viewModelScope.launch { renderDisplay() }
    }

    /**
     * Recompute the presentation image if the mode changed.
     *
     * Result is cached against [displayMode] so that tapping between tabs does
     * not re-run the background division over a 1700 px page each time.
     */
    private suspend fun renderDisplay() {
        val src = _openImage.value ?: return
        val mode = _scanMode.value
        if (displayMode == mode) return
        val rendered = withContext(Dispatchers.Default) {
            val t0 = System.currentTimeMillis()
            // Enhancement is presentation-only.  A failure here must never
            // kill the review screen the user is looking at — fall back to the
            // un-enhanced page and say so in the log.
            val out = runCatching { ir.atieh.formocr.pipeline.Enhancer.present(src, mode) }
                .getOrElse { t ->
                    ir.atieh.formocr.pipeline.CrashLog.record("نمایش پیشرفتهٔ صفحه (${mode.labelFa}) شکست خورد؛ تصویر خام نشان داده می‌شود", t)
                    src
                }
            val verdict = runCatching { ir.atieh.formocr.pipeline.Enhancer.checkForOcr(src, out) }
                .getOrNull()
            ir.atieh.formocr.pipeline.AppLog.add(
                "نمایش: ${mode.labelFa} در ${System.currentTimeMillis() - t0}ms " +
                    (if (verdict == null) "(ارزیابی ایمنی OCR ناموفق)"
                     else "(ایمن برای OCR=${if (verdict.safe) "بله" else "خیر"}، ${verdict.reason})")
            )
            out
        }
        displayMode = mode
        _displayImage.value = rendered
    }

    /**
     * Runs OCR on a picture and stores the result.
     *
     * The engine is invoked on [Dispatchers.Default] and the UI only ever sees
     * progress ticks, because a full page takes a second or two on a mid-range
     * phone and blocking the main thread there would ANR.
     */
    // alreadyRectified must stay before onDone: the two UI call sites pass
    // the callback as a trailing lambda, which only binds to a function-typed
    // LAST parameter (a Boolean there swallows the lambda and fails compile).
    fun process(gray: Gray, sourceLabel: String, alreadyRectified: Boolean = false, onDone: (Long?) -> Unit) {
        viewModelScope.launch {
            _progress.value = Progress(stage = "آماده‌سازی موتور OCR")
            ir.atieh.formocr.pipeline.AppLog.add("شروع پردازش ($sourceLabel), فریم=${gray.w}x${gray.h}")
            try {
                val outcome = withContext(Dispatchers.Default) {
                    appCtx.engine().process(gray, alreadyRectified = alreadyRectified)
                }
                if (outcome == null) {
                    // Before telling the user what to do about their photo,
                    // check that the *engines* work at all.  "Grid not found" and
                    // "Tesseract never loaded" look identical from the outside
                    // (empty document) but only one of them is the user's fault,
                    // and asking someone to re-shoot a perfectly good form
                    // because a library is missing is the worst possible answer.
                    val engineOk = withContext(Dispatchers.Default) {
                        runCatching {
                            ir.atieh.formocr.pipeline.SelfTest.run(appCtx.engine())
                        }.getOrElse { t ->
                            ir.atieh.formocr.pipeline.AppLog.add("آزمون خودکار موتور ناموفق", t)
                            ir.atieh.formocr.pipeline.CrashLog.record("آزمون خودکار موتور ناموفق", t)
                            emptyList()
                        }
                    }
                    val broken = engineOk.filter { !it.ok }
                    val engineBlock = if (broken.isEmpty()) "" else
                        "\n\n⚠ موتور OCR روی این گوشی کار نمی‌کند:\n" +
                            broken.joinToString("\n") { "• ${it.name}: ${it.detail}" }
                    engineOk.forEach {
                        ir.atieh.formocr.pipeline.AppLog.add(
                            "آزمون موتور: ${it.name}=${if (it.ok) "سالم" else "خراب"} (${it.detail})"
                        )
                    }
                    _progress.value = Progress(
                        stage = "تشخیص جدول", finished = true,
                        error = ("جدول فرم در تصویر پیدا نشد.\n" +
                            "• صفحه را صاف و موازی دوربین بگیرید (کجی بیش از ۲ درجه جدول را خراب می‌کند)\n" +
                            "• کل جدول، با حاشیه، داخل کادر باشد\n" +
                            "• نور یکنواخت باشد و سایه روی جدول نیفتد" + engineBlock)
                    )
                    onDone(null)
                    return@launch
                }
                _progress.value = Progress(stage = "ذخیرهٔ نتیجه", finished = false)

                val doc = outcome.document
                // Store the rectified page as the record photograph: the cell
                // rectangles in the database are in this frame, so the review
                // overlay and the PDF embed line up with what the detector saw.
                val imageFile = withContext(Dispatchers.IO) {
                    ImageLoader.saveJpeg(appCtx, outcome.page, "page_${System.currentTimeMillis()}.jpg")
                }
                val cells = doc.toCells()
                val uncertain = cells.count { it.uncertain }
                val record = Record(
                    capturedAt = System.currentTimeMillis(),
                    monthKey = doc.monthKeyOrNull(),
                    pageLabel = sourceLabel,
                    account = doc.header.account,
                    rowCount = doc.rows.size,
                    imagePath = imageFile.name,
                    gridConfidence = doc.meta.gridConfidence,
                    engineNotes = buildNotes(doc, outcome.diagnostics, uncertain),
                    modelTag = "${doc.meta.digitModel} / ${doc.meta.textModel}"
                )
                val id = withContext(Dispatchers.IO) { dao.save(record, cells) }
                _progress.value = _progress.value?.copy(finished = true)
                onDone(id)
            } catch (t: Throwable) {
                // Any failure lands here instead of killing the process, and the
                // full stack lands in crash-log.txt so the report names the frame.
                ir.atieh.formocr.pipeline.CrashLog.record("پردازش ناموفق ($sourceLabel)", t)
                _progress.value = Progress(
                    stage = "خطا", finished = true,
                    error = "${t.javaClass.simpleName}: ${t.message ?: t.javaClass.simpleName}\n" +
                        "(پشتهٔ کامل در گزارش تشخیص ثبت شد)"
                )
                onDone(null)
            }
        }
    }

    private fun buildNotes(
        doc: FormDocument,
        d: OcrEngine.Diagnostics,
        uncertain: Int
    ): String {
        val sb = StringBuilder()
        sb.append("ردیف‌های یافت‌شده: ").append(doc.rows.size)
        sb.append(" | ستون‌ها: ").append(d.columnsSeen)
        sb.append(" | تطابق خطوط جدول: ").append(d.ruleHits)
        sb.append(" | اعتماد شبکه: ").append("%.2f".format(d.gridConfidence))
        sb.append(" | نامطمئن: ").append(uncertain).append('/').append(doc.meta.totalFields)
        // Honesty line: when the sheet could not be cut out (the whole frame
        // was used as the page), the record says so instead of presenting the
        // result as a cleanly rectified scan.
        if (doc.geometry.columns.any { it.isGeneric }) {
            sb.append(" | ⚠ قالب فرم شناسایی نشد؛ مرز و نوع ستون‌ها را بررسی کنید")
        }
        if (!d.sheetFound) sb.append(" | ⚠ برگه از فریم جدا نشد؛ نتیجه از کل تصویر است")
        if (!d.digitModel) sb.append(" | مدل ارقام بارگذاری نشد: ").append(d.digitError ?: "?")
        if (!d.textEngine) sb.append(" | موتور متن بارگذاری نشد: ").append(d.textError ?: "?")
        return sb.toString()
    }

    fun clearProgress() {
        _progress.value = null
    }

    /**
     * Surface a failure that did not come from [process] -- a share-sheet import
     * that could not decode its file, for example.  It reuses the same progress
     * banner so the message appears where the user is already looking.
     */
    fun reportError(message: String) {
        _progress.value = Progress(stage = "خطا", finished = true, error = message)
    }

    // ---------------------------------------------------------------- review
    /** Load a record into the review state.  Failures are logged, not thrown. */
    fun open(id: Long) {
        viewModelScope.launch {
            try {
                val rec = withContext(Dispatchers.IO) { dao.record(id) }
                _openRecord.value = rec
                _openRecordId.value = id
                _openCells.value = withContext(Dispatchers.IO) { dao.cells(id) }
                val path = rec?.imagePath
                _openImage.value = withContext(Dispatchers.IO) {
                    if (path == null) null
                    else runCatching {
                        ImageLoader.fromFile(
                            java.io.File(java.io.File(appCtx.filesDir, "pages"), path)
                        )?.gray
                    }.getOrElse { t ->
                        ir.atieh.formocr.pipeline.CrashLog.record("خواندن تصویر رکورد ناموفق", t)
                        null
                    }
                }
                displayMode = null
                _displayImage.value = _openImage.value
                renderDisplay()
            } catch (t: Throwable) {
                ir.atieh.formocr.pipeline.CrashLog.record("باز کردن رکورد شماره $id ناموفق", t)
                _openRecord.value = null
                _openCells.value = emptyList()
                _openImage.value = null
                _displayImage.value = null
            }
        }
    }

    fun closeDocument() {
        _openRecordId.value = null
        _openRecord.value = null
        _openCells.value = emptyList()
        _openImage.value = null
        _displayImage.value = null
        displayMode = null
    }

    /** Persist a human correction.  The OCR [Cell.rawText] is untouched. */
    fun correct(cell: Cell, newValue: String?) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                dao.correct(cell.id, newValue?.takeIf { it.isNotBlank() }, System.currentTimeMillis())
                _openCells.value = dao.cells(cell.recordId)
            }
        }
    }

    fun deleteRecord(id: Long) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { dao.deleteRecord(id) }
        }
    }

    suspend fun search(q: String): List<Record> = withContext(Dispatchers.IO) {
        if (q.isBlank()) dao.allRecords() else dao.search(q)
    }

    suspend fun allCells(id: Long): List<Cell> = withContext(Dispatchers.IO) { dao.cells(id) }

    companion object {
        fun todayLabel(): String =
            SimpleDateFormat("yyyy/MM/dd", Locale.US).format(Date())
    }
}

/**
 * Cheap convexity test for a user-drawn quad.  All four turns must have the
 * same sign (a crossed or collapsed quad flips at least one).  Collinear
 * corners are rejected by the zero-length threshold.
 */
internal fun isQuadUsable(q: DocumentDetector.Quad): Boolean {
    var sign = 0
    for (i in 0 until 4) {
        val j = (i + 1) % 4
        val k = (i + 2) % 4
        val ex1 = q.x[j] - q.x[i]; val ey1 = q.y[j] - q.y[i]
        val ex2 = q.x[k] - q.x[j]; val ey2 = q.y[k] - q.y[j]
        val cross = ex1 * ey2 - ey1 * ex2
        if (kotlin.math.abs(cross) < 1e-3f) return false
        val s = if (cross > 0f) 1 else -1
        if (sign == 0) sign = s else if (sign != s) return false
    }
    // Area sanity: a near-zero page is a mis-tap, not a page.
    var area = 0.0
    for (i in 0 until 4) {
        val j = (i + 1) % 4
        area += q.x[i].toDouble() * q.y[j] - q.x[j].toDouble() * q.y[i]
    }
    return kotlin.math.abs(area) / 2.0 > 500.0
}

/** Convert an in-memory [FormDocument] into persistable [Cell] rows. */
fun FormDocument.toCells(): List<Cell> {
    val out = ArrayList<Cell>()
    for (row in rows) {
        for ((col, v) in row.fields) {
            val rect = geometry.cells["${row.index}:${col.key}"]
            out.add(
                Cell(
                    recordId = 0,
                    rowIndex = row.index,
                    columnKey = col.key,
                    rawText = v.raw,
                    normalizedText = v.normalized,
                    confidence = v.confidence,
                    uncertain = v.uncertain,
                    note = v.note,
                    cellLeft = rect?.left?.toInt(),
                    cellTop = rect?.top?.toInt(),
                    cellRight = rect?.right?.toInt(),
                    cellBottom = rect?.bottom?.toInt()
                )
            )
        }
    }
    return out
}

/** Best-effort Jalali month key ("1405/05") extracted from the date cells. */
fun FormDocument.monthKeyOrNull(): String? {
    val counts = HashMap<String, Int>()
    for (row in rows) {
        val d = row.fields.entries.firstOrNull { it.key.key == "date" }?.value?.asDate() ?: continue
        val key = d.take(7)
        counts[key] = (counts[key] ?: 0) + 1
    }
    return counts.maxByOrNull { it.value }?.key
}
