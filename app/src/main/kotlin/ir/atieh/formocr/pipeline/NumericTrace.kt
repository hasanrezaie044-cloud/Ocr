package ir.atieh.formocr.pipeline

import android.content.Context
import android.graphics.Bitmap
import org.json.JSONObject
import java.io.File
import java.io.DataOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Explicit one-shot, local-only evidence. No training/model or database writes. */
object NumericTrace {
    const val PREF = "numeric_trace_next"
    private fun prefs(c: Context) = c.getSharedPreferences("form_ocr_prefs", Context.MODE_PRIVATE)
    private fun root(c: Context) = File(c.cacheDir, "numeric_trace")
    fun armed(c: Context) = prefs(c).getBoolean(PREF, false)
    fun arm(c: Context, value: Boolean) { prefs(c).edit().putBoolean(PREF, value).apply() }

    @Synchronized fun start(c: Context, page: Gray, prepared: Gray): Session? {
        if (!armed(c)) return null
        arm(c, false)
        if (Runtime.getRuntime().maxMemory() < 256L * 1024 * 1024 ||
            page.w.toLong() * page.h > 8_000_000 || prepared.w.toLong() * prepared.h > 8_000_000) {
            AppLog.add("ثبت تشخیصی انجام نشد: بودجهٔ حافظه برای تصاویر اضافی کافی نیست؛ OCR بدون تغییر ادامه یافت")
            return null
        }
        return safe {
            val root = root(c).apply { mkdirs() }
            root.listFiles()?.filter { it.isDirectory }?.sortedByDescending { it.lastModified() }
                ?.drop(1)?.forEach { it.deleteRecursively() }
            val dir = File(root, UUID.randomUUID().toString()).apply { check(mkdirs()) }
            png(File(dir, "reference.png"), page)
            png(File(dir, "prepared.png"), prepared)
            File(dir, "session.json").writeText(JSONObject().apply {
                put("id", dir.name); put("created_at_ms", System.currentTimeMillis())
                put("width", page.w); put("height", page.h)
                put("frame_sha256", GeometryFrame.of(page).sha256)
                put("scope", "numeric cells only; first 3 and last row; serial, hours, km, toll; at most 16 cells")
                put("status", "diagnostic capture; not proof that the record was saved")
                put("tensor_format", "32x128 row-major IEEE754 float32 big-endian; ink-positive; PNG is visualization only")
                val model = File(c.filesDir, "digits_crnn.onnx")
                put("model_sha256", if (model.isFile) java.security.MessageDigest.getInstance("SHA-256")
                    .digest(model.readBytes()).joinToString("") { "%02x".format(it) } else "unavailable")
            }.toString(2))
            AppLog.add("تشخیص خانه‌ها: ثبت اختیاری آغاز شد؛ session=${dir.name}، فقط همین اجرای دارای جدول")
            Session(dir, page)
        }
    }

    class Session internal constructor(private val dir: File, private val page: Gray) {
        private var count = 0
        fun observer(row: Int, lastRow: Int, column: TableColumn, rect: CellRect, crop: Gray):
            ((FloatArray?, DigitRecognizer.Reading?, NumericReader.Result) -> Unit)? {
            if (count >= 16 || !selected(row, lastRow, column.key)) return null
            count++
            val stem = "cell_$count"
            return { tensor, reading, result ->
                safe {
                    png(File(dir, "${stem}_prepared_crop.png"), crop)
                    // Diagnostic reference crop only: same stored rectangle, no re-location.
                    val x0 = rect.left.toInt().coerceIn(0, page.w - 1)
                    val y0 = rect.top.toInt().coerceIn(0, page.h - 1)
                    val x1 = rect.right.toInt().coerceIn(x0 + 1, page.w)
                    val y1 = rect.bottom.toInt().coerceIn(y0 + 1, page.h)
                    val raw = Gray.of(x1 - x0, y1 - y0)
                    for (y in 0 until raw.h) System.arraycopy(page.data, (y+y0)*page.w+x0, raw.data, y*raw.w, raw.w)
                    png(File(dir, "${stem}_reference_crop.png"), raw)
                    if (tensor != null) {
                        DataOutputStream(File(dir, "${stem}_tensor.f32be").outputStream().buffered()).use { out -> tensor.forEach { out.writeFloat(it) } }
                        png(File(dir, "${stem}_tensor.png"), Gray(128, 32,
                            ByteArray(tensor.size) { (255 - (tensor[it] * 255).toInt().coerceIn(0,255)).toByte() }))
                    }
                    File(dir, "${stem}.json").writeText(JSONObject().apply {
                        put("row", row); put("column", column.key)
                        put("rect", org.json.JSONArray(listOf(rect.left, rect.top, rect.right, rect.bottom)))
                        put("crop_width", crop.w); put("crop_height", crop.h)
                        put("model_invoked", tensor != null)
                        put("raw_model", reading?.text ?: JSONObject.NULL)
                        put("model_confidence", reading?.confidence ?: JSONObject.NULL)
                        put("reader_raw", result.value?.raw ?: JSONObject.NULL)
                        put("reader_normalized", result.value?.normalized ?: JSONObject.NULL)
                        put("blank", result.blank); put("note", result.note ?: JSONObject.NULL)
                        put("stage", "NumericReader result before document persistence; no second inference")
                    }.toString(2))
                }
                Unit
            }
        }
    }

    internal fun selected(row: Int, last: Int, key: String) =
        (row in 1..3 || row == last) && key in setOf("serial", "hours", "km", "toll")

    /** Caller explicitly picks the destination. Snapshot available files; never upload. */
    @Synchronized fun export(c: Context, destination: android.net.Uri) {
        val dir = root(c).listFiles()?.filter { it.isDirectory && File(it, "session.json").isFile }
            ?.maxByOrNull { it.lastModified() } ?: error("بسته‌ای نیست؛ ابتدا ثبت را فعال و یک اسکن تازه انجام دهید")
        c.contentResolver.openOutputStream(destination, "wt")?.use { output ->
            ZipOutputStream(output).use { zip ->
                dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") }?.sortedBy { it.name }?.forEach { file ->
                    zip.putNextEntry(ZipEntry(file.name)); file.inputStream().use { it.copyTo(zip) }; zip.closeEntry()
                }
            }
        } ?: error("مقصد خروجی باز نشد")
    }

    @Synchronized fun clear(c: Context) {
        arm(c, false)
        root(c).deleteRecursively()
    }

    private fun png(file: File, gray: Gray) {
        val bitmap = Bitmap.createBitmap(gray.w, gray.h, Bitmap.Config.ARGB_8888)
        try {
            val row = IntArray(gray.w)
            for (y in 0 until gray.h) {
                for (x in row.indices) { val v = gray[x,y]; row[x] = (0xff shl 24) or (v shl 16) or (v shl 8) or v }
                bitmap.setPixels(row,0,gray.w,0,y,gray.w,1)
            }
            // Publish only complete files so export during capture cannot copy half a PNG.
            val temporary = File(file.parentFile, file.name + ".tmp")
            temporary.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
            check(temporary.renameTo(file))
        } finally { bitmap.recycle() }
    }
    @Synchronized private fun <T> safe(block: () -> T): T? = try { block() }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { AppLog.add("ثبت تشخیصی ناموفق؛ OCR بدون تغییر ادامه یافت", e); null }
}
