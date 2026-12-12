package ir.atieh.formocr.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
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
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import ir.atieh.formocr.pipeline.AppLog
import ir.atieh.formocr.pipeline.CrashLog
import kotlinx.coroutines.launch

/**
 * Google ML Kit Document Scanner as the app's *capture* stage.
 *
 * The division of labour is deliberate and must not drift:
 *
 *  * ML Kit finds the sheet, cuts it out, corrects perspective, enhances it and
 *    hands back JPEG pages (plus a PDF if the user wants one).  It performs **no
 *    recognition**; nothing is sent to Google OCR and no image leaves the phone;
 *  * the pages go straight into the app's own pipeline — `ScanPipeline` with
 *    `alreadyRectified = true` — and from there to PaddleOCR/CRNN/Tesseract.
 *
 * ## Why this file looks the way it does (1.14.0 device report)
 *
 * On the phone the scanner showed Google's own *«Something went wrong, please
 * try again later»* and the app said nothing useful, because the only thing it
 * handled was "result was not OK".  That message is produced inside Google Play
 * Services, and the reason it appears is one of five very different faults:
 *
 *  1. Play Services missing or too old on this phone;
 *  2. the **document-scanner module** (a separate download that Play Services
 *     fetches on first use) is not installed and could not be fetched —
 *     offline, no Play Store, restricted background data;
 *  3. the module download failed half-way (hash mismatch, no disk space);
 *  4. the scan activity itself failed (`ApiException` with a status code);
 *  5. the user pressed back (cancellation — not an error at all).
 *
 * So every task failure is now mapped to a [FailureKind] with the *actual*
 * exception class, status code and status-code string written to the log and
 * the crash log, and the UI is told which one it was so it can say something
 * actionable in Persian and fall back to the app's own camera.
 *
 * Cancellation and failure are kept apart on purpose: cancelling is a decision,
 * and telling the user off for it is how a good button starts feeling broken.
 */
class MlKitScanHandle internal constructor() {

    /** True while the scanner activity is on screen. */
    var running by mutableStateOf(false)
        internal set

    internal var launchAction: (Int) -> Unit = {}
    internal var available: () -> Boolean = { true }
    internal var describe: () -> String = { "—" }

    /** Opens the scanner for at most [maxPages] pages. */
    fun scan(maxPages: Int = 10) = launchAction(maxPages)

    /** Whether the scanner can open at all on this device (Play Services present). */
    fun isAvailable(): Boolean = available()

    /** Play Services version and module state, for the diagnostics screen. */
    fun describeDevice(): String = describe()
}

/**
 * Why the scanner could not run, in the terms the user needs.
 *
 * Each one has its own Persian sentence and its own remedy: install/update Play
 * Services, connect to the network once, free up space, or just use the camera.
 */
enum class FailureKind {
    PLAY_SERVICES_MISSING,
    PLAY_SERVICES_OUTDATED,
    PLAY_SERVICES_DISABLED,
    MODULE_UNAVAILABLE,
    MODULE_DOWNLOAD_FAILED,
    NO_DISK_SPACE,
    ACTIVITY_ERROR,
    UNKNOWN;

    val needsNetwork: Boolean
        get() = this == MODULE_UNAVAILABLE || this == MODULE_DOWNLOAD_FAILED
}

