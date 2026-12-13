package ir.atieh.formocr.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController

object Routes {
    const val HOME = "home"
    const val SCANS = "scans"
    const val CAMERA = "camera"
    const val CROP = "crop"
    const val SCAN_REVIEW = "scan-review"
    const val REVIEW = "review/{id}"
    const val SETTINGS = "settings"
    const val DIAGNOSTICS = "diagnostics"
    const val TRAINING = "training"
    const val SAMPLE_EDITOR = "training/sample"
    const val MODELS = "training/models"
    const val LAYOUT_EDITOR = "training/layout"

    /** The visual correction workspace: detected cells, and three free regions. */
    const val CELL_WORKSPACE = "training/workspace?free={free}"

    fun cellWorkspace(freeRegions: Boolean) = "training/workspace?free=$freeRegions"

    fun review(id: Long) = "review/$id"
}

@Composable
fun FormOcrNavHost(
    nav: NavHostController = rememberNavController(),
    vm: AppViewModel = viewModel(),
    training: TrainingViewModel = viewModel()
) {
    val records by vm.records.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val openId by vm.openRecordId.collectAsStateWithLifecycle()
    val openCells by vm.openCells.collectAsStateWithLifecycle()
    val openRecord by vm.openRecord.collectAsStateWithLifecycle()
    val openImage by vm.openImage.collectAsStateWithLifecycle()
    val displayImage by vm.displayImage.collectAsStateWithLifecycle()
    val scanMode by vm.scanMode.collectAsStateWithLifecycle()
    val pendingCapture by vm.pendingCapture.collectAsStateWithLifecycle()
    val pendingScan by vm.pendingScan.collectAsStateWithLifecycle()
    val pendingDisplay by vm.pendingDisplay.collectAsStateWithLifecycle()
    val pendingMode by vm.pendingMode.collectAsStateWithLifecycle()
    val pendingRotation by vm.pendingRotation.collectAsStateWithLifecycle()
    val scanning by vm.scanning.collectAsStateWithLifecycle()
    val sessionPages by vm.sessionPages.collectAsStateWithLifecycle()
    val lastScanTrace by vm.lastScanTrace.collectAsStateWithLifecycle()
    val openImageScale by vm.openImageScale.collectAsStateWithLifecycle()
    // Exporting writes to a content:// Uri through the ContentResolver, so it
    // needs a Context -- and it is suspend, because the write is IO.  The
    // handlers below are click callbacks, which are not coroutines, so they
    // launch from a remembered scope.
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Every export writes through the user-picked Uri; a refused stream or a
    // full disk must not take the review screen down with it.
    fun export(label: String, block: suspend () -> Unit) = scope.launch {
        runCatching { block() }.onFailure { t ->
            ir.atieh.formocr.pipeline.CrashLog.record("خروجی $label ناموفق", t)
            vm.reportError("خروجی $label ناموفق بود: ${t.javaClass.simpleName}: ${t.message ?: ""}")
        }
    }
    /**
     * Every capture — camera or gallery — enters the scanner here.
     *
     * The old flow handed a camera frame straight to the OCR engine and only
     * offered the corner editor *after* the engine had already failed.  The
     * scan review screen in between is what turns "the app read the desk"
     * into "the app showed me the page it found, and I fixed it".
     */
    fun start(gray: ir.atieh.formocr.pipeline.Gray, label: String, hint: ir.atieh.formocr.pipeline.DocumentDetector.Quad?, fromCamera: Boolean) {
        // Navigate only when the scan was actually accepted.  Navigating
        // regardless is how a refused request turned into an empty review page
        // (and, from the user's side, into "the app is stuck").
        //
        // The extent fallback is allowed for *both* entries now.  It used to be
        // camera-only, on the theory that a gallery pick has paper all round —
        // but a photo of a sheet on a desk picked from the gallery is pixel-wise
        // the same photograph the camera would have taken, and refusing to crop
        // it sent the desk, the shadow and the page to the grid detector as one
        // image.  That is the reported failure: 14 invented columns, 287 cells,
        // one date.  The crop is not trusted blindly any more — ScanPipeline
        // validates it against the table inside it before use.
        if (vm.beginScan(gray, label, hint = hint, allowExtent = true)) {
            nav.navigate(Routes.SCAN_REVIEW)
        }
    }

    /**
     * Google ML Kit Document Scanner — the capture stage for «اسکن تازه».
     *
     * The scanner hands back enhanced, already-rectified JPEG pages (plus a PDF
     * copy of the same document).  The pages are handed to AppState as URIs — see
     * `processScannerUris` — which decodes one page at a time, recognises it and
     * releases it before the next, so the peak is one page of pixels.
     *
     * Nothing leaves the phone: the scanner runs inside Google Play Services on
     * the device, the result is a local file, and the app itself has no network
     * permission (the library's merged INTERNET node is removed in the manifest).
     */
    val scanner = rememberMlKitScanner(
        onMessage = { message -> vm.reportError(message) },
        // A scanner fault never leaves the user on a dead screen: the message
        // says which fault it was in Persian, and the app's own camera opens so
        // the scan can still happen.  The retry is the same pill on the home
        // screen — no hidden state, no "try again" that does nothing.
        onFailure = { failure ->
            // The fallback is offered, not forced: «not ready» means the scanner
            // works if the user taps again a moment later, and pushing the camera
            // in that case is how a working button starts feeling broken.
            val fallback = failure.kind.fallbackRecommended
            vm.reportError(
                failure.messageFa() +
                    if (fallback && !failure.kind.needsNetwork) "\n(دوربین خود برنامه باز شد.)" else ""
            )
            if (fallback) {
                runCatching { nav.navigate(Routes.CAMERA) { launchSingleTop = true } }
            }
        },
        onCancelled = {
            // Backing out is a decision: nothing to report, nothing to fall back
            // to, and the scanner must be usable again immediately.
            vm.reportError("اسکن لغو شد؛ هر وقت خواستید دوباره بزنید.")
        },
        onPages = { pages, pdf ->
            scope.launch {
                if (pdf != null) {
                    // The scanner's own PDF of the very same pages is kept next to
                    // the images: it is what the user gets if a page fails to read.
                    val kept = withContext(Dispatchers.IO) {
                        runCatching {
                            val dir = java.io.File(context.filesDir, "scanner").apply { mkdirs() }
                            val out = java.io.File(dir, "scan_${System.currentTimeMillis()}.pdf")
                            context.contentResolver.openInputStream(pdf)?.use { input ->
                                out.outputStream().use { input.copyTo(it, 64 * 1024) }
                            } ?: error("cannot open scanner PDF")
                            out
                        }.getOrElse { t ->
                            ir.atieh.formocr.pipeline.AppLog.add("اسکنر ML Kit: PDF ذخیره نشد", t)
                            null
                        }
                    }
                    if (kept != null) {
                        ir.atieh.formocr.pipeline.AppLog.add(
                            "اسکنر ML Kit: PDF در ${kept.absolutePath} نگه داشته شد (${kept.length()} بایت)"
                        )
                    }
                }
                // The pages are handed over as URIs: AppState decodes one page,
                // recognises it, and drops it before reading the next, so a
                // ten-page scan never holds ten pages of pixels at once.
                vm.processScannerUris(pages, "اسکن") { ids ->
                    val first = ids.firstOrNull()
                    if (first == null) {
                        vm.reportError(
                            "صفحه‌های اسکنر گرفته شد، ولی جدول فرم در هیچ‌کدام پیدا نشد. " +
                                "صفحه را صاف، با نور یکنواخت و با کل جدول داخل کادر اسکن کنید."
                        )
                    } else {
                        vm.open(first)
                        nav.navigate(Routes.review(first)) { popUpTo(Routes.HOME) }
                    }
                }
            }
        }
    )

    // One set of system pickers for the whole host.  Home and the camera both
    // open them directly: there is no «ورود تصویر» page in between any more.
    val importer = rememberFormImport(
        onImage = { gray, label -> start(gray, label, null, fromCamera = false) },
        onError = { message -> vm.reportError(message) }
    )

    if (importer.pdfPages > 1) {
        PdfPageSheet(
            pages = importer.pdfPages,
            fileName = importer.pdfName,
            onPick = { page -> importer.choosePage(page) },
            onDismiss = { importer.dismissPages() }
        )
    }

    NavHost(navController = nav, startDestination = Routes.HOME) {
        composable(Routes.HOME) {
            val app = context.applicationContext as ir.atieh.formocr.FormOcrApp
            var autoProcess by androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(
                    app.prefs.getBoolean(ir.atieh.formocr.FormOcrApp.PREF_AUTO_PROCESS, true)
                )
            }
            HomeV5(
                records = records,
                progress = progress,
                autoProcess = autoProcess,
                busy = importer.busy,
                onOpen = { id ->
                    vm.open(id)
                    nav.navigate(Routes.review(id))
                },
                onCamera = { nav.navigate(Routes.CAMERA) },
                // The Play Services check touches the package manager, so it is
                // done once per visit to the home screen, not per recomposition.
                onScanner = { scanner.scan(10) },
                scannerAvailable = remember { scanner.isAvailable() },
                onGallery = { importer.pickImage() },
                onPdf = { importer.pickDocument() },
                onScans = { nav.navigate(Routes.SCANS) },
                onSettings = { nav.navigate(Routes.SETTINGS) },
                onTraining = { nav.navigate(Routes.TRAINING) },
                onError = { vm.reportError(it) },
                onDismissProgress = { vm.clearProgress() },
                onToggleAutoProcess = {
                    val next = !autoProcess
                    app.prefs.edit()
                        .putBoolean(ir.atieh.formocr.FormOcrApp.PREF_AUTO_PROCESS, next)
                        .apply()
                    autoProcess = next
                    ir.atieh.formocr.pipeline.AppLog.add(
                        "پردازش: حالت " + (if (next) "خودکار" else "دستی") + " از خانه"
                    )
                }
            )
        }
        composable(Routes.SCANS) {
            ScansV5(
                records = records,
                onOpen = { id ->
                    vm.open(id)
                    nav.navigate(Routes.review(id))
                },
                onDelete = { vm.deleteRecord(it) },
                onRename = { id, title -> vm.rename(id, title) },
                onShare = { id ->
                    scope.launch {
                        val ok = vm.sharePage(context, id)
                        if (!ok) vm.reportError("تصویر این اسکن پیدا نشد و اشتراک گذاشته نشد.")
                    }
                },
                onHome = { nav.navigate(Routes.HOME) { popUpTo(Routes.HOME) { inclusive = false } } },
                onTraining = { nav.navigate(Routes.TRAINING) },
                onSettings = { nav.navigate(Routes.SETTINGS) }
            )
        }
        composable(Routes.CAMERA) {
            CameraScreen(
                onCaptured = { gray, hint -> start(gray, "دوربین", hint, fromCamera = true) },
                onError = { message -> vm.reportError(message) },
                onImport = { importer.pickImage() },
                onBack = { nav.popBackStack() }
            )
        }
        composable(Routes.SCAN_REVIEW) {
            val app = context.applicationContext as ir.atieh.formocr.FormOcrApp
            val autoProcess = app.prefs.getBoolean(ir.atieh.formocr.FormOcrApp.PREF_AUTO_PROCESS, true)
            // Manual mode keeps its old meaning: go straight to the corner
            // editor once the pipeline has produced its first guess.
            androidx.compose.runtime.LaunchedEffect(pendingScan, autoProcess) {
                if (!autoProcess && pendingScan != null) {
                    nav.navigate(Routes.CROP) { launchSingleTop = true }
                }
            }
            ScanReviewScreen(
                scan = pendingScan,
                display = pendingDisplay,
                mode = pendingMode,
                rotation = pendingRotation,
                scanning = scanning,
                sessionCount = sessionPages.size,
                onMode = { vm.setPendingMode(it) },
                onRotate = { vm.rotatePending() },
                onCrop = { nav.navigate(Routes.CROP) { launchSingleTop = true } },
                onRetake = {
                    vm.clearPendingScan()
                    nav.popBackStack()
                },
                onConfirm = {
                    vm.confirmScan { id ->
                        if (id != null) {
                            vm.open(id)
                            nav.navigate(Routes.review(id)) { popUpTo(Routes.HOME) }
                        }
                    }
                },
                onAddPage = {
                    vm.confirmScan { id ->
                        if (id != null) {
                            vm.open(id)
                            nav.popBackStack()
                        }
                    }
                },
                onSessionPdf = { export("PDF اسکن") { vm.shareSessionPdf() } },
                onBack = {
                    vm.clearPendingScan()
                    nav.popBackStack()
                },
                confirming = progress?.finished == false,
                error = progress?.takeIf { it.finished }?.error,
                onCancelScan = { vm.abortScan() }
            )
        }
        composable(Routes.CROP) {
            CropScreen(
                image = pendingScan?.source ?: pendingCapture,
                onConfirm = { quad ->
                    // The corners now feed the scanner, not the OCR engine:
                    // the page is re-rectified and re-reviewed before anything
                    // is recognised.
                    vm.rescanWithQuad(quad)
                    nav.popBackStack()
                },
                onRetake = {
                    vm.clearPendingScan()
                    nav.popBackStack()
                }
            )
        }
        composable(Routes.REVIEW) {
            ReviewScreen(
                onRename = { title -> openRecord?.id?.let { vm.rename(it, title) } },
                pageScale = openImageScale,
                record = openRecord,
                cells = openCells,
                image = openImage,
                display = displayImage,
                mode = scanMode,
                onMode = { vm.setScanMode(it) },
                onCorrect = { cell, v -> vm.correct(cell, v) },
                onBack = {
                    vm.closeDocument()
                    nav.popBackStack()
                },
                onExportCsv = { uri ->
                    val rec = openRecord
                    if (rec != null) export("CSV") { ExportActions.csv(context, rec, openCells, uri) }
                },
                onExportXlsx = { uri ->
                    val rec = openRecord
                    if (rec != null) export("XLSX") { ExportActions.xlsx(context, rec, openCells, uri) }
                },
                onExportPdf = { uri ->
                    val rec = openRecord
                    if (rec != null) export("PDF") { ExportActions.pdf(context, rec, openCells, uri) }
                },
                onExportSearchablePdf = { uri ->
                    val rec = openRecord
                    if (rec != null) export("PDF") { ExportActions.searchablePdf(context, rec, openCells, uri) }
                },
                onExportHocr = { uri ->
                    val rec = openRecord
                    if (rec != null) export("hOCR") { ExportActions.hocr(context, rec, openCells, uri) }
                },
                onSharePdf = {
                    val rec = openRecord
                    if (rec != null) export("PDF") { ExportActions.sharePdf(context, rec, openCells) }
                },
                onSaveSample = { cell, text ->
                    val rec = openRecord
                    if (rec == null) {
                        vm.reportError("سند باز نیست؛ نمونه ذخیره نشد.")
                    } else {
                        training.addCellSample(rec.id, rec.imagePath, cell, text)
                    }
                }
            )
        }
        composable(Routes.SETTINGS) {
            var mode by androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(vm.scanPresentMode())
            }
            SettingsV5(
                records = records,
                lastScanTrace = lastScanTrace,
                presentMode = mode,
                onPresentMode = { chosen ->
                    vm.setPresentMode(chosen)
                    mode = chosen
                },
                modeOptions = vm.presentModeOptions,
                onBack = { nav.popBackStack() },
                onDiagnostics = { nav.navigate(Routes.DIAGNOSTICS) },
                onModels = { nav.navigate(Routes.MODELS) },
                onHome = { nav.navigate(Routes.HOME) { popUpTo(Routes.HOME) { inclusive = false } } },
                onScans = { nav.navigate(Routes.SCANS) },
                onTraining = { nav.navigate(Routes.TRAINING) }
            )
        }
        composable(Routes.DIAGNOSTICS) {
            DiagnosticsV5(onBack = { nav.popBackStack() })
        }
        composable(Routes.TRAINING) {
            val version = remember {
                runCatching {
                    context.packageManager.getPackageInfo(context.packageName, 0).versionName
                }.getOrNull() ?: "?"
            }
            TrainingCenterScreen(
                vm = training,
                appVersion = version,
                onBack = { nav.popBackStack() },
                onNewSample = { nav.navigate(Routes.SAMPLE_EDITOR) },
                onModels = { training.refreshModels(); nav.navigate(Routes.MODELS) },
                onLayoutEditor = { training.refreshLayoutCounts(); nav.navigate(Routes.LAYOUT_EDITOR) },
                onCellWorkspace = { nav.navigate(Routes.cellWorkspace(false)) },
                onFreeRegions = { nav.navigate(Routes.cellWorkspace(true)) }
            )
        }
        composable(Routes.SAMPLE_EDITOR) {
            SampleEditorScreen(vm = training, onBack = { nav.popBackStack() })
        }
        composable(Routes.LAYOUT_EDITOR) {
            LayoutEditorScreen(vm = training, onBack = { nav.popBackStack() })
        }
        composable(
            Routes.CELL_WORKSPACE,
            arguments = listOf(
                androidx.navigation.navArgument("free") {
                    type = androidx.navigation.NavType.BoolType
                    defaultValue = false
                }
            )
        ) { entry ->
            CellWorkspaceScreen(
                vm = training,
                freeRegionsFirst = entry.arguments?.getBoolean("free") ?: false,
                onBack = { nav.popBackStack() }
            )
        }
        composable(Routes.MODELS) {
            ModelManagerScreen(vm = training, onBack = { nav.popBackStack() })
        }
    }
}
