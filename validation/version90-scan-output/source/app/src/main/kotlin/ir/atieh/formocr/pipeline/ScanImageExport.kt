package ir.atieh.formocr.pipeline

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

/** Independent cache derivative; never replace Record.imagePath or its geometry. */
object ScanImageExport {
    /** Decode at stored resolution, not at the review screen's working width. */
    fun decode(source: File): Gray {
        val options = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        BitmapFactory.decodeFile(source.absolutePath, options)
        check(options.outWidth > 0 && options.outHeight > 0) { "Invalid scan image" }
        // Bound allocations rather than silently downsampling a supposedly full-size export.
        check(options.outWidth.toLong() * options.outHeight <= 12_000_000L) { "Scan too large for full-resolution export" }
        val bitmap = BitmapFactory.decodeFile(source.absolutePath,
            BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888; inScaled = false })
            ?: error("Cannot decode scan image")
        return try {
            val data = ByteArray(bitmap.width * bitmap.height)
            val row = IntArray(bitmap.width)
            for (y in 0 until bitmap.height) {
                bitmap.getPixels(row,0,bitmap.width,0,y,bitmap.width,1)
                for (x in row.indices) {
                    val c = row[x]
                    data[y * bitmap.width + x] = ((((c shr 16) and 255) * 299 +
                        ((c shr 8) and 255) * 587 + (c and 255) * 114) / 1000).toByte()
                }
            }
            Gray(bitmap.width, bitmap.height, data)
        } finally { bitmap.recycle() }
    }

    fun create(context: Context, source: File, mode: ScanMode = ScanMode.SMART): File {
        check(source.isFile)
        val dir = File(context.cacheDir,"scans").apply { check(isDirectory || mkdirs()) }
        val output = File.createTempFile("scan_final_", ".jpg", dir)
        try {
            ScanOutput.export({ decode(source) }, { page ->
                val bitmap = Bitmap.createBitmap(page.w,page.h,Bitmap.Config.ARGB_8888)
                try {
                    val row = IntArray(page.w)
                    for (y in 0 until page.h) {
                        for (x in row.indices) {
                            val v = page[x,y]; row[x] = (255 shl 24) or (v shl 16) or (v shl 8) or v
                        }
                        bitmap.setPixels(row,0,page.w,0,y,page.w,1)
                    }
                    output.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG,95,it)) }
                } finally { bitmap.recycle() }
                AppLog.add("Scan final export: mode=${mode.name}; ${page.w}x${page.h}; separate cache derivative")
            }, mode)
            check(output.length() > 0)
            return output
        } catch (t: Throwable) { output.delete(); throw t }
    }
}
