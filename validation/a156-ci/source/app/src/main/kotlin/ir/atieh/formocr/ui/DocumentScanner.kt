package ir.atieh.formocr.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import ir.atieh.formocr.DocumentScanActivity

class DocumentScanHandle internal constructor(private val launch: () -> Unit) {
    fun scan() = launch()
    fun isAvailable(): Boolean = true
}

/** No Play Services preflight, network module download or Google intent. */
@Composable
fun rememberDocumentScanner(
    onMessage: (String) -> Unit,
    onCancelled: () -> Unit,
    onPages: (List<Uri>) -> Unit
): DocumentScanHandle {
    val context = LocalContext.current
    val message = rememberUpdatedState(onMessage)
    val cancelled = rememberUpdatedState(onCancelled)
    val pages = rememberUpdatedState(onPages)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        when (result.resultCode) {
            Activity.RESULT_OK -> {
                val image = result.data?.data
                if (image != null) pages.value(listOf(image))
                else message.value("اسکنر تصویری برنگرداند؛ دوباره تلاش کنید.")
            }
            Activity.RESULT_CANCELED -> cancelled.value()
            else -> message.value(result.data?.getStringExtra("scanner_error") ?: "اسکن انجام نشد؛ دوباره تلاش کنید.")
        }
    }
    return remember(launcher, context) {
        DocumentScanHandle {
            try {
                launcher.launch(Intent(context, DocumentScanActivity::class.java))
            } catch (error: Exception) {
                message.value("باز کردن اسکنر ناموفق بود؛ دوباره تلاش کنید.")
            }
        }
    }
}
