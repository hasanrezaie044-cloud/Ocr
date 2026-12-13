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

/** Hosts the SDK's camera/crop/filter UI, not an app-owned camera pipeline. */
class DocumentScanActivity : ScanActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Initialization is required before the SDK reads its configuration.
        try {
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
            // Never fall back to an uncorrected camera frame.
            val source = scannerResults.transformedImageFile ?: scannerResults.croppedImageFile
                ?: error("Scanner returned no corrected image")
            val dir = File(cacheDir, "scans").apply { check(isDirectory || mkdirs()) }
            // SDK output names are reused, so retain a unique copy before another scan.
            val image = File.createTempFile("document_", ".jpg", dir)
            source.copyTo(image, overwrite = true)
            val uri = FileProvider.getUriForFile(this, "ir.atieh.formocr.fileprovider", image)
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
