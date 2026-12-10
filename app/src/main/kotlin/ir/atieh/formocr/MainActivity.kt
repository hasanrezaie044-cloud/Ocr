package ir.atieh.formocr

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ir.atieh.formocr.pipeline.AppLog
import ir.atieh.formocr.pipeline.ImageLoader
import ir.atieh.formocr.pipeline.MainThreadGuard
import ir.atieh.formocr.ui.AppViewModel
import ir.atieh.formocr.ui.FormOcrNavHost
import ir.atieh.formocr.ui.theme.FormOcrTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Single-activity host.
 *
 * The whole UI is forced to [LayoutDirection.Rtl]: the form, the language and
 * the users are Persian, and mixing directions inside one screen is the fastest
 * way to make a data table unreadable.  Numeric cells are laid out
 * left-to-right *inside* their own box, which is the correct behaviour for
 * digits in Persian text.
 */
class MainActivity : ComponentActivity() {

    override fun onStart() {
        super.onStart()
        // The stall guard only watches while something is on screen: a
        // backgrounded process is allowed to have a quiet main thread.
        MainThreadGuard.setForeground(true)
    }

    override fun onStop() {
        MainThreadGuard.setForeground(false)
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FormOcrTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    // viewModel() is itself @Composable, so it has to be called
                    // inside the composition rather than in onCreate.  Hoisting
                    // it here still gives one instance: nav host and the share
                    // sheet both read this same object.
                    val vm: AppViewModel = viewModel()
                    FormOcrNavHost(vm = vm)
                    SharedImport(vm)
                }
            }
        }
    }

}

/**
 * Consumes a picture handed over by [ShareReceiverActivity].
 *
 * A private composable rather than a method on the activity: the activity is
 * not itself a composable scope, and the earlier version failed to compile
 * because the annotation had been attached to the body instead of the
 * declaration.
 *
 * The value is cleared before the work starts so a recomposition or a rotation
 * cannot import the same page twice; the Uri is then decoded with the same
 * [ImageLoader] the gallery picker uses, so a shared file and a picked file
 * cannot take different code paths and fail differently.
 */
@Composable
private fun SharedImport(vm: AppViewModel) {
    val app = LocalContext.current.applicationContext as FormOcrApp
    val pending by app.pendingImport.collectAsStateWithLifecycle()
    LaunchedEffect(pending) {
        val uri = pending ?: return@LaunchedEffect
        app.pendingImport.value = null
        val result = withContext(Dispatchers.IO) { ImageLoader.fromUriDetailed(app, uri) }
        result.fold(
            onSuccess = { loaded ->
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "اشتراک‌گذاری"
                vm.process(loaded.gray, name) { }
            },
            onFailure = { t ->
                AppLog.add("اشتراک‌گذاری ناموفق", t)
                vm.reportError(t.message ?: "فایل قابل خواندن نبود")
            }
        )
    }
}
