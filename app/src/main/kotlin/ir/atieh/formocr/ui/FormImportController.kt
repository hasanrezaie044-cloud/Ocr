package ir.atieh.formocr.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import ir.atieh.formocr.pipeline.AppLog
import ir.atieh.formocr.pipeline.Gray
import ir.atieh.formocr.pipeline.ImageLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Everything the app needs to get an image or a PDF page in, with no screen in
 * between.
 *
 * The old flow pushed an «ورود تصویر» page whose two buttons were exactly the
 * two the home screen already showed, so importing a photo cost an extra tap and
 * an extra back press. Here the home screen owns two system pickers directly:
 *
 *  * the **Android Photo Picker** for a photo (no storage permission, no app
 *    chrome, works down to Android 8 via the backport);
 *  * the **SAF document picker** for a PDF or an image file.
 *
 * A multi-page PDF is never silently halved: its page count is exposed so the
 * caller can ask which page to read.
 */
class FormImportHandle internal constructor() {
    var busy: String? by mutableStateOf(null)
        internal set

    /** Pages of the PDF waiting for a page choice; 0 when nothing is pending. */
    var pdfPages: Int by mutableStateOf(0)
        internal set
    var pdfName: String? by mutableStateOf(null)
        internal set

    internal var launchImageAction: () -> Unit = {}
    internal var launchDocumentAction: () -> Unit = {}
    internal var choosePageAction: (Int) -> Unit = {}
    internal var dismissAction: () -> Unit = {}

    fun pickImage() = launchImageAction()
    fun pickDocument() = launchDocumentAction()
    fun choosePage(page: Int) = choosePageAction(page)
    fun dismissPages() {
        pdfPages = 0
        pdfName = null
        dismissAction()
    }

    val isBusy: Boolean get() = busy != null
}

@Composable
fun rememberFormImport(
    onImage: (Gray, String) -> Unit,
    onError: (String) -> Unit
): FormImportHandle {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val handle = remember { FormImportHandle() }
    val imageCb = rememberUpdatedState(onImage)
    val errorCb = rememberUpdatedState(onError)
    var pendingPdf by remember { mutableStateOf<Uri?>(null) }

    fun decode(uri: Uri, page: Int?) {
        scope.launch {
            handle.busy = if (page == null) "در حال خواندن فایل…" else "در حال خواندن صفحهٔ ${page + 1}…"
            try {
                val pages = withContext(Dispatchers.IO) { ImageLoader.pdfPageCount(context, uri) }
                if (pages > 1) {
                    pendingPdf = uri
                    handle.pdfPages = pages
                    handle.pdfName = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                    if (page == null) {
                        AppLog.add("ورود: PDF با $pages صفحه — انتظار برای انتخاب صفحه")
                        handle.busy = null
                        return@launch
                    }
                } else {
                    handle.pdfPages = 0
                    handle.pdfName = null
                }
                val pageIndex = page ?: 0
                val result = withContext(Dispatchers.IO) {
                    ImageLoader.fromUriDetailed(context, uri, pageIndex = pageIndex)
                }
                result.fold(
                    onSuccess = { loaded ->
                        val base = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                            ?: if (pages > 1) "PDF" else "گالری"
                        val label = if (pages > 1) "$base ص${pageIndex + 1}" else base
                        AppLog.add("ورود: ${loaded.gray.w}×${loaded.gray.h} از $label")
                        imageCb.value(loaded.gray, label)
                    },
                    onFailure = { t ->
                        AppLog.add("ورود: خواندن فایل ناموفق", t)
                        errorCb.value("خواندن فایل ممکن نشد: ${t.message ?: t.javaClass.simpleName}")
                    }
                )
            } catch (t: Throwable) {
                AppLog.add("ورود: خطای غیرمنتظره", t)
                errorCb.value(t.message ?: t.javaClass.simpleName)
            } finally {
                handle.busy = null
            }
        }
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) AppLog.add("ورود: انتخاب تصویر لغو شد") else decode(uri, null)
    }
    val docPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            AppLog.add("ورود: انتخاب سند لغو شد")
        } else {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            decode(uri, null)
        }
    }

    handle.launchImageAction = {
        imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    handle.launchDocumentAction = { docPicker.launch(arrayOf("application/pdf", "image/*")) }
    handle.choosePageAction = { page -> pendingPdf?.let { decode(it, page) } }
    handle.dismissAction = { pendingPdf = null }
    return handle
}
