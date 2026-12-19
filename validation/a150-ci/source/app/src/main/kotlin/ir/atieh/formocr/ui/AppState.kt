package ir.atieh.formocr.ui

import android.app.Application
import androidx.room.withTransaction
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import ir.atieh.formocr.pipeline.AppLog
import ir.atieh.formocr.pipeline.OcrRunOwnership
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
import ir.atieh.formocr.data.TableGeometryStore
import ir.atieh.formocr.pipeline.OcrEngine
import ir.atieh.formocr.pipeline.ImageOps
import ir.atieh.formocr.pipeline.Perspective
import ir.atieh.formocr.pipeline.ScanMode
import ir.atieh.formocr.pipeline.run
import ir.atieh.formocr.pipeline.loadScannerBitmap
import ir.atieh.formocr.pipeline.ScanPipeline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withTimeoutOrNull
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

    private val _lastScanTrace = MutableStateFlow<List<Pair<String, String>>>(emptyList())

    /** Real stages/numbers of the most recent scan, for the settings screen. */
    val lastScanTrace: StateFlow<List<Pair<String, String>>> = _lastScanTrace.asStateFlow()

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

    // =====================================================================
    //  Scanner session (v1.5.0)
    // =====================================================================
    //
    //  The capture no longer goes straight to OCR.  It goes through
    //  [ScanPipeline] — measure, locate, snap corners, rectify at full
    //  resolution, choose the OCR input by measurement — and the user then
    //  sees *that result* before anything is recognised.  This is the whole
    //  point: on the device report, the camera photo that failed was a photo
    //  in which no page outline was found, and the app silently read the desk
    //  around the form.  A review step that shows the corrected page makes
    //  that failure visible instead of exporting it.

    /** One page of the current multi-page scan. */
    data class SessionPage(
        val index: Int,
        val file: java.io.File,
        val recordId: Long?,
        val label: String,
        val note: String
    )

    private val _pendingScan = MutableStateFlow<ScanPipeline.Result?>(null)
    val pendingScan: StateFlow<ScanPipeline.Result?> = _pendingScan.asStateFlow()

    /** Presentation mode for the pending page (never the OCR input). */
    private val _pendingMode = MutableStateFlow(ScanMode.SMART)
    val pendingMode: StateFlow<ScanMode> = _pendingMode.asStateFlow()

    /** The pending page rendered in [pendingMode], rotated for display. */
    private val _pendingDisplay = MutableStateFlow<Gray?>(null)
    val pendingDisplay: StateFlow<Gray?> = _pendingDisplay.asStateFlow()

    /** 0/90/180/270 applied on top of the pipeline's own upright decision. */
    private val _pendingRotation = MutableStateFlow(0)
    val pendingRotation: StateFlow<Int> = _pendingRotation.asStateFlow()

    /** Non-null while the pipeline runs; the Persian stage text. */
    private val _scanning = MutableStateFlow<String?>(null)
    val scanning: StateFlow<String?> = _scanning.asStateFlow()

    private val _sessionPages = MutableStateFlow<List<SessionPage>>(emptyList())
    val sessionPages: StateFlow<List<SessionPage>> = _sessionPages.asStateFlow()

    /** Where the pending page came from; also the record label. */
    private var pendingLabel: String = ""
    private var pendingAllowExtent: Boolean = true
    private var scannerContinuation: ((Long) -> Unit)? = null

    /**
     * Run the scan pipeline on a capture and show the result for review.
     *
     * @param hint the quad the live preview was tracking, in [gray] coordinates
     */
    /**
     * Guard that admits one scan at a time.
     *
     * Two presses, or a press and a gallery pick, used to start two pipelines
     * that each held a full-size page (the source, the rectified, the corrected
     * and the OCR copy -- 30 MB or more) at the same time.  On the phone that is
     * what turns a slow scan into a dead one: the heap fills, the collector runs
     * between every row, and the app looks frozen until it is killed.  A second
     * request is now refused with a log line rather than queued.
     */
    private val runs = OcrRunOwnership()

    /** How long a page may spend in the pipeline before the gate is released. */
    private val SCAN_TIMEOUT_MS = 60_000L

    /** The running scan, so «لغو» can actually cancel it rather than ignore it. */
    private var scanJob: Job? = null

    /**
     * The enhancement the user picked in processing settings.
     *
     * Unknown or missing values fall back to SMART, which is what every build
     * before this setting did, so an upgraded install behaves exactly as before
     * until the user changes it.
     */
    /** Modes that make sense as a stored page; AUTO belongs to the live preview. */
    private val presentModes = listOf(
        ScanMode.ORIGINAL, ScanMode.SMART, ScanMode.HIGH_CONTRAST,
        ScanMode.DOCUMENT, ScanMode.BLACK_WHITE
    )

    /** Options offered by the processing settings sheet, with their Persian names. */
    val presentModeOptions: List<ScanMode> get() = presentModes

    fun scanPresentMode(): ScanMode {
        val raw = appCtx.prefs.getString(FormOcrApp.PREF_ENHANCE_MODE, ScanMode.SMART.name)
        return runCatching { ScanMode.valueOf(raw ?: ScanMode.SMART.name) }.getOrDefault(ScanMode.SMART)
            .takeIf { it in presentModes } ?: ScanMode.SMART
    }

    fun setPresentMode(mode: ScanMode) {
        appCtx.prefs.edit().putString(FormOcrApp.PREF_ENHANCE_MODE, mode.name).apply()
        ir.atieh.formocr.pipeline.AppLog.add("تنظیمات: حالت نمایش/PDF = ${mode.labelFa}")
    }

    fun beginScan(gray: Gray, label: String, hint: DocumentDetector.Quad? = null, allowExtent: Boolean = true, manualQuad: Boolean = false): Boolean {
        val run = runs.acquire()
        if (run == null) {
            // Refusing silently is what made this look like a dead button: the
            // caller used to navigate to the review screen anyway and the user
            // saw an empty page with no explanation.  The caller is told so it
            // can say why, and stay where it is.
            ir.atieh.formocr.pipeline.AppLog.add("اسکن: یک اسکن در جریان است؛ درخواست تکراری نادیده گرفته شد")
            reportError("پردازش صفحهٔ قبلی هنوز تمام نشده است؛ چند لحظه صبر کنید و دوباره تلاش کنید.")
            return false
        }
        pendingLabel = label
        pendingAllowExtent = allowExtent
        scanJob = viewModelScope.launch {
            try {
            _scanning.value = "در حال پیدا کردن برگه و اصلاح پرسپکتیو…"
            // A page that never finishes used to hold `scanBusy` for the life of
            // the process: every later capture was refused, and the only cure
            // was to clear the app cache.  The timeout is the cure now.
            var timedOut = false
            val result = withTimeoutOrNull(SCAN_TIMEOUT_MS) {
                withContext(Dispatchers.Default) {
                    runCatching {
                        ScanPipeline.run(
                            gray,
                            hint = hint,
                            allowExtent = allowExtent,
                            presentMode = scanPresentMode(),
                            deskew = ir.atieh.formocr.pipeline.OpenCvDeskew::apply,
                            capturePage = if (manualQuad && hint != null && isQuadUsable(hint))
                                ir.atieh.formocr.pipeline.PageLocator.Page(hint, ir.atieh.formocr.pipeline.PageLocator.Source.HINT,
                                    "کادر دستی تأییدشده") else null,
                            isoCapture = manualQuad
                        )
                    }
                        .getOrElse { t ->
                            if (t is CancellationException) throw t
                            ir.atieh.formocr.pipeline.CrashLog.record("خط لولهٔ اسکن شکست خورد", t)
                            null
                        }
                }
            } ?: run { timedOut = true; null }
            currentCoroutineContext().ensureActive()
            runs.requireCurrent(run)
            _scanning.value = null
            if (result == null) {
                if (timedOut) {
                    ir.atieh.formocr.pipeline.AppLog.add(
                        "اسکن: پردازش پس از ${SCAN_TIMEOUT_MS / 1000} ثانیه لغو شد"
                    )
                    reportError(
                        "پردازش این صفحه بیش از ${SCAN_TIMEOUT_MS / 1000} ثانیه طول کشید و رها شد. " +
                            "دوباره تلاش کنید؛ اگر تکرار شد، تصویر را با نور بهتر بگیرید."
                    )
                } else {
                    reportError("آماده‌سازی اسکن ناموفق بود؛ از گالری یا دوربین دوباره تلاش کنید.")
                }
                return@launch
            }
            _pendingRotation.value = result.displayRotation
            _pendingScan.value = result
            // The trace is what the settings screen shows as evidence: the
            // stages this exact page went through, with their real numbers.
            _lastScanTrace.value = buildList {
                add("برگه" to "پیدا شد (${result.quadSource.labelFa})")
                add("برش و پرسپکتیو" to "${result.rectified.w}×${result.rectified.h}")
                add("چرخش نمایش" to if (result.displayRotation == 0) "۰ درجه" else "${result.displayRotation} درجه")
                add("ورودی OCR" to result.ocrLabel)
                add("کادر بریده" to if (result.clipped) "بله — لبه بیرون کادر بود" else "خیر")
                add("زمان" to "${result.elapsedMs} میلی‌ثانیه")
            }
            _pendingMode.value = ScanMode.SMART
            renderPending(run)
            } finally {
                runs.release(run)
            }
        }
        return true
    }

    /**
     * Invalidates publication and cancels the owned job.
     *
     * Two different dead ends end here: a pipeline that outlived its welcome,
     * and a review screen the user wants out of.  Whatever was running is
     * cancelled and the spinner is cleared. The lease stays occupied until
     * native work unwinds, so cancellation cannot admit overlapping OCR sessions.
     */
    fun abortScan() {
        val was = runs.invalidate()
        scanJob?.cancel()
        scanJob = null
        _progress.value = null
        _preview.value = null
        _scanning.value = null
        ir.atieh.formocr.pipeline.AppLog.add(
            if (was) "اسکن: لغو شد؛ پایان کار جاری در انتظار است" else "اسکن: لغو — چیزی در جریان نبود"
        )
    }

    /** Re-run the pipeline using corners the user pulled by hand. */
    fun rescanWithQuad(quad: DocumentDetector.Quad?) {
        val source = _pendingScan.value?.source ?: return
        if (quad == null || !isQuadUsable(quad)) {
            reportError("چهار گوشهٔ معتبر کاغذ را مشخص کنید؛ تصویر خام به OCR فرستاده نشد.")
            return
        }
        beginScan(source, pendingLabel, hint = quad, allowExtent = pendingAllowExtent, manualQuad = true)
    }

    /** Apply only to the exact pending source/rotation; obsolete work never updates UI. */
    fun applyEngineFrame(plan: ir.atieh.formocr.pipeline.EngineInputFrame) {
        val scan = _pendingScan.value ?: return
        val rotation = _pendingRotation.value
        val run = runs.acquire() ?: return
        scanJob = viewModelScope.launch {
            try {
                _scanning.value = "در حال اعمال کادر ورودی موتور…"
                val cropped = withContext(Dispatchers.Default) {
                    val original = if (rotation == 0) scan.rectified else ImageOps.rotateRightAngle(scan.rectified,rotation)
                    plan.render(original)
                }
                currentCoroutineContext().ensureActive()
                runs.requireCurrent(run)
                if (_pendingScan.value !== scan || _pendingRotation.value != rotation) return@launch
                // No geometry from the pre-crop frame is scaled onto this new frame.
                _pendingScan.value = scan.copy(rectified=cropped,corrected=cropped,ocr=cropped,
                    ocrLabel="کادر تأییدشدهٔ ورودی موتور",displayRotation=0,
                    notes=scan.notes + "کادر ورودی موتور با تأیید کاربر اعمال شد")
                _pendingRotation.value=0
                _pendingDisplay.value=cropped
                _pendingMode.value=ScanMode.ORIGINAL
                AppLog.add("کادر موتور: ${plan.sourceWidth}x${plan.sourceHeight} -> ${cropped.w}x${cropped.h}؛ بدون بزرگ‌نمایی مصنوعی")
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                if (_pendingScan.value === scan) reportError("اعمال کادر ناموفق بود؛ تصویر قبلی حفظ شد.")
                AppLog.add("کادر موتور ناموفق",e)
            } finally {
                if (runs.isCurrent(run)) _scanning.value=null
                runs.release(run)
            }
        }
    }

    fun setPendingMode(mode: ScanMode) {
        if (_pendingMode.value == mode) return
        _pendingMode.value = mode
        viewModelScope.launch { renderPending() }
    }

    /** Rotate the pending page a quarter turn clockwise. */
    fun rotatePending() {
        if (runs.isBusy()) abortScan()
        _pendingRotation.value = (_pendingRotation.value + 90) % 360
        viewModelScope.launch { renderPending() }
    }

    fun clearPendingScan() {
        if (scannerContinuation != null) {
            scannerContinuation = null
            reportError("بازبینی دستهٔ اسکن لغو شد؛ صفحه‌های باقی‌مانده خوانده نشدند و باید دوباره انتخاب شوند.")
        }
        if (runs.isBusy()) abortScan()
        _pendingScan.value = null
        _pendingDisplay.value = null
        _pendingRotation.value = 0
        _sessionPages.value = emptyList()
    }

    /**
     * Render the pending page in [pendingMode] with the current rotation, off
     * the main thread.  Cache-free by design: a page is shown once and then
     * confirmed, so caching would only hold two 4 MB images per mode.
     */
    private suspend fun renderPending(run: OcrRunOwnership.Run? = null) {
        val scan = _pendingScan.value ?: return
        val mode = _pendingMode.value
        val rotation = _pendingRotation.value
        val rendered = withContext(Dispatchers.Default) {
            val base = if (mode == ScanMode.ORIGINAL) scan.rectified else {
                runCatching { ir.atieh.formocr.pipeline.Enhancer.present(scan.rectified, mode) }
                    .getOrElse { scan.rectified }
            }
            if (rotation == 0) base else ImageOps.rotateRightAngle(base, rotation)
        }
        currentCoroutineContext().ensureActive()
        if (run != null) runs.requireCurrent(run)
        if (_pendingScan.value !== scan || _pendingMode.value != mode || _pendingRotation.value != rotation) return
        _pendingDisplay.value = rendered
    }

    /**
     * Accept the pending page: OCR it, store the scan image, and add it to the
     * session so that several pages can become one PDF.
     */
    fun confirmScan(onDone: (Long?) -> Unit) {
        val scan = _pendingScan.value ?: run { onDone(null); return }
        if (scan.captureRequiresReview) {
            reportError("کادر کاغذ معتبر نیست؛ ابتدا گوشه‌ها را تنظیم کنید. تصویر خام خوانده نشد.")
            onDone(null)
            return
        }
        val label = pendingLabel
        val rotation = _pendingRotation.value
        val corrected = _pendingDisplay.value ?: scan.corrected
        val run = runs.acquire() ?: run { onDone(null); return }
        scanJob = viewModelScope.launch {
            try {
                _progress.value = Progress(stage = "آماده‌سازی صفحه")
                // Keep original evidence for storage; OcrEngine builds a separate
                // native adaptive-threshold copy immediately before cell extraction.
                val ocrPage = withContext(Dispatchers.Default) {
                    if (rotation == 0) scan.rectified else ImageOps.rotateRightAngle(scan.rectified, rotation)
                }
                // The page image kept for the session PDF: the corrected version,
                // which is what the user approved on screen.
                val file = withContext(Dispatchers.IO) {
                    runCatching { ImageLoader.saveJpeg(appCtx, corrected, "scan_${System.currentTimeMillis()}.jpg") }
                        .getOrNull()
                }
                runs.requireCurrent(run)
                currentCoroutineContext().ensureActive()
                if (_pendingScan.value !== scan || _pendingRotation.value != rotation) {
                    throw CancellationException("Pending page changed during preparation")
                }
                runs.release(run)
                process(ocrPage, label, alreadyRectified = true) { id ->
                    // A failed reading keeps the page on screen: the corners can
                    // still be adjusted and the page retried, which is exactly what
                    // the old flow got wrong by dropping the user on the home
                    // screen with a banner.
                    if (id != null) {
                        if (file != null) {
                            _sessionPages.value = _sessionPages.value + SessionPage(
                                index = _sessionPages.value.size + 1,
                                file = file,
                                recordId = id,
                                label = label,
                                note = scan.summary()
                            )
                        }
                        _pendingScan.value = null
                        _pendingDisplay.value = null
                        _pendingRotation.value = 0
                    } else if (file != null) {
                        // The page image was written before OCR ran; drop it so a
                        // failed attempt does not leave orphans in filesDir.
                        runCatching { file.delete() }
                    }
                    val continuation = scannerContinuation
                    if (id != null && continuation != null) {
                        scannerContinuation = null
                        continuation(id)
                    } else onDone(id)
                }
            } finally {
                runs.release(run)
            }
        }
    }

    /** Write the session's pages as one multipage PDF into a user-picked Uri. */
    suspend fun exportSessionPdf(uri: android.net.Uri) = withContext(Dispatchers.IO) {
        val files = _sessionPages.value.map { it.file }
        if (files.isEmpty()) throw IllegalStateException("صفحه‌ای برای خروجی نیست")
        appCtx.contentResolver.openOutputStream(uri)?.use { out ->
            ir.atieh.formocr.pipeline.ScanPdf.writeFiles(files, out)
        } ?: error("cannot open output stream")
    }

    /** Share the session PDF through the system sheet. */
    suspend fun shareSessionPdf() = withContext(Dispatchers.IO) {
        val files = _sessionPages.value.map { it.file }
        if (files.isEmpty()) throw IllegalStateException("صفحه‌ای برای خروجی نیست")
        ir.atieh.formocr.pipeline.ScanPdf.share(appCtx, files, "اسکن ${_sessionPages.value.size} صفحه")
    }

    fun clearSessionPages() {
        _sessionPages.value = emptyList()
    }

    fun removeSessionPage(index: Int) {
        _sessionPages.value = _sessionPages.value.filterNot { it.index == index }
    }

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
    /**
     * How much the stored page was shrunk when it was decoded for the viewer.
     *
     * The cell rectangles in the database are in the stored page's own pixel
     * space.  Reopening a record decodes the JPEG to a working width
     * (CaptureBudget), so the two spaces differ by this factor and every overlay
     * drawn without it lands on the wrong rows — the reported "eye on row 1
     * highlights row 3".  It is measured from the decoded size against the file's
     * real size, never guessed and never a fixed offset.
     */
    private val _openImageScale = MutableStateFlow(1f)
    val openImageScale: StateFlow<Float> = _openImageScale.asStateFlow()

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
        // A previous record/mode may have finished rendering after navigation.
        if (_openImage.value !== src || _scanMode.value != mode) return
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
    data class PreviewRequest(val page: Gray, val label: String, val rectified: Boolean, val done: (Long?) -> Unit)
    private val _preview = MutableStateFlow<PreviewRequest?>(null)
    val preview = _preview.asStateFlow()

    fun discardPreview() {
        _preview.value = null
        _progress.value = null
        clearPendingScan()
    }

    fun sendPreview(page: Gray) {
        val request = _preview.value ?: return
        _preview.value = null
        processNow(page, request.label, request.rectified, request.done)
    }

    fun process(gray: Gray, sourceLabel: String, alreadyRectified: Boolean = false, onDone: (Long?) -> Unit) {
        if (appCtx.prefs.getBoolean("scan_preview_enabled", true)) {
            if (_preview.value != null || runs.isBusy()) { onDone(null); return }
            _progress.value = null
            _preview.value = PreviewRequest(gray, sourceLabel, alreadyRectified, onDone)
        } else processNow(gray, sourceLabel, alreadyRectified, onDone)
    }

    private fun processNow(gray: Gray, sourceLabel: String, alreadyRectified: Boolean, onDone: (Long?) -> Unit) {
        // Same single-flight rule as beginScan: two OCR jobs at once means two
        // deskewed pages, two sets of grid masks and two engine passes alive in
        // the same heap.  Refusing the second is what keeps a pressed-twice
        // button from looking like a frozen app.
        val run = runs.acquire()
        if (run == null) {
            ir.atieh.formocr.pipeline.AppLog.add("پردازش: یک پردازش در جریان است؛ درخواست تکراری نادیده گرفته شد")
            // The caller always gets an answer: a chained multi-page import that
            // silently stopped waiting would look like a frozen screen.
            onDone(null)
            return
        }
        scanJob = viewModelScope.launch {
            var id: Long? = null
            try {
                id = recognizeAndStore(gray, sourceLabel, alreadyRectified, run)
            } finally {
                // The gate is released *before* the callback runs, so a caller
                // that chains another page from inside `onDone` (the document SDK
                // multi-page import does exactly that) is not refused as a
                // "duplicate request".
                runs.release(run)
            }
            currentCoroutineContext().ensureActive()
            onDone(id)
        }
    }

    /**
     * The body of [process], without the gate or the callback.
     *
     * Split out so that a multi-page scanner result can be recognised page by
     * page under one gate instead of racing the single-flight check.
     */
    private suspend fun recognizeAndStore(
        gray: Gray,
        sourceLabel: String,
        alreadyRectified: Boolean,
        run: OcrRunOwnership.Run
    ): Long? {
        runs.requireCurrent(run)
        currentCoroutineContext().ensureActive()
        _progress.value = Progress(stage = "آماده‌سازی موتور OCR")
        ir.atieh.formocr.pipeline.AppLog.add("شروع پردازش ($sourceLabel), فریم=${gray.w}x${gray.h}")
        try {
            // Similarity locates candidates; only exact pixel/frame identity grants
            // automatic confirmation. Legacy annotations remain usable candidates.
            val match = withContext(Dispatchers.IO) {
                TableGeometryStore.matchForRecognition(appCtx.filesDir, gray)
            }
            runs.requireCurrent(run)
            val snapshot = (match as? TableGeometryStore.RecognitionMatch.Exact)?.snapshot
            if (match is TableGeometryStore.RecognitionMatch.TemplateCandidate) {
                ir.atieh.formocr.pipeline.AppLog.add("هندسه: نامزد قالب ${match.storedId}؛ تأیید دقیق این صفحه نیست")
            }
            val evidenceRunId = java.util.UUID.randomUUID().toString()
            val outcome = withContext(Dispatchers.Default) {
                ir.atieh.formocr.safety.EvidenceCapture.run(appCtx.database,evidenceRunId,
                    ir.atieh.formocr.safety.EvidenceCapture.gray(gray),
                    "inputGray-not-camera-original; alreadyRectified=$alreadyRectified; label=$sourceLabel") {
                appCtx.engine().process(
                    gray,
                    alreadyRectified = alreadyRectified,
                    geometrySnapshot = snapshot
                )
                }
            }
            runs.requireCurrent(run)
            currentCoroutineContext().ensureActive()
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
                        if (t is CancellationException) throw t
                        ir.atieh.formocr.pipeline.AppLog.add("آزمون خودکار موتور ناموفق", t)
                        ir.atieh.formocr.pipeline.CrashLog.record("آزمون خودکار موتور ناموفق", t)
                        emptyList()
                    }
                }
                runs.requireCurrent(run)
                currentCoroutineContext().ensureActive()
                val broken = engineOk.filter { !it.ok }
                val engineBlock = if (broken.isEmpty()) "" else
                    "\n\n⚠ موتور OCR روی این گوشی کار نمی‌کند:\n" +
                        broken.joinToString("\n") { "• ${it.name}: ${it.detail}" }
                engineOk.forEach {
                    ir.atieh.formocr.pipeline.AppLog.add(
                        "آزمون موتور: ${it.name}=${if (it.ok) "سالم" else "خراب"} (${it.detail})"
                    )
                }
                // The one sentence the user is asked to act on, verbatim and
                // first.  The bullets below explain *how*; the trace above in
                // AppLog carries the numbers (rows found, columns, scale) for a
                // report.  A refusal without a reason was the complaint this
                // answers.
                _progress.value = Progress(
                    stage = "تشخیص جدول", finished = true,
                    error = (ir.atieh.formocr.pipeline.TABLE_NOT_FOUND_FA + "\n" +
                        "• صفحه را صاف و موازی دوربین بگیرید (کجی بیش از ۲ درجه جدول را خراب می‌کند)\n" +
                        "• کل جدول، با حاشیه، داخل کادر باشد\n" +
                        "• نور یکنواخت باشد و سایه روی جدول نیفتد" + engineBlock)
                )
                return null
            }
            _progress.value = Progress(stage = "ذخیرهٔ نتیجه", finished = false)

            val doc = outcome.document
            val resultFrame = withContext(Dispatchers.Default) {
                ir.atieh.formocr.pipeline.GeometryFrame.of(outcome.page)
            }
            runs.requireCurrent(run)
            check(outcome.geometrySnapshot.matches(resultFrame, doc.geometry)) { "OCR result frame/revision mismatch" }
            // Store the rectified page as the record photograph: the cell
            // rectangles in the database are in this frame, so the review
            // overlay and the PDF embed line up with what the detector saw.
            val imageFile = withContext(Dispatchers.IO) {
                ImageLoader.saveJpeg(appCtx, outcome.page, "page_${System.currentTimeMillis()}.jpg")
            }
            ir.atieh.formocr.pipeline.AppLog.add("Scan: saved page image to ${imageFile.absolutePath}")
            runs.requireCurrent(run)
            currentCoroutineContext().ensureActive()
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
                engineNotes = buildNotes(doc, outcome.diagnostics, uncertain) +
                    " | run=${run.id} geometry=${outcome.geometrySnapshot.revision} preparation=${outcome.preparation}",
                modelTag = "${doc.meta.digitModel} / ${doc.meta.textModel}"
            )
            val id = withContext(Dispatchers.IO) {
                appCtx.database.withTransaction {
                    runs.requireCurrent(run)
                    currentCoroutineContext().ensureActive()
                    check(outcome.geometrySnapshot.matches(resultFrame, doc.geometry)) { "OCR geometry mutated before persistence" }
                    val saved = dao.save(record, cells)
                    appCtx.database.captureDao().link(ir.atieh.formocr.safety.CaptureLink(evidenceRunId,saved))
                    for(c in dao.cells(saved)) appCtx.database.safetyDao().observation(ir.atieh.formocr.safety.RawObservation(
                        "$evidenceRunId/final-${c.id}",saved,c.id,"final-suggestion-NOT-engine-output",null,null,null,c.rawText,c.ocrConfidence?:c.confidence,System.currentTimeMillis(),
                        org.json.JSONObject().put("stage","FINAL_STORED_PROPOSAL").put("row",c.rowIndex).put("column",c.columnKey).put("normalized",c.normalizedText).put("rawYear",c.rawYear?:org.json.JSONObject.NULL).put("correctedYear",c.correctedYear?:org.json.JSONObject.NULL).put("suggestedDate",c.suggestedDate?:org.json.JSONObject.NULL).put("reasons",c.note?:"").toString()))
                    runs.requireCurrent(run)
                    currentCoroutineContext().ensureActive()
                    saved
                }
            }
            runs.requireCurrent(run)
            currentCoroutineContext().ensureActive()
            _progress.value = _progress.value?.copy(finished = true)
            return id
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            runs.requireCurrent(run)
            currentCoroutineContext().ensureActive()
            // Any failure lands here instead of killing the process, and the
            // full stack lands in crash-log.txt so the report names the frame.
            ir.atieh.formocr.pipeline.CrashLog.record("پردازش ناموفق ($sourceLabel)", t)
            _progress.value = Progress(
                stage = "خطا", finished = true,
                error = "${t.javaClass.simpleName}: ${t.message ?: t.javaClass.simpleName}\n" +
                    "(پشتهٔ کامل در گزارش تشخیص ثبت شد)"
            )
            return null
        }
    }

    /**
     * A multi-page result from the document SDK Document Scanner.
     *
     * The scanner has already found every sheet, cut it out, straightened the
     * perspective and applied its own enhancement, so the pages go in with
     * `alreadyRectified = true`: the app does not try to detect a sheet again
     * (there is no desk in the picture any more) and goes straight to measuring
     * the table inside the page.  Recognition is untouched — the same engine
     * stack, the same confidence, the same review screen as a photo.
     *
     * The *URIs* are passed in, not decoded images: each page is decoded inside
     * the loop, recognised, and its pixels become garbage before the next page
     * is read.  A ten-page scan therefore peaks at one page of pixels instead of
     * ten (a 2000x3000 page is 6 MB in this format; ten of them is a low-memory
     * kill on a mid-range phone).  A page that cannot be read does not stop the
     * rest, and the summary says how many were stored.
     */
    fun processScannerUris(
        uris: List<android.net.Uri>,
        label: String,
        onNeedsCrop: () -> Unit = {},
        onDone: (List<Long>) -> Unit
    ) {
        var run = runs.acquire() ?: run { onDone(emptyList()); return }
        scanJob = viewModelScope.launch {
            val ids = mutableListOf<Long>()
            try {
                for ((i, uri) in uris.withIndex()) {
                    if (i > 0) run = runs.advance(run)
                    runs.requireCurrent(run)
                    currentCoroutineContext().ensureActive()
                    _progress.value = Progress(stage = "آماده‌سازی صفحه", index = i + 1, total = uris.size)
                    val gray = withContext(Dispatchers.IO) {
                        try {
                            val bitmap = loadScannerBitmap(appCtx, uri)
                            try {
                                withContext(Dispatchers.Default) { ScanPipeline.run(bitmap) }
                            } finally { bitmap.recycle() }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (t: Throwable) {
                            ir.atieh.formocr.pipeline.AppLog.add("خواندن صفحه ناموفق", t)
                            null
                        }
                    }
                    runs.requireCurrent(run)
                    if (gray != null) {
                        if (gray.captureRequiresReview) {
                            // Keep the remaining URI queue, not decoded bitmaps. Resume only
                            // after this page has been manually rectified and stored.
                            val remaining = uris.drop(i + 1)
                            scannerContinuation = { confirmedId ->
                                val accepted = ids.toList() + confirmedId
                                if (remaining.isEmpty()) onDone(accepted)
                                else processScannerUris(remaining, label, onNeedsCrop) { rest ->
                                    onDone(accepted + rest)
                                }
                            }
                            pendingLabel = "$label ${i + 1}/${uris.size}"
                            pendingAllowExtent = true
                            _pendingScan.value = gray
                            _pendingRotation.value = gray.displayRotation
                            _pendingDisplay.value = gray.corrected
                            _pendingMode.value = ScanMode.SMART
                            _progress.value = null
                            runs.release(run)
                            onNeedsCrop()
                            return@launch
                        }
                        recognizeAndStore(gray.rectified, "$label ${i + 1}/${uris.size}", true, run)?.let { ids += it }
                    }
                }
                runs.requireCurrent(run)
                currentCoroutineContext().ensureActive()
            } finally { runs.release(run) }
            onDone(ids.toList())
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
        if (doc.geometry.columns.any { it.isGeneric } || !d.templateMatched) {
            sb.append(" | ⚠ قالب فرم تطبیق نکرد؛ ستون‌ها اندازه‌گیری‌شده‌اند و «تاریخ/کیلومتر» برچسب نمی‌شوند — همه را بازبینی کنید")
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
    private var openJob: Job? = null

    /** Load a record into the review state.  Failures are logged, not thrown. */
    fun open(id: Long) {
        openJob?.cancel()
        _openImage.value = null
        _displayImage.value = null
        _openImageScale.value = 1f
        displayMode = null
        openJob = viewModelScope.launch {
            try {
                val rec = withContext(Dispatchers.IO) { dao.record(id) }
                _openRecord.value = rec
                _openRecordId.value = id
                _openCells.value = withContext(Dispatchers.IO) { dao.cells(id) }
                val path = rec?.imagePath
                val loaded = withContext(Dispatchers.IO) {
                    if (path == null) null
                    else runCatching {
                        ImageLoader.fromStoredPage(
                            java.io.File(java.io.File(appCtx.filesDir, "pages"), path)
                        )
                    }.getOrElse { t ->
                        ir.atieh.formocr.pipeline.CrashLog.record("خواندن تصویر رکورد ناموفق", t)
                        null
                    }
                }
                // Decoding alone does not publish pixels to the Image tab.
                // Keep cell overlays in the stored page's coordinate system.
                _openImage.value = loaded?.gray
                _openImageScale.value = loaded?.let {
                    CellOverlayMath.pageToDecodedScale(it.originalWidth, it.gray.w).also { scale ->
                        ir.atieh.formocr.pipeline.AppLog.add(
                            "Review frame: stored=${it.originalWidth}x${it.originalHeight}, decoded=${it.gray.w}x${it.gray.h}, overlayScale=$scale")
                    }
                } ?: 1f
                if (path != null && loaded == null) {
                    ir.atieh.formocr.pipeline.AppLog.add("تصویر ذخیره‌شدهٔ رکورد $id خوانده نشد: $path")
                }
                displayMode = null
                _displayImage.value = loaded?.gray
                renderDisplay()
            } catch (cancelled: CancellationException) {
                throw cancelled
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
        openJob?.cancel()
        _openImageScale.value = 1f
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
                ir.atieh.formocr.safety.SafetyRepository((appCtx.applicationContext as FormOcrApp).database).correctLegacy(cell, newValue)
                _openCells.value = dao.cells(cell.recordId)
            }
        }
    }

    /** User-given name for a scan; null clears it and falls back to the label. */
    fun rename(id: Long, title: String?) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                dao.rename(id, title?.trim()?.takeIf { it.isNotBlank() })
                _openRecord.value = _openRecord.value?.takeIf { it.id != id } ?: dao.record(id)
            }
        }
    }

    /**
     * Shares one scan's page image through the system share sheet.
     *
     * The file is copied into cache/scans (the only directory FileProvider is
     * configured for) and sent as a content:// Uri, so the receiving app needs no
     * storage permission of its own.
     */
    /** Explicit JPEG export, independent of backup-tree grants and OCR text export. */
    suspend fun exportPageImage(id: Long, destination: android.net.Uri) = withContext(Dispatchers.IO) {
        val record = dao.record(id) ?: error("اسکن پیدا نشد")
        val name = record.imagePath ?: error("تصویر اسکن ذخیره نشده است")
        require(name == java.io.File(name).name)
        val source = java.io.File(java.io.File(appCtx.filesDir, "pages"), name)
        check(source.isFile) { "فایل تصویر اسکن پیدا نشد" }
        appCtx.contentResolver.openOutputStream(destination, "wt")?.use { output ->
            source.inputStream().use { it.copyTo(output) }
        } ?: error("نوشتن تصویر در مقصد ممکن نشد")
    }

    suspend fun sharePage(context: android.content.Context, id: Long): Boolean =
        withContext(Dispatchers.IO) {
            val rec = dao.record(id) ?: return@withContext false
            val name = rec.imagePath ?: return@withContext false
            val src = java.io.File(java.io.File(context.filesDir, "pages"), name)
            if (!src.isFile) return@withContext false
            val dir = java.io.File(context.cacheDir, "scans").apply { mkdirs() }
            val out = java.io.File(dir, "scan_${id}_${System.currentTimeMillis()}.jpg")
            src.copyTo(out, overwrite = true)
            val uri = androidx.core.content.FileProvider.getUriForFile(
                context, "${context.packageName}.fileprovider", out
            )
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "image/jpeg"
                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(
                android.content.Intent.createChooser(send, "اشتراک تصویر اسکن")
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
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
    if (q.x.size != 4 || q.y.size != 4 || q.x.any { !it.isFinite() } || q.y.any { !it.isFinite() }) return false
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
            val band = geometry.rowBands[row.index]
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
                    rawYear = v.rawYear ?: v.asDate()?.let { ir.atieh.formocr.pipeline.PersianText.toAsciiDigits(it).take(4).toIntOrNull() },
                    correctedYear = v.correctedYear,
                    suggestedDate = v.suggestedDate,
                    ocrConfidence = v.ocrConfidence,
                    gridRowIndex = row.index,
                    cellLeft = rect?.left?.toInt(),
                    cellTop = rect?.top?.toInt(),
                    cellRight = rect?.right?.toInt(),
                    cellBottom = rect?.bottom?.toInt(),
                    rowLeft = band?.left?.toInt(),
                    rowTop = band?.top?.toInt(),
                    rowRight = band?.right?.toInt(),
                    rowBottom = band?.bottom?.toInt()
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
