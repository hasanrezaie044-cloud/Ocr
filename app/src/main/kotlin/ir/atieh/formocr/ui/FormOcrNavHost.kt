package ir.atieh.formocr.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController

object Routes {
    const val HOME = "home"
    const val CAMERA = "camera"
    const val IMPORT = "import"
    const val CROP = "crop"
    const val SCAN_REVIEW = "scan-review"
    const val REVIEW = "review/{id}"
    const val SETTINGS = "settings"
    const val DIAGNOSTICS = "diagnostics"
    const val TRAINING = "training"
    const val SAMPLE_EDITOR = "training/sample"
    const val MODELS = "training/models"
    const val LAYOUT_EDITOR = "training/layout"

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

    NavHost(navController = nav, startDestination = Routes.HOME) {
        composable(Routes.HOME) {
            HomeScreen(
                records = records,
                progress = progress,
                onOpen = { id ->
                    vm.open(id)
                    nav.navigate(Routes.review(id))
                },
                onCamera = { nav.navigate(Routes.CAMERA) },
                onImport = { nav.navigate(Routes.IMPORT) },
                onSettings = { nav.navigate(Routes.SETTINGS) },
                onTraining = { nav.navigate(Routes.TRAINING) },
                onDelete = { vm.deleteRecord(it) },
                onSearch = { q -> vm.search(q) },
                onDismissProgress = { vm.clearProgress() },
                sessionCount = sessionPages.size,
                onSessionShare = { export("PDF اسکن") { vm.shareSessionPdf() } },
                onSessionClear = { vm.clearSessionPages() }
            )
        }
        composable(Routes.CAMERA) {
            CameraScreen(
                onCaptured = { gray, hint -> start(gray, "دوربین", hint, fromCamera = true) },
                onError = { message -> vm.reportError(message) },
                onImport = { nav.navigate(Routes.IMPORT) },
                onBack = { nav.popBackStack() }
            )
        }
        composable(Routes.IMPORT) {
            ImportScreen(
                onPicked = { gray, label -> start(gray, label, null, fromCamera = false) },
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
            SettingsScreen(
                onBack = { nav.popBackStack() },
                onDiagnostics = { nav.navigate(Routes.DIAGNOSTICS) }
            )
        }
        composable(Routes.DIAGNOSTICS) {
            DiagnosticsScreen(onBack = { nav.popBackStack() })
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
                onLayoutEditor = { training.refreshLayoutCounts(); nav.navigate(Routes.LAYOUT_EDITOR) }
            )
        }
        composable(Routes.SAMPLE_EDITOR) {
            SampleEditorScreen(vm = training, onBack = { nav.popBackStack() })
        }
        composable(Routes.LAYOUT_EDITOR) {
            LayoutEditorScreen(vm = training, onBack = { nav.popBackStack() })
        }
        composable(Routes.MODELS) {
            ModelManagerScreen(vm = training, onBack = { nav.popBackStack() })
        }
    }
}
