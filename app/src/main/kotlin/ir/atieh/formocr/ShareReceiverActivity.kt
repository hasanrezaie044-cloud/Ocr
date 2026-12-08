package ir.atieh.formocr

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import ir.atieh.formocr.pipeline.ImageLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Receives "share to" intents carrying a picture (scanner apps and gallery
 * apps both use this) and funnels it into the normal import path.
 *
 * Rather than duplicating the whole review flow here, the image is imported and
 * the user is sent to the main list with a confirmation: a share intent is a
 * one-shot and must not leave the app in a half-open editor if the user
 * backgrounds it.
 */
class ShareReceiverActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri: Uri? = intent?.getParcelableExtra(Intent.EXTRA_STREAM)
        if (uri == null) {
            finish()
            return
        }
        CoroutineScope(Dispatchers.Default).launch {
            val loaded = ImageLoader.fromUri(this@ShareReceiverActivity, uri)
            withContext(Dispatchers.Main) {
                if (loaded == null) {
                    Toast.makeText(
                        this@ShareReceiverActivity,
                        "تصویر قابل خواندن نبود", Toast.LENGTH_LONG
                    ).show()
                } else {
                    // Hand off to the main activity; it owns the pipeline and
                    // the database, so the share path cannot diverge from it.
                    startActivity(
                        Intent(this@ShareReceiverActivity, MainActivity::class.java)
                            .putExtra(EXTRA_PENDING_URI, uri.toString())
                    )
                }
                finish()
            }
        }
    }

    companion object {
        const val EXTRA_PENDING_URI = "pending_uri"
    }
}
