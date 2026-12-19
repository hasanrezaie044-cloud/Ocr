package ir.atieh.formocr

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.FrameLayout
import androidx.core.content.FileProvider
import com.zynksoftware.documentscanner.ScanActivity
import com.zynksoftware.documentscanner.model.DocumentScannerErrorModel
import com.zynksoftware.documentscanner.model.ScannerResults
import com.zynksoftware.documentscanner.ui.DocumentScanner
import ir.atieh.formocr.pipeline.CrashLog
import java.io.File

/** Hosts SDK capture only; crop/filter screens are intentionally bypassed. */
class DocumentScanActivity : ScanActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Initialization is required before the SDK reads its configuration.
        try {
            val quality = ir.atieh.formocr.ui.CameraQuality.from(
                (application as FormOcrApp).prefs.getString(ir.atieh.formocr.ui.CameraQuality.KEY, null))
            DocumentScanner.captureResolution = android.util.Size(quality.width, quality.height)
            ir.atieh.formocr.pipeline.AppLog.add("CameraQuality: ${quality.name}, requested ${quality.width}x${quality.height}")
            DocumentScanner.init(this, DocumentScanner.Configuration(imageQuality = 100))
        } catch (error: LinkageError) {
            super.onCreate(null)
            fail(error)
            return
        }
        super.onCreate(null)
        setContentView(FrameLayout(this))
        // The SDK creates its container dynamically and cannot restore fragments
        // before that container exists. Recreate capture rather than restore a
        // crop fragment against a missing container.
        addFragmentContentLayout()
    }

    override fun onSuccess(scannerResults: ScannerResults) {
        try {
            // Use ONLY the unmodified full-resolution CameraX file. The SDK's
            // cropped/transformed outputs must never enter this fallback path.
            val source = scannerResults.originalImageFile
                ?: error("Scanner returned no original photo")
            check(source.isFile && source.length() > 0L) { "Original photo is empty" }
            val dir = File(cacheDir, "scans").apply { check(isDirectory || mkdirs()) }
            // SDK output names are reused, so retain a unique copy before another scan.
            val image = File.createTempFile("scanned_raw_", ".jpg", dir)
            source.copyTo(image, overwrite = true)
            val uri = FileProvider.getUriForFile(this, "${this.packageName}.fileprovider", image)
            setResult(Activity.RESULT_OK, Intent().setData(uri))
            finish()
        } catch (error: Exception) {
            fail(error)
        }
    }

    override fun onError(error: DocumentScannerErrorModel) {
        fail(error.throwable ?: IllegalStateException(error.errorMessage.toString()))
    }

    override fun onClose() {
        setResult(Activity.RESULT_CANCELED)
        finish()
    }

    private fun fail(error: Throwable) {
        CrashLog.record("اسکنر آفلاین اجرا نشد", error)
        setResult(Activity.RESULT_FIRST_USER, Intent().putExtra("scanner_error", "اسکن انجام نشد؛ مجوز دوربین و فضای خالی را بررسی کنید."))
        finish()
    }
}
