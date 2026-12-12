package ir.atieh.formocr.ui

import androidx.compose.material.icons.filled.PictureAsPdf
import ir.atieh.formocr.ui.theme.OutlinePillButton
import ir.atieh.formocr.ui.theme.PillButton
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ir.atieh.formocr.pipeline.AppLog
import ir.atieh.formocr.pipeline.Gray
import ir.atieh.formocr.pipeline.ImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import ir.atieh.formocr.pipeline.PersianText
import androidx.compose.foundation.layout.fillMaxWidth

/**
 * Gallery / file import.
 *
 * Two things here matter more than they look:
 *
 *  * **`OpenDocument`, not `GetContent`.**  `GetContent` asks for a generic
 *    content stream; on Samsung's gallery (and several file managers) it
 *    returns a provider URI the app then cannot reopen, which is why picking a
 *    file appeared to do nothing at all.  `OpenDocument` returns a stable,
 *    re-openable `content://` handle with a persisted read grant, so the file
 *    can be read twice (bounds pass, then pixels) and the URI survives a
 *    process restart.
 *  * **The failure text is selectable.**  The user's report was "nothing
 *    happens"; a silent failure is unfixable from a screenshot.  Errors are
 *    shown verbatim, with a copy button, so a real message can be relayed
 *    instead of a description of the symptom.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportScreen(
    onPicked: (Gray, String) -> Unit,
    onBack: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    /**
     * A PDF can have more than one page, and this app's own export does.
     *
     * Reading only page 0 used to be invisible: the import "worked", and the
     * rows that lived on page 2 were simply absent from the document with no
     * indication that anything had been left out.  After picking a multi-page
     * PDF the user is now told the page count and shown a button per page.
     */
    var pdfPages by remember { mutableStateOf(0) }
    var pdfUri by remember { mutableStateOf<Uri?>(null) }
    var pageIndex by remember { mutableStateOf(0) }

    fun handle(uri: Uri, page: Int? = null) {
        AppLog.add(
            "گالری: فایل انتخاب شد ${uri.scheme}://${uri.authority}" +
                if (page != null) " (صفحهٔ ${page + 1})" else ""
        )
        scope.launch {
            loading = true
            error = null
            try {
                // Count the pages before decoding, so a two-page PDF can be
                // announced rather than halved.
                val pages = withContext(Dispatchers.IO) {
                    ImageLoader.pdfPageCount(ctx, uri)
                }
                if (pages > 1) {
                    pdfPages = pages
                    pdfUri = uri
                    AppLog.add("گالری: فایل PDF با $pages صفحه")
                    // Do not navigate away before the user selects a page.
                    if (page == null) return@launch
                } else {
                    pdfPages = 0
                    pdfUri = null
                }
                pageIndex = page ?: 0
                val result = withContext(Dispatchers.IO) {
                    ImageLoader.fromUriDetailed(ctx, uri, pageIndex = pageIndex)
                }
                result.fold(
                    onSuccess = { loaded ->
                        val base = uri.lastPathSegment?.substringAfterLast('/') ?: "گالری"
                        val name = if (pages > 1) "$base ص${pageIndex + 1}" else base
                        onPicked(loaded.gray, name)
                    },
                    onFailure = { t ->
                        error = t.message ?: t.javaClass.simpleName
                    }
                )
            } catch (t: Throwable) {
                error = t.message ?: t.javaClass.simpleName
            } finally {
                loading = false
            }
        }
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        // A null here means the picker was cancelled, but it is also what some
        // Samsung pickers return when the *filter* excludes everything on the
        // device.  Logging it distinguishes "user backed out" from "the picker
        // refused to show any file", which look identical in the UI.
        AppLog.add(if (uri == null) "گالری: انتخاب لغو شد یا فایلی قابل نمایش نبود"
                   else "گالری: Uri دریافت شد")
        if (uri != null) {
            // Keep the grant across a restart: the pipeline reads the file on a
            // worker thread and the review screen may re-read it later.
            runCatching {
                ctx.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            handle(uri)
        }
    }

    // A separate picker for the share-sheet style "choose from gallery" that
    // only offers images; used by the secondary button so a user who knows the
    // file is a photo never has to wade through documents.
    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        AppLog.add(if (uri == null) "گالری تصاویر: انتخاب لغو شد" else "گالری تصاویر: Uri دریافت شد")
        uri?.let { handle(it) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = { Text("ورود تصویر یا PDF") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowForward, contentDescription = "بازگشت")
                    }
                }
            )
        }
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(28.dp)
            ) {
                Box(
                    Modifier
                        .size(104.dp)
                        .background(
                            MaterialTheme.colorScheme.primaryContainer,
                            androidx.compose.foundation.shape.RoundedCornerShape(34.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.PhotoLibrary,
                        contentDescription = null,
                        modifier = Modifier.size(44.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                Spacer(Modifier.height(22.dp))
                Text(
                    "فرم را وارد کنید",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "تصویری از فرم را انتخاب کنید. تصویر باید کامل و خوانا باشد؛ " +
                        "تصاویر کج یا ناقص باعث می‌شوند جدول درست تشخیص داده نشود.",
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(24.dp))
                if (loading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("در حال خواندن تصویر…")
                    }
                } else {
                    PillButton(
                        text = "انتخاب فایل تصویری یا PDF",
                        onClick = {
                            // "image/*" plus PDF: a scanned form is very often a PDF,
                            // and the picker must not hide that case.
                            AppLog.add("گالری: باز کردن انتخاب‌گر فایل")
                            picker.launch(
                                arrayOf("image/*", "application/pdf")
                            )
                        },
                        icon = Icons.Default.PictureAsPdf,
                        height = 56.dp
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinePillButton(
                        text = "فقط از گالری تصاویر",
                        onClick = { imagePicker.launch("image/*") },
                        icon = Icons.Default.PhotoLibrary,
                        height = 48.dp
                    )
                }
                if (pdfPages > 1) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "این PDF $pdfPages صفحه دارد. صفحه‌ای را که فرم روی آن است انتخاب کنید:",
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        for (p in 0 until pdfPages) {
                            OutlinedButton(
                                onClick = { pdfUri?.let { handle(it, p) } },
                                enabled = !loading,
                                modifier = Modifier.padding(horizontal = 3.dp)
                            ) {
                                Text(
                                    "صفحهٔ ${PersianText.toPersianDigits((p + 1).toString())}",
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }
                }
                error?.let { message ->
                    Spacer(Modifier.height(20.dp))
                    Card {
                        Column(Modifier.padding(14.dp)) {
                            Text(
                                "این فایل خوانده نشد",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.titleSmall
                            )
                            Spacer(Modifier.height(6.dp))
                            // Selectable so the message can be copied out by hand;
                            // the diagnostics screen has a one-tap copy for the
                            // whole report.
                            SelectionContainer {
                                Text(
                                    message,
                                    textAlign = TextAlign.Start,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = { error = null }) { Text("بستن") }
                }
            }
        }
    }
}
