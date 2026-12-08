package ir.atieh.formocr

import android.app.Application
import ir.atieh.formocr.data.FormDatabase
import ir.atieh.formocr.pipeline.OcrEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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

    val database: FormDatabase by lazy { FormDatabase.get(this) }

    @Volatile
    private var engineRef: OcrEngine? = null

    @Volatile
    var engineError: String? = null
        private set

    /** Warm the recognisers up in the background so the first scan is not slow. */
    override fun onCreate() {
        super.onCreate()
        appScope.launch {
            try {
                engineRef = OcrEngine(this@FormOcrApp)
            } catch (t: Throwable) {
                engineError = t.message ?: t.javaClass.simpleName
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
