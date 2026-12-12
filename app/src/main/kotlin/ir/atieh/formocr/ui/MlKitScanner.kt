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
import androidx.lifecycle.Lifecycle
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
/**
 * How soon after the launch a `RESULT_CANCELED` stops being believable as a
 * human decision.  1.5 s is well under the time it takes to read a scanned page
 * and reach the back gesture, and well over the ~200 ms an immediate abort takes.
 */
private const val ABORT_WINDOW_MS = 1500L

class MlKitScanHandle internal constructor() {

    /** True while the scanner activity is on screen. */
    var running by mutableStateOf(false)
        internal set

    /**
     * When the scanner was launched, in milliseconds.
     *
     * It is the only clock available for telling an *abort* from a *decision*:
     * the scanner activity returns `RESULT_CANCELED` both when the user presses
     * back after reading a page and when Play Services closes it before drawing
     * anything.  The device log for 1.15.0 —
     * `IllegalStateException: scanner cancelled or aborted (code 0)` —
     * arrives within seconds, repeatedly, which is the second shape.
     */
    internal var launchedAt: Long = 0L

    /** Whether the host activity was RESUMED at the moment of the launch. */
    internal var launchedWhileResumed: Boolean = true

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
    /** Play Services closed the scanner before it drew anything. */
    SCANNER_ABORTED,
    /** The host activity was not in the foreground, so the launch was refused. */
    SCANNER_NOT_READY,
    UNKNOWN;

    val needsNetwork: Boolean
        get() = this == MODULE_UNAVAILABLE || this == MODULE_DOWNLOAD_FAILED

    /**
     * Whether opening the app's own camera is the right next step.
     *
     * For a fault inside Google's scanner it is: the camera works and the user
     * wanted a page.  For «not ready» it is not — the scanner will work if the
     * user taps again a moment later, and hijacking the screen in that case is
     * how a working feature starts looking broken.
     */
    val fallbackRecommended: Boolean
        get() = this != SCANNER_NOT_READY
}

/**
 * The scanner returned before it could have shown anything.
 *
 * Carrying the elapsed time and the result code (rather than a bare sentence) is
 * what makes the classification possible: [classifyScannerFailure] can tell this
 * apart from a user pressing back, and the log line contains the numbers a
 * device report needs.
 */
class ScannerAbortException(
    val resultCode: Int,
    val elapsedMs: Long,
    val resumed: Boolean,
    detail: String
) : IllegalStateException(
    "scanner aborted before drawing: resultCode=$resultCode elapsed=${elapsedMs}ms " +
        "activityResumed=$resumed $detail"
)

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
        FailureKind.SCANNER_ABORTED ->
            "اسکنر گوگل پیش از نمایش صفحه بستم شد (Play Services). این خطا در گزارش ثبت شد؛ " +
                "می‌توانید دوباره تلاش کنید یا با دوربین خود برنامه اسکن کنید."
        FailureKind.SCANNER_NOT_READY ->
            "اسکنر همین لحظه آماده نبود. یک لحظه صبر کنید و دوباره «اسکن سند» را بزنید."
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
    if (t is ScannerAbortException) {
        // An abort that happened while the activity was not resumed is a launch
        // problem, not a Google problem, and it is fixable by waiting.
        val kind = if (t.resumed) FailureKind.SCANNER_ABORTED else FailureKind.SCANNER_NOT_READY
        return ScannerFailure(kind, t.resultCode, "RESULT_CANCELED", t.javaClass.name, t.message)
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
    onFailure: (ScannerFailure) -> Unit = { onMessage(it.messageFa()) },
    /** Called when the user backs out: not an error, but the host must reset. */
    onCancelled: () -> Unit = {}
): MlKitScanHandle {
    val context = LocalContext.current
    val handle = remember { MlKitScanHandle() }
    val pagesCb = rememberUpdatedState(onPages)
    val messageCb = rememberUpdatedState(onMessage)
    val failureCb = rememberUpdatedState(onFailure)
    val cancelledCb = rememberUpdatedState(onCancelled)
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
        val intent = result.data
        val launchedAt = handle.launchedAt
        val elapsed = if (launchedAt > 0) System.currentTimeMillis() - launchedAt else -1L
        handle.launchedAt = 0L
        handle.running = false

        if (result.resultCode != Activity.RESULT_OK) {
            // 1.15.0 threw an IllegalStateException for *every* non-OK result and
            // then classified it as UNKNOWN, which is how a device report ended up
            // saying only "scanner cancelled or aborted (code 0)" — a sentence the
            // app wrote about itself, pointing at nothing.
            //
            // RESULT_CANCELED (0) means two opposite things here:
            //   * the user pressed back, after the scanner had drawn something;
            //   * Play Services closed the activity before it drew anything.
            // The clock is what separates them.  A human needs more than a second
            // to read a page and back out; an abort that fast cannot be a choice.
            if (elapsed in 0 until ABORT_WINDOW_MS) {
                fail(
                    ScannerAbortException(
                        resultCode = result.resultCode,
                        elapsedMs = elapsed,
                        resumed = handle.launchedWhileResumed,
                        detail = "data=${if (intent == null) "none" else "present"} " +
                            "gms=${gmsVersion(context) ?: "?"}"
                    )
                )
            } else {
                // A decision.  Nothing is reported as an error, and the host is
                // told so it can clear its own "busy" state.
                AppLog.add(
                    "اسکنر ML Kit: لغو شد توسط کاربر (کد ${result.resultCode}، " +
                        "${if (elapsed >= 0) "${elapsed}ms" else "زمان نامشخص"})"
                )
                cancelledCb.value()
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
        // Re-entrancy guard.  In 1.15.0 two taps in the same second queued two
        // launches; the second one arrives as an immediate RESULT_CANCELED and
        // was then reported as a fault, which is exactly the "repeatedly within
        // seconds" pattern in the device log.
        if (handle.running) {
            AppLog.add("اسکنر ML Kit: درخواست تکراری نادیده گرفته شد (اسکنر در حال اجراست)")
            return
        }
        val activity = context.findActivity()
        if (activity == null) {
            fail(IllegalStateException("no Activity behind the Compose context"))
            return
        }
        if (activity.isFinishing || activity.isDestroyed) {
            fail(IllegalStateException("host activity is finishing/destroyed"))
            return
        }
        // Launching an IntentSender from a backgrounded activity is answered with
        // RESULT_CANCELED before anything is drawn — the same shape as a scanner
        // abort, and one of the two causes this app can actually fix.  Refusing
        // to launch in that state (with a message that says "a moment") is better
        // than a phantom failure the user cannot act on.
        val lifecycle = (activity as? androidx.lifecycle.LifecycleOwner)?.lifecycle
        if (lifecycle != null && !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            handle.launchedWhileResumed = false
            handle.running = false
            AppLog.add(
                "اسکنر ML Kit: فعالیت در وضعیت ${lifecycle.currentState} است؛ پرتاب اسکنر انجام نشد"
            )
            fail(
                ScannerAbortException(
                    resultCode = Int.MIN_VALUE,
                    elapsedMs = 0,
                    resumed = false,
                    detail = "activityState=${lifecycle.currentState}"
                )
            )
            return
        }
        handle.launchedWhileResumed = true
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
            "اسکنر ML Kit: پیش‌بررسی Play Services کد=$status · ${gmsVersion(activity) ?: "نسخه نامشخص"} · " +
                "وضعیت=${(activity as? androidx.lifecycle.LifecycleOwner)?.lifecycle?.currentState ?: "?"}"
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
        handle.launchedAt = System.currentTimeMillis()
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