/** A scanner failure with everything that was known about it, for the log. */
data class ScannerFailure(
    val kind: FailureKind,
    val statusCode: Int?,
    val statusName: String?,
    val errorClass: String,
    val message: String?
) {
    /** One line for the log: class, code, name, message. */
    fun logLine(): String = buildString {
        append(kind.name)
        append(" · ").append(errorClass)
        statusCode?.let { append(" · کد ").append(it).append(" (").append(statusName ?: "?").append(')') }
        message?.takeIf { it.isNotBlank() }?.let { append(" · ").append(it.take(300)) }
    }

    /** What the user is told, with what to do next. */
    fun messageFa(): String = when (kind) {
        FailureKind.PLAY_SERVICES_MISSING ->
            "اسکنر گوگل به «سرویس‌های Google Play» نیاز دارد و روی این گوشی نصب نیست. " +
                "دوربین خود برنامه همان کار را انجام می‌دهد."
        FailureKind.PLAY_SERVICES_OUTDATED ->
            "«سرویس‌های Google Play» این گوشی قدیمی است و اسکنر گوگل با آن کار نمی‌کند. " +
                "اگر می‌خواهید از اسکنر گوگل استفاده کنید، Play Store را باز کنید و سرویس‌ها را " +
                "به‌روز کنید؛ تا آن وقت دوربین خود برنامه کار می‌کند."
        FailureKind.PLAY_SERVICES_DISABLED ->
            "«سرویس‌های Google Play» روی این گوشی غیرفعال است. اسکنر گوگل بدون آن اجرا نمی‌شود؛ " +
                "از دوربین خود برنامه استفاده کنید."
        FailureKind.MODULE_UNAVAILABLE, FailureKind.MODULE_DOWNLOAD_FAILED ->
            "ماژول اسکنر گوگل هنوز روی این گوشی نصب نشده و دانلودش انجام نشد. " +
                "یک‌بار به اینترنت وصل شوید و دوباره «اسکن سند» را بزنید تا ماژول دانلود شود؛ " +
                "الان می‌توانید با دوربین خود برنامه اسکن کنید."
        FailureKind.NO_DISK_SPACE ->
            "حافظهٔ گوشی برای نصب ماژول اسکنر کافی نیست. کمی فضا آزاد کنید و دوباره تلاش کنید."
        FailureKind.ACTIVITY_ERROR ->
            "اسکنر گوگل با خطا برگشت. متن خطا در گزارش تشخیص ثبت شد. " +
                "می‌توانید دوباره تلاش کنید یا با دوربین خود برنامه اسکن کنید."
        FailureKind.UNKNOWN ->
            "اسکنر گوگل اجرا نشد و دلیل آن مشخص نبود. متن خطا در گزارش تشخیص ثبت شد. " +
                "دوباره تلاش کنید یا از دوربین خود برنامه استفاده کنید."
    }
}

/**
 * Classifies a failure thrown by `getStartScanIntent` or a non-OK result.
 *
 * The classification is deliberately based on what is *observable* — the
 * exception type, the API status code and the message — instead of on internal
 * ML Kit error constants.  Those constants move between Play Services versions
 * and depending on them is how an error handler starts crashing on the very
 * phones it was meant to help.
 */
fun classifyScannerFailure(t: Throwable?): ScannerFailure {
    if (t == null) {
        return ScannerFailure(FailureKind.UNKNOWN, null, null, "none", null)
    }
    val api = t as? ApiException
    val code = api?.statusCode
    val name = code?.let { runCatching { CommonStatusCodes.getStatusCodeString(it) }.getOrNull() }
    val chain = generateSequence(t) { it.cause }.take(6).toList()
    val text = chain.joinToString(" | ") { "${it.javaClass.simpleName}: ${it.message ?: ""}" }
    val lower = text.lowercase()

    val kind = when {
        // Play Services state faults, reported with their own codes.
        code == CommonStatusCodes.API_NOT_CONNECTED ||
            code == CommonStatusCodes.SERVICE_DISABLED ||
            // The status code is not always available (a plain RuntimeException
            // carrying only Google's text), so the name in the message counts too.
            lower.contains("api_not_connected") ||
            lower.contains("service_disabled") -> FailureKind.PLAY_SERVICES_DISABLED
        code == ConnectionResult.SERVICE_MISSING ||
            lower.contains("service_missing") -> FailureKind.PLAY_SERVICES_MISSING
        code == ConnectionResult.SERVICE_VERSION_UPDATE_REQUIRED ||
            lower.contains("service_version_update_required") -> FailureKind.PLAY_SERVICES_OUTDATED
        // The scanner module itself.
        lower.contains("not_enough_space") || lower.contains("no space left") -> FailureKind.NO_DISK_SPACE
        lower.contains("hash mismatch") || lower.contains("download") && lower.contains("fail") ->
            FailureKind.MODULE_DOWNLOAD_FAILED
        lower.contains("module") || lower.contains("not installed") ||
            lower.contains("unavailable") || lower.contains("not connected") -> FailureKind.MODULE_UNAVAILABLE
        code != null && code != CommonStatusCodes.SUCCESS -> FailureKind.ACTIVITY_ERROR
        else -> FailureKind.UNKNOWN
    }
    return ScannerFailure(kind, code, name, t.javaClass.name, t.message ?: chain.lastOrNull()?.message)
}

