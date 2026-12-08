package ir.atieh.formocr.ui

import androidx.compose.runtime.Composable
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
                onCaptured = { gray ->
                    vm.process(gray, "دوربین") { id ->
                        if (id != null) {
                            vm.open(id)
                            nav.navigate(Routes.review(id)) { popUpTo(Routes.HOME) }
                        }
                    }
                },
                onBack = { nav.popBackStack() }
            )
        }
        composable(Routes.IMPORT) {
            ImportScreen(
                onPicked = { gray, label ->
                    vm.process(gray, label) { id ->
                        if (id != null) {
                            vm.open(id)
                            nav.navigate(Routes.review(id)) { popUpTo(Routes.HOME) }
                        }
                    }
                },
                onBack = { nav.popBackStack() }
            )
        }
        composable(Routes.REVIEW) {
            ReviewScreen(
                record = openRecord,
                cells = openCells,
                image = openImage,
                onCorrect = { cell, v -> vm.correct(cell, v) },
                onBack = {
                    vm.closeDocument()
                    nav.popBackStack()
                },
                onExportCsv = { uri ->
                    val rec = openRecord
                    if (rec != null) ExportActions.csv(rec, openCells, uri)
                },
                onExportXlsx = { uri ->
                    val rec = openRecord
                    if (rec != null) ExportActions.xlsx(rec, openCells, uri)
                },
                onExportPdf = { uri ->
                    val rec = openRecord
                    if (rec != null) ExportActions.pdf(rec, openCells, uri)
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
