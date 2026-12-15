package ir.atieh.formocr.pipeline

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import android.net.Uri
import android.os.Build

/** Decode the original CameraX JPEG as software pixels (ImageDecoder applies EXIF). */
fun loadScannerBitmap(context: Context, uri: Uri): Bitmap {
    if (Build.VERSION.SDK_INT >= 28) {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = maxOf(info.size.width, info.size.height)
            if (longest > ScanPipeline.MAX_WARP_LONG_EDGE) {
                val scale = ScanPipeline.MAX_WARP_LONG_EDGE.toDouble() / longest
                decoder.setTargetSize(
                    (info.size.width * scale).toInt().coerceAtLeast(1),
                    (info.size.height * scale).toInt().coerceAtLeast(1)
                )
            }
        }
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Invalid scanner image" }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > ScanPipeline.MAX_WARP_LONG_EDGE) sample *= 2
    val bitmap = context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    } ?: error("Cannot decode scanner image")
    // BitmapFactory (API 26–27) does not apply the CameraX JPEG's EXIF itself.
    try {
        val exif = context.contentResolver.openInputStream(uri)?.use { ExifInterface(it) }
            ?: error("Cannot read camera image orientation")
        if (!exif.isFlipped && exif.rotationDegrees == 0) return bitmap
        val matrix = Matrix().apply {
            if (exif.isFlipped) postScale(-1f, 1f)
            postRotate(exif.rotationDegrees.toFloat())
        }
        val upright = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (upright !== bitmap) bitmap.recycle()
        return upright
    } catch (error: Exception) {
        bitmap.recycle()
        throw error
    }
}

/**
 * Raw camera entry: convert pixels only, then use exactly the existing Gray
 * pipeline for page location, perspective correction and OCR preparation.
 * Caller owns the bitmap and may recycle it after this synchronous call.
 */
suspend fun ScanPipeline.run(bitmap: Bitmap): ScanPipeline.Result {
    val gray = Gray.of(bitmap.width, bitmap.height)
    val row = IntArray(bitmap.width)
    for (y in 0 until bitmap.height) {
        bitmap.getPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1)
        for (x in row.indices) {
            val pixel = row[x]
            gray.data[y * gray.w + x] = (((pixel shr 16 and 255) * 299 +
                (pixel shr 8 and 255) * 587 + (pixel and 255) * 114) / 1000).toByte()
        }
    }
    val located = CapturePaperCorners.locate(bitmap, gray)
    CaptureOverlapDiagnostic.compare(located.quad,bitmap.width,bitmap.height)
    located.quad?.let { q ->
        AppLog.add(CaptureGuidance.message(CaptureQuadValidation.area(q)/(bitmap.width.toDouble()*bitmap.height),CaptureQuadValidation.ratio(q)))
    }
    AppLog.add("Paper size: unknown (no distance/reference); using measured edges with bounded OCR upscale")
    return run(gray, deskew = OpenCvDeskew::apply, capturePage = located, isoCapture = true)
}
