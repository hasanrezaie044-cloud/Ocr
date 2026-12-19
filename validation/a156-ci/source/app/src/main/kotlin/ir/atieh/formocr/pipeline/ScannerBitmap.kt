package ir.atieh.formocr.pipeline

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import android.net.Uri

/** Decode JPEG storage pixels, then apply EXIF exactly once on every Android version.
 * Do not derive a target width/height from EXIF dimension tags or decoder metadata:
 * Samsung may report different storage/upright dimensions. Only a uniform scale is allowed.
 */
fun loadScannerBitmap(context: Context, uri: Uri): Bitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Invalid scanner image" }
    val plan = ScannerDecodePlan.compute(bounds.outWidth, bounds.outHeight,
        Runtime.getRuntime().maxMemory(), ScanPipeline.MAX_WARP_LONG_EDGE)
    AppLog.add("Capture decode budget: sample=${plan.sample}, target=${plan.width}x${plan.height}, estimatedPeakMB=${plan.peakBytes / (1024 * 1024)}")
    var bitmap = context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = plan.sample })
    } ?: error("Cannot decode scanner image")
    // BitmapFactory never applies EXIF itself; one explicit transform preserves the full frame.
    try {
        // Use the actual decoded dimensions for rounding and aspect preservation.
        val scale = minOf(1.0, ScanPipeline.MAX_WARP_LONG_EDGE.toDouble() / maxOf(bitmap.width, bitmap.height))
        if (scale < 1.0) {
            val scaled = Bitmap.createScaledBitmap(bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1), true)
            if (scaled !== bitmap) bitmap.recycle()
            bitmap = scaled
        }
        val exif = context.contentResolver.openInputStream(uri)?.use { ExifInterface(it) }
            ?: error("Cannot read camera image orientation")
        AppLog.add("Capture decode: JPEG=${bounds.outWidth}x${bounds.outHeight}, sampled=${bitmap.width}x${bitmap.height}, EXIF=${exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)}, rotation=${exif.rotationDegrees}, flipped=${exif.isFlipped}")
        if (!exif.isFlipped && exif.rotationDegrees == 0) return bitmap
        val matrix = Matrix().apply {
            if (exif.isFlipped) postScale(-1f, 1f)
            postRotate(exif.rotationDegrees.toFloat())
        }
        val upright = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (upright !== bitmap) bitmap.recycle()
        AppLog.add("Capture decode: upright=${upright.width}x${upright.height}; full frame, no crop")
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