@Composable
fun rememberMlKitScanner(
    onPages: (List<Uri>, pdf: Uri?) -> Unit,
    onMessage: (String) -> Unit,
    /** Called for every fault, so the host can fall back to the camera. */
    onFailure: (ScannerFailure) -> Unit = { onMessage(it.messageFa()) }
): MlKitScanHandle {
    val context = LocalContext.current
    val handle = remember { MlKitScanHandle() }
    val pagesCb = rememberUpdatedState(onPages)
    val messageCb = rememberUpdatedState(onMessage)
    val failureCb = rememberUpdatedState(onFailure)
    val scope = rememberCoroutineScope()

    fun fail(t: Throwable?) {
        val failure = classifyScannerFailure(t)
        AppLog.add("اسکنر ML Kit: شکست — ${failure.logLine()}")
        t?.let { CrashLog.record("اسکنر ML Kit شکست خورد (${failure.kind.name})", it) }
        handle.running = false
        failureCb.value(failure)
    }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        handle.running = false
        val intent = result.data
        if (result.resultCode != Activity.RESULT_OK) {
            // Backing out of the scanner is a decision, not a fault.  Google's
            // own «Something went wrong» screen comes back as RESULT_CANCELED
            // with no data, which is the one case where "cancel" hides a real
            // fault, so the distinction is made on the presence of data.
            if (intent == null) {
                fail(IllegalStateException("scanner cancelled or aborted (code ${result.resultCode})"))
            } else {
                AppLog.add("اسکنر ML Kit: لغو شد (کد ${result.resultCode})")
            }
            return@rememberLauncherForActivityResult
        }
        if (intent == null) {
            fail(IllegalStateException("result OK but no data"))
            return@rememberLauncherForActivityResult
        }
        val parsed = runCatching { GmsDocumentScanningResult.fromActivityResultIntent(intent) }
            .getOrElse { t ->
                fail(t)
                return@rememberLauncherForActivityResult
            }
        // Both accessors are nullable in the shipped artifact: read them
        // defensively and let the empty-page branch explain what happened.
        val pages = parsed?.pages.orEmpty().mapNotNull { it?.imageUri }
        val pdf = parsed?.pdf?.uri
        AppLog.add(
            "اسکنر ML Kit: ${pages.size} صفحه برگشت" + (if (pdf != null) " + PDF" else "")
        )
        if (pages.isEmpty()) {
            fail(IllegalStateException("result contained no page images"))
            return@rememberLauncherForActivityResult
        }
        pagesCb.value(pages, pdf)
    }

    fun start(maxPages: Int) {
        val activity = context.findActivity()
        if (activity == null) {
            fail(IllegalStateException("no Activity behind the Compose context"))
            return
        }
        // ---- preflight ------------------------------------------------------
        // Everything that can be checked before handing control to Play
        // Services is checked here, and the numbers are logged, because the
        // alternative is Google's generic error screen and a user report that
        // says only "it does not work".
        val status = runCatching {
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(activity)
        }.getOrElse { t ->
            fail(t)
            return
        }
        AppLog.add(
            "اسکنر ML Kit: پیش‌بررسی Play Services کد=$status · ${gmsVersion(activity) ?: "نسخه نامشخص"}"
        )
        if (status != ConnectionResult.SUCCESS) {
            // ApiException in this Play Services version can only be built from a
            // Status, which is fine: that is exactly what the preflight produced.
            fail(
                ApiException(
                    Status(
                        status,
                        "Play Services preflight failed: " +
                            runCatching { GoogleApiAvailability.getInstance().getErrorString(status) }
                                .getOrElse { "code $status" }
                    )
                )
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
                }.onFailure { t -> fail(t) }
            }
            .addOnFailureListener { t -> fail(t) }
            .addOnCanceledListener {
                // The task was cancelled, which means the activity never
                // started; the button must not look stuck.
                handle.running = false
                AppLog.add("اسکنر ML Kit: درخواست شروع لغو شد")
            }
    }

    handle.launchAction = { max -> start(max) }
    handle.available = {
        runCatching {
            GoogleApiAvailability.getInstance()
                .isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
        }.getOrDefault(false)
    }
    handle.describe = {
        runCatching {
            val status = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context)
            val name = GoogleApiAvailability.getInstance()
                .getErrorString(status)
                .toString()
            "$name · ${gmsVersion(context) ?: "نسخه نامشخص"}"
        }.getOrDefault("نامشخص")
    }
    return handle
}

/** Play Services version as reported by the package manager, for the log. */
private fun gmsVersion(context: Context): String? = runCatching {
    val info = context.packageManager.getPackageInfo("com.google.android.gms", 0)
    val code = if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
    "com.google.android.gms $code"
}.getOrNull() ?: if (
    context.packageManager.hasPackage("com.google.android.gms")
) null else "com.google.android.gms نصب نیست"

private fun PackageManager.hasPackage(name: String): Boolean =
    runCatching { getPackageInfo(name, 0) }.isSuccess

/** The Activity behind a Compose [Context]; the scanner needs one, not a wrapper. */
private fun Context.findActivity(): Activity? {
    var ctx = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}
