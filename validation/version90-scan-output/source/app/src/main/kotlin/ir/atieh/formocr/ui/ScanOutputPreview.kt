package ir.atieh.formocr.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ir.atieh.formocr.pipeline.ScanImageExport
import ir.atieh.formocr.pipeline.ScanMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Separate from the cell-overlay viewer: its coordinates must never be warped. */
@Composable
internal fun ScanOutputPreview(name: String?, mode: ScanMode) {
    val context = LocalContext.current
    var open by remember(name) { mutableStateOf(false) }
    TextButton(enabled = name != null, onClick = { open = true }) { Text("پیش‌نمایش فایل اسکن نهایی") }
    if (open) {
        var image by remember(name,mode) { mutableStateOf<ImageBitmap?>(null) }
        var error by remember(name,mode) { mutableStateOf<String?>(null) }
        LaunchedEffect(name,mode) {
            try {
                image = withContext(Dispatchers.IO) {
                    require(name != null && name == File(name).name)
                    val source = File(File(context.filesDir,"pages"),name)
                    val encoded = ScanImageExport.create(context,source,mode)
                    try { ScanImageExport.decode(encoded).previewBitmap(1600) }
                    finally { encoded.delete() }
                }
            } catch (cancel: CancellationException) { throw cancel
            } catch (_: Exception) { error = "ساخت پیش‌نمایش اسکن ناموفق بود" }
        }
        Dialog(onDismissRequest = { open=false }, properties = DialogProperties(usePlatformDefaultWidth=false)) {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().padding(12.dp)) {
                    Text("خروجی اسکن — ${mode.labelFa}",style=MaterialTheme.typography.titleMedium)
                    Text("این تصویر همان مسیر JPEG خروجی را دارد؛ کادرهای اصلاح سلول روی تصویر اصلی باقی می‌مانند.",
                        style=MaterialTheme.typography.bodySmall)
                    Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=androidx.compose.ui.Alignment.Center) {
                        val shown = image
                        if(shown != null) Image(shown,"فایل نهایی اسکن",Modifier.fillMaxSize(),contentScale=ContentScale.Fit)
                        else if(error != null) Text(error!!) else CircularProgressIndicator()
                    }
                    TextButton(onClick={open=false}) { Text("بازگشت؛ ذخیره از گزینهٔ عکس JPEG") }
                }
            }
        }
    }
}
