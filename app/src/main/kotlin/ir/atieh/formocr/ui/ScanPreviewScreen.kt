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
import androidx.compose.ui.graphics.asAndroidBitmap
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
    var rendered by remember(page) { mutableStateOf<Pair<Gray, ImageBitmap>?>(null) }
    var rendering by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    BackHandler { if(!saving) onDelete() }
    LaunchedEffect(page, mode) {
        rendering = true
        rendered = null
        runCatching { withContext(Dispatchers.Default) {
            val output = Enhancer.present(page, mode)
            output to output.previewBitmap()
        } }.onSuccess { rendered = it }.onFailure { message = "نمایش فیلتر ناموفق: ${it.message}" }
        rendering = false
    }
    fun save() {
        val image = rendered?.first ?: return
        if(saving || rendering) return
        saving = true
        scope.launch {
            message = runCatching { withContext(Dispatchers.IO) { savePreviewToGallery(context, image) }; "تصویر در گالری ذخیره شد" }
                .getOrElse { "ذخیره ناموفق: ${it.message}" }
            saving = false
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if(it) save() else { message = "برای ذخیره در گالری، اجازهٔ حافظه لازم است" }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("پیش‌نمایش اسکن", style = MaterialTheme.typography.titleLarge)
        Text("برای خواندن متن، حالت اسکن هوشمند را انتخاب کنید", style = MaterialTheme.typography.bodySmall)
        rendered?.let { Image(it.second, "تصویر اسکن با فیلتر انتخاب‌شده", Modifier.fillMaxWidth().weight(1f)) }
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
        Button(enabled = rendered != null && !rendering && !saving, onClick = { rendered?.first?.let(onSend) }, modifier = Modifier.fillMaxWidth()) { Text("ارسال به موتور OCR") }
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
        val bitmap = page.toImageBitmap().asAndroidBitmap()
        try { resolver.openOutputStream(uri)?.use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, it)) }
            ?: error("نوشتن تصویر ممکن نشد") } finally { bitmap.recycle() }
        if(Build.VERSION.SDK_INT >= 29) check(resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null) > 0)
    } catch(t: Throwable) { resolver.delete(uri, null, null); throw t }
}
