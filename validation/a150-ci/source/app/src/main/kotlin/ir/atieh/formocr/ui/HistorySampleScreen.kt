package ir.atieh.formocr.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import ir.atieh.formocr.data.Cell
import ir.atieh.formocr.data.Record
import ir.atieh.formocr.pipeline.Gray
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun HistorySampleScreen(records: List<Record>, record: Record?, cells: List<Cell>, page: Gray?,
                                 scale: Float, onOpen: (Long) -> Unit,
                                 onSave: (Cell, String, (Boolean, String) -> Unit) -> Unit, onBack: () -> Unit) {
    var selectedId by remember { mutableStateOf<Long?>(records.firstOrNull()?.id) }
    LaunchedEffect(selectedId) { selectedId?.let(onOpen) }
    var selected by remember(selectedId) { mutableStateOf<Cell?>(null) }
    var text by remember(selected) { mutableStateOf(selected?.correctedText ?: selected?.normalizedText ?: "") }
    var saving by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var bitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    fun releasePreview() {
        bitmap?.asAndroidBitmap()?.let {
            if(!it.isRecycled) it.recycle()
            ir.atieh.formocr.pipeline.AppLog.add("Lab: released page bitmap, heap=${Runtime.getRuntime().totalMemory()/1024/1024}MB")
        }
        bitmap = null
    }
    DisposableEffect(Unit) { onDispose { releasePreview() } }
    LaunchedEffect(page, selectedId) {
        releasePreview()
        var candidate: ImageBitmap? = null
        try {
            if(page != null) {
                withContext(Dispatchers.Default) { candidate = page.previewBitmap(1400) }
                bitmap = candidate
            }
        } finally {
            if(candidate !== bitmap) candidate?.asAndroidBitmap()?.recycle()
        }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("افزودن نمونه از تصویر", style = MaterialTheme.typography.titleLarge)
        if(records.isEmpty()) Text("ابتدا یک فرم اسکن کنید")
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            records.forEach { item -> FilterChip(selectedId == item.id, enabled = !saving,
                onClick = { selectedId = item.id }, label = { Text(item.title ?: "اسکن ${item.id}") }) }
        }
        Text("روی خانهٔ جدول بزنید، متن را اصلاح و به‌عنوان نمونه ذخیره کنید.")
        if(record?.id == selectedId && page != null && bitmap != null) {
            val image = bitmap!!
            Canvas(Modifier.fillMaxWidth().weight(1f).pointerInput(page, cells, scale, saving) {
                detectTapGestures { tap ->
                    if(!saving) {
                        val (fit, ox, oy) = CellOverlayMath.contain(page.w, page.h, size.width.toFloat(), size.height.toFloat())
                        val x = (tap.x - ox) / fit / scale; val y = (tap.y - oy) / fit / scale
                        selected = cells.firstOrNull { c -> c.cellLeft != null && c.cellTop != null && c.cellRight != null && c.cellBottom != null &&
                            x >= c.cellLeft!! && x < c.cellRight!! && y >= c.cellTop!! && y < c.cellBottom!! }
                    }
                }
            }) {
                val (fit, ox, oy) = CellOverlayMath.contain(page.w, page.h, size.width, size.height)
                drawImage(image, dstOffset = IntOffset(ox.toInt(), oy.toInt()), dstSize = IntSize((page.w * fit).toInt().coerceAtLeast(1), (page.h * fit).toInt().coerceAtLeast(1)))
                cells.forEach { c ->
                    if(c.cellLeft != null && c.cellTop != null && c.cellRight != null && c.cellBottom != null)
                        drawRect(Color(0xFF008577), Offset(ox + c.cellLeft!! * scale * fit, oy + c.cellTop!! * scale * fit),
                            Size((c.cellRight!! - c.cellLeft!!) * scale * fit, (c.cellBottom!! - c.cellTop!!) * scale * fit), style = Stroke(1f))
                }
            }
        } else { Text(if(records.isEmpty()) "" else "در حال بارگذاری؛ اگر تصویر در دسترس نیست سند را دوباره اسکن کنید."); Spacer(Modifier.weight(1f)) }
        if(message.isNotBlank()) Text(message)
        TextButton(enabled = !saving, onClick = onBack) { Text("بازگشت") }
    }
    selected?.let { cell ->
        AlertDialog(onDismissRequest = { if(!saving) selected = null }, title = { Text("اصلاح خانه") },
            text = { Column {
                Text("مقدار OCR: ${cell.rawText}")
                OutlinedTextField(value = text, onValueChange = { text = it }, enabled = !saving, label = { Text("متن صحیح") })
            } }, confirmButton = { TextButton(enabled = !saving && text.isNotBlank(), onClick = {
                saving = true
                onSave(cell, text) { ok, result -> saving = false; message = result; if(ok) selected = null }
            }) { Text("ذخیره به عنوان نمونه آموزش") } }, dismissButton = { TextButton(enabled = !saving, onClick = { selected = null }) { Text("انصراف") } })
    }
}
