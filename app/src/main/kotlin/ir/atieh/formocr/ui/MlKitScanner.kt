package ir.atieh.formocr.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import ir.atieh.formocr.pipeline.AppLog
import kotlinx.coroutines.launch

/**
 * Google ML Kit Document Scanner as the app's *capture* stage.
 *
 * The division of labour is deliberate and must not drift:
 *
 *  * ML Kit finds the sheet, cuts it out, corrects perspective, enhances it and
 *    hands back JPEG pages (plus a PDF if the user wants one).  It performs **no
 *    recognition**;
 *  * the pages go straight into the app's own pipeline — `ScanPipeline` with
 *    `alreadyRectified = true`, so the scanner's crop is trusted and not
 *    re-detected — and from there to PaddleOCR/CRNN/Tesseract, the table
 *    extractor and the existing review screens.
 *
 * Nothing here sends an image anywhere: the scanner runs inside Google Play
 * Services on the device, and the app itself has no network permission at all
 * (see the manifest, where the library's merged INTERNET node is removed).
 *
 * Every failure mode the API can produce is turned into a sentence the user can
 * act on: Play Services missing or too old, the scanner module not installed yet,
 * user cancellation, and a result with no pages.  None of them throws.
 */
class MlKitScanHandle internal constructor() {

    /** True while the scanner activity is on screen. */
    var running by mutableStateOf(false)
        internal set

    internal var launchAction: (Int) -> Unit = {}
    internal var available: () -> Boolean = { true }

    /** Opens the scanner for at most [maxPages] pages. */
    fun scan(maxPages: Int = 10) = launchAction(maxPages)

    /** Whether the scanner can open at all on this device (Play Services present). */
    fun isAvailable(): Boolean = available()
}

@Composable
fun rememberMlKitScanner(
    onPages: (List<Uri>, pdf: Uri?) -> Unit,
    onMessage: (String) -> Unit
): MlKitScanHandle {
    val context = LocalContext.current
    val handle = remember { MlKitScanHandle() }
    val pagesCb = rememberUpdatedState(onPages)
    val messageCb = rememberUpdatedState(onMessage)
    val scope = rememberCoroutineScope()

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        handle.running = false
        if (result.resultCode != Activity.RESULT_OK) {
            // Backing out of the scanner is not an error; it is a decision.
            AppLog.add("اسکنر ML Kit: لغو شد (کد ${result.resultCode})")
            return@rememberLauncherForActivityResult
        }
        val intent = result.data
        if (intent == null) {
            AppLog.add("اسکنر ML Kit: نتیجه بدون داده برگشت")
            messageCb.value("اسکنر نتیجه‌ای برنگرداند؛ دوباره تلاش کنید.")
            return@rememberLauncherForActivityResult
        }
        val parsed = runCatching { GmsDocumentScanningResult.fromActivityResultIntent(intent) }
            .getOrElse { t ->
                AppLog.add("اسکنر ML Kit: خواندن نتیجه ناموفق", t)
                messageCb.value("نتیجهٔ اسکنر خوانده نشد: ${t.message ?: t.javaClass.simpleName}")
                return@rememberLauncherForActivityResult
            }
        // Both accessors are declared nullable in the shipped artifact (a result
        // with neither pages nor PDF is representable), and the compiler refuses
        // to pretend otherwise: read them defensively and let the empty-page
        // branch below say what happened.
        val pages = parsed?.pages.orEmpty().mapNotNull { it?.imageUri }
        val pdf = parsed?.pdf?.uri
        AppLog.add("اسکنر ML Kit: ${pages.size} صفحه برگشت${if (pdf != null) " + PDF" else ""}")
        if (pages.isEmpty()) {
            messageCb.value("اسکنر هیچ صفحه‌ای برنگرداند.")
            return@rememberLauncherForActivityResult
        }
        pagesCb.value(pages, pdf)
    }

    fun start(maxPages: Int) {
        val activity = context.findActivity()
        if (activity == null) {
            messageCb.value("اسکنر فقط از داخل برنامه باز می‌شود.")
            return
        }
        val status = runCatching {
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(activity)
        }.getOrDefault(ConnectionResult.SERVICE_MISSING)
        if (status != ConnectionResult.SUCCESS) {
            AppLog.add("اسکنر ML Kit: Play Services در دسترس نیست (کد $status)")
            messageCb.value(
                "اسکنر Google به سرویس‌های Google Play نیاز دارد و روی این گوشی در دسترس نیست " +
                    "(کد $status). از دوربین یا گالری خود برنامه استفاده کنید — خواندن فرم‌ها " +
                    "همان‌طور کار می‌کند."
            )
            return
        }
        val options = GmsDocumentScannerOptions.Builder()
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .setResultFormats(
                GmsDocumentScannerOptions.RESULT_FORMAT_JPEG,
                GmsDocumentScannerOptions.RESULT_FORMAT_PDF
            )
            .setPageLimit(maxPages.coerceIn(1, 100))
            .setGalleryImportAllowed(true)
            .build()
        val scanner = GmsDocumentScanning.getClient(options)
        handle.running = true
        scanner.getStartScanIntent(activity)
            .addOnSuccessListener { sender ->
                runCatching {
                    launcher.launch(IntentSenderRequest.Builder(sender).build())
                }.onFailure { t ->
                    handle.running = false
                    AppLog.add("اسکنر ML Kit: باز کردن رابط ناموفق", t)
                    messageCb.value("اسکنر باز نشد: ${t.message ?: t.javaClass.simpleName}")
                }
            }
            .addOnFailureListener { t ->
                handle.running = false
                // The most common real cause: the scanner module is not installed
                // and cannot be downloaded (no Play Store, or the user is offline).
                AppLog.add("اسکنر ML Kit: آماده‌سازی ناموفق", t)
                scope.launch {
                    messageCb.value(
                        "اسکنر Google آماده نشد: ${t.message ?: t.javaClass.simpleName}\n" +
                            "ماژول اسکنر ممکن است نصب نشده باشد؛ به اینترنت وصل شوید و یک‌بار " +
                            "تلاش کنید، یا از دوربین برنامه استفاده کنید."
                    )
                }
            }
    }

    handle.launchAction = { max -> start(max) }
    handle.available = {
        runCatching {
            GoogleApiAvailability.getInstance()
                .isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
        }.getOrDefault(false)
    }
    return handle
}

/** The Activity behind a Compose [Context]; the scanner needs one, not a wrapper. */
private fun Context.findActivity(): Activity? {
    var ctx = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}
