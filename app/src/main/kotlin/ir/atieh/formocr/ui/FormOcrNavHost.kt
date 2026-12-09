package ir.atieh.formocr.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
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
    const val REVIEW = "review/{id}"
    const val SETTINGS = "settings"
    const val DIAGNOSTICS = "diagnostics"

    fun review(id: Long) = "review/$id"
}

@Composable
fun FormOcrNavHost(
    nav: NavHostController = rememberNavController(),
    vm: AppViewModel = viewModel()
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
    // Both intake paths honour the same switch: «خودکار» goes straight to the
    // engine, «دستی» stops at the crop screen for a manual frame first.
    //
    // When the automatic pass fails — no grid found in any orientation — the
    // user is *not* dumped on a dead-end error.  The capture is routed to the
    // manual corner editor, because "the detector could not outline this
    // page" and "the user can" are different situations, and only the second
    // one is actionable from inside the app.
    fun start(gray: ir.atieh.formocr.pipeline.Gray, label: String) {
        val app = context.applicationContext as ir.atieh.formocr.FormOcrApp
        if (app.prefs.getBoolean(ir.atieh.formocr.FormOcrApp.PREF_AUTO_PROCESS, true)) {
            vm.process(gray, label) { id ->
                if (id != null) {
                    vm.open(id)
                    nav.navigate(Routes.review(id)) { popUpTo(Routes.HOME) }
                } else {
                    ir.atieh.formocr.pipeline.AppLog.add(
                        "پردازش ناموفق بود؛ تنظیم دستی گوشه‌ها پیشنهاد می‌شود"
                    )
                    vm.setPendingCapture(gray, label)
                    nav.navigate(Routes.CROP)
                }
            }
        } else {
            vm.setPendingCapture(gray, label)
            nav.navigate(Routes.CROP)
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
                onDelete = { vm.deleteRecord(it) },
                onSearch = { q -> vm.search(q) },
                onDismissProgress = { vm.clearProgress() }
            )
        }
        composable(Routes.CAMERA) {
            CameraScreen(
                onCaptured = { gray -> start(gray, "دوربین") },
                onError = { message -> vm.reportError(message) },
                onImport = { nav.navigate(Routes.IMPORT) },
                onBack = { nav.popBackStack() }
            )
        }
        composable(Routes.IMPORT) {
            ImportScreen(
                onPicked = { gray, label -> start(gray, label) },
                onBack = { nav.popBackStack() }
            )
        }
        composable(Routes.CROP) {
            CropScreen(
                image = pendingCapture,
                onConfirm = { quad ->
                    vm.confirmCrop(quad) { id ->
                        if (id != null) {
                            vm.open(id)
                            nav.navigate(Routes.review(id)) {
                                popUpTo(Routes.HOME)
                            }
                        } else {
                            nav.popBackStack(Routes.HOME, inclusive = false)
                        }
                    }
                },
                onRetake = {
                    vm.clearPendingCapture()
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
                onSharePdf = {
                    val rec = openRecord
                    if (rec != null) export("PDF") { ExportActions.sharePdf(context, rec, openCells) }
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
    }
}
