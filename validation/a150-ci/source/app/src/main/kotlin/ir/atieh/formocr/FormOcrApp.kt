package ir.atieh.formocr

import android.app.Application
import android.net.Uri
import ir.atieh.formocr.data.FormDatabase
import ir.atieh.formocr.pipeline.CrashLog
import ir.atieh.formocr.pipeline.MainThreadGuard
import ir.atieh.formocr.pipeline.OcrEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Application-wide singletons.
 *
 * The OCR engine is expensive to create (it loads an ONNX session and a
 * Tesseract instance) so it lives for the whole process.  It is created on a
 * background dispatcher because the first launch also extracts the Persian
 * traineddata out of the APK.
 */
class FormOcrApp : Application() {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val backups by lazy { ir.atieh.formocr.backup.BackupManager(this) }

    val database: FormDatabase by lazy { FormDatabase.get(this) }

    /**
     * Tiny user-preferences store.  Right now it holds exactly one toggle, but
     * it lives here (not inside a screen) because both the camera and the
     * import flow read it at the moment the user picks an image.
     */
    val prefs by lazy { getSharedPreferences("form_ocr_prefs", MODE_PRIVATE) }

    companion object {
        /**
         * When true (default) a captured/picked page goes straight into the
         * pipeline — «خودش اسکن کنه و بخونه».  When false, the user sees the
         * crop/confirm screen first and processing starts only from there.
         */
        const val PREF_AUTO_PROCESS = "auto_process"

        /**
         * How the display/PDF copy of a page is enhanced: ORIGINAL, SMART,
         * HIGH_CONTRAST, DOCUMENT or BLACK_WHITE.
         *
         * Read by the pipeline itself (see `ScanPipeline.run(presentMode=)`), so
         * the choice changes the stored page, not just a label in the UI.
         */
        const val PREF_ENHANCE_MODE = "enhance_mode"
    }

    /**
     * A picture handed over by the share sheet, waiting for [MainActivity] to
     * consume it.
     *
     * This exists because [ShareReceiverActivity] has to finish immediately:
     * decoding a 12 MP JPEG inside it would either freeze the transition or be
     * cancelled when it stops.  Parking the Uri here lets the long-lived main
     * activity own the work, and the value is cleared as soon as it is taken so
     * a configuration change cannot import the same page twice.
     */
    val pendingImport = MutableStateFlow<Uri?>(null)

    @Volatile
    private var engineRef: OcrEngine? = null

    @Volatile
    var engineError: String? = null
        private set

    /** Warm the recognisers up in the background so the first scan is not slow. */
    override fun onCreate() {
        super.onCreate()
        ir.atieh.formocr.safety.ExportGate.install { database }
        appScope.launch(kotlinx.coroutines.Dispatchers.IO) { ir.atieh.formocr.safety.RestoreArchive.recover(this@FormOcrApp) }
        ir.atieh.formocr.safety.SourceIdentity.read = { record ->
            runCatching {
                val root = java.io.File(filesDir, "pages").canonicalFile
                val path = record.imagePath ?: error("No source")
                val file = java.io.File(root, path).canonicalFile
                require(file.path.startsWith(root.path + java.io.File.separator) && file.isFile)
                ir.atieh.formocr.backup.BackupPolicy.hash(file)
            }.getOrNull()
        }
        // Before anything else: capture crashes with their stack trace, so a
        // user who only has the phone in hand can still hand us evidence.
        CrashLog.install(this)
        ir.atieh.formocr.pipeline.CornerDetectorOnnx.initialize(assets)
        com.zynksoftware.documentscanner.ui.components.scansurface.CameraSessionRecovery.installLogger {
            ir.atieh.formocr.pipeline.AppLog.add(it)
        }
        val sessionMarker = ir.atieh.formocr.pipeline.SessionMarker(java.io.File(cacheDir, "foreground-session-active"))
        if(sessionMarker.begin()) {
            ir.atieh.formocr.pipeline.AppLog.add("Session: previous session crashed, resetting camera state")
            ir.atieh.formocr.pipeline.AppLog.add("Session: unclean foreground exit (crash or OS kill); process-owned images/executors are not reused")
            com.zynksoftware.documentscanner.ui.components.scansurface.CameraSessionRecovery.reset()
        }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var started = 0
            override fun onActivityStarted(activity: android.app.Activity) { if(started++ == 0) sessionMarker.begin() }
            override fun onActivityStopped(activity: android.app.Activity) { if(--started == 0) sessionMarker.end() }
            override fun onActivityCreated(activity: android.app.Activity, state: android.os.Bundle?) {}
            override fun onActivityResumed(activity: android.app.Activity) {}
            override fun onActivityPaused(activity: android.app.Activity) {}
            override fun onActivitySaveInstanceState(activity: android.app.Activity, state: android.os.Bundle) {}
            override fun onActivityDestroyed(activity: android.app.Activity) {}
        })
        // A frozen main thread cannot record anything itself; a second thread
        // can.  See MainThreadGuard -- this is what turns "the app hangs and
        // shows nothing" into a stack trace.
        MainThreadGuard.start(filesDir)
        ir.atieh.formocr.backup.BackupJobService.schedule(this)
        appScope.launch {
            runCatching { backups.initialize(); backups.daily() }
                .onFailure { ir.atieh.formocr.pipeline.AppLog.add("پشتیبان خودکار ناموفق؛ مسیر را در تنظیمات بررسی کنید", it) }
            database.formDao().observeAll().collect {
                runCatching { backups.syncScans() }
                    .onFailure { ir.atieh.formocr.pipeline.AppLog.add("ذخیرهٔ خروجی اسکن ناموفق؛ از تنظیمات دوباره تلاش کنید", it) }
            }
        }
        appScope.launch {
            try {
                engine()
            } catch (t: Throwable) {
                engineError = t.message ?: t.javaClass.simpleName
                CrashLog.record("بارگذاری موتور ناموفق", t)
            }
        }
    }

    /** Blocking accessor; call from a background dispatcher. */
    fun engine(): OcrEngine {
        engineRef?.let { return it }
        synchronized(this) {
            engineRef?.let { return it }
            val e = OcrEngine(this)
            engineRef = e
            return e
        }
    }
}
