package ir.atieh.formocr

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import ir.atieh.formocr.pipeline.AppLog

/**
 * Receives "share to" intents carrying a picture (scanner apps and gallery apps
 * both use this) and funnels it into the normal import path.
 *
 * This activity used to hand the Uri to [MainActivity] as a `pending_uri` extra
 * and finish -- but nothing ever read that extra, so sharing a photo from a
 * scanner silently did nothing.
 *
 * The Uri is now parked on [FormOcrApp.pendingImport] and [MainActivity] picks
 * it up, which keeps a single implementation of the decode-and-process path:
 * the share sheet, the gallery picker and the camera all converge on
 * `AppViewModel.process`.  Nothing is decoded here, because this activity
 * finishes immediately and a decode that outlives it would be cancelled
 * halfway.
 */
class ShareReceiverActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val uri = extractUri()
        if (uri == null) {
            AppLog.add("اشتراک‌گذاری: تصویری در Intent نبود (action=${intent?.action})")
            Toast.makeText(this, "تصویری برای خواندن ارسال نشد", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        AppLog.add("اشتراک‌گذاری: ${uri.scheme}://${uri.authority}")
        (application as FormOcrApp).pendingImport.value = uri

        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
        finish()
    }

    private fun extractUri(): Uri? {
        val i = intent ?: return null
        return when {
            i.action == Intent.ACTION_SEND && i.type?.startsWith("image/") == true ->
                @Suppress("DEPRECATION")
                i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            // Some scanners send ACTION_SEND_MULTIPLE even for a single page.
            i.action == Intent.ACTION_SEND_MULTIPLE ->
                @Suppress("DEPRECATION")
                i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.firstOrNull()
            // A scanned form is often shared as a PDF (the manifest declares
            // the filter; dropping it here silently discarded the file).
            i.action == Intent.ACTION_SEND && i.type == "application/pdf" ->
                @Suppress("DEPRECATION")
                i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            else -> null
        }
    }
}
