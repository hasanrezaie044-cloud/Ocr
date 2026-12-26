package ir.atieh.formocr.ui

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import android.graphics.Bitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import ir.atieh.formocr.pipeline.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ScanPreviewScreen(page: Gray, onSend: (Gray) -> Unit, onDelete: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(ScanMode.SMART) }
    var rendered by remember(page) { mutableStateOf<ImageBitmap?>(null) }
    var rendering by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    BackHandler { if(!saving) onDelete() }
    LaunchedEffect(page, mode) {
        rendering = true
        rendered = null
        runCatching { withContext(Dispatchers.Default) {
            val output = ImageOps.downscale(ScanPresentation.render(page, mode), 1280)
            ensureActive()
            previewDisplayBitmap(output).asImageBitmap()
        } }.onSuccess { rendered = it }.onFailure {
            if(it is CancellationException) throw it
            message = "نمایش فیلتر ناموفق: ${it.message}"
        }
        rendering = false
    }
    fun save() {
        if(rendered == null || saving || rendering) return
        val selectedMode = mode
        saving = true
        scope.launch {
            message = runCatching {
                val image = withContext(Dispatchers.Default) { ScanPresentation.render(page, selectedMode) }
                withContext(Dispatchers.IO) { savePreviewToGallery(context, image) }
                "تصویر در گالری ذخیره شد"
            }.getOrElse { if(it is CancellationException) throw it; "ذخیره ناموفق: ${it.message}" }
            saving = false
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if(it) save() else { message = "برای ذخیره در گالری، اجازهٔ حافظه لازم است" }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("پیش‌نمایش اسکن", style = MaterialTheme.typography.titleLarge)
        Text("برای خواندن متن، حالت اسکن هوشمند را انتخاب کنید", style = MaterialTheme.typography.bodySmall)
        rendered?.let { Image(it, "تصویر اسکن با فیلتر انتخاب‌شده", Modifier.fillMaxWidth().weight(1f)) }
            ?: Spacer(Modifier.weight(1f))
        if(rendering || saving) LinearProgressIndicator(Modifier.fillMaxWidth())
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for(filter in listOf(ScanMode.ORIGINAL, ScanMode.SMART, ScanMode.BLACK_WHITE, ScanMode.MAGIC_COLOR, ScanMode.GRAYSCALE)) {
                FilterChip(selected = mode == filter, enabled = !saving, onClick = { mode = filter }, label = { Text(filter.labelFa) })
            }
        }
        if(message.isNotEmpty()) Text(message)
        OutlinedButton(enabled = rendered != null && !rendering && !saving, onClick = {
            if(Build.VERSION.SDK_INT < 29 && androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                permission.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
            else save()
        }, modifier = Modifier.fillMaxWidth()) { Text("ذخیره در گالری") }
        Button(enabled = rendered != null && !rendering && !saving, onClick = {
            val selectedMode = mode
            saving = true
            scope.launch {
                try {
                    val fullPage = withContext(Dispatchers.Default) { Enhancer.present(page, selectedMode) }
                    onSend(fullPage)
                } catch(error: CancellationException) { throw error }
                  catch(error: Exception) { message = "فیلتر ناموفق: ${error.message}" }
                finally { saving = false }
            }
        }, modifier = Modifier.fillMaxWidth()) { Text("ارسال به موتور OCR") }
        TextButton(enabled = !saving, onClick = onDelete, modifier = Modifier.fillMaxWidth()) { Text("حذف") }
    }
}

internal fun savePreviewToGallery(context: Context, page: Gray) {
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "FormOCR_${System.currentTimeMillis()}.jpg")
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        if(Build.VERSION.SDK_INT >= 29) {
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/FormOCR")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
    }
    val resolver = context.contentResolver
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("ساخت تصویر ممکن نشد")
    try {
        val bitmap = previewDisplayBitmap(page, Bitmap.Config.ARGB_8888)
        try { resolver.openOutputStream(uri)?.use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, it)) }
            ?: error("نوشتن تصویر ممکن نشد") } finally { bitmap.recycle() }
        if(Build.VERSION.SDK_INT >= 29) check(resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null) > 0)
    } catch(t: Throwable) { resolver.delete(uri, null, null); throw t }
}

/** Preview uses half-sized RGB_565 storage; gallery export keeps full-resolution ARGB. */
private fun previewDisplayBitmap(page: Gray, config: Bitmap.Config = Bitmap.Config.RGB_565): Bitmap {
    val bitmap = Bitmap.createBitmap(page.w, page.h, config)
    try {
        val row = IntArray(page.w)
        for(y in 0 until page.h) {
            for(x in row.indices) {
                val value = page.data[y*page.w+x].toInt() and 255
                row[x] = (255 shl 24) or (value shl 16) or (value shl 8) or value
            }
            bitmap.setPixels(row, 0, page.w, 0, y, page.w, 1)
        }
        return bitmap
    } catch(error: Throwable) { bitmap.recycle(); throw error }
}
