package ir.atieh.formocr.pipeline

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build

/** Decode the SDK’s upright, perspective-corrected JPEG as software pixels. */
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
    return context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    } ?: error("Cannot decode scanner image")
}

/**
 * Entry for document SDK output only. The SDK already located and rectified the page:
 * never run PageLocator, custom corner refinement or perspective warping again.
 * The Gray entry and the existing OCR/table algorithms remain unchanged.
 * Caller owns the bitmap and may recycle it after this synchronous call.
 */
fun ScanPipeline.run(bitmap: Bitmap): ScanPipeline.Result {
    val started = System.currentTimeMillis()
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
    val choice = OcrPrep.choose(gray)
    return ScanPipeline.Result(
        source = gray, quad = null, quadSource = PageLocator.Source.DOCUMENT_SCANNER,
        clipped = false, rectified = gray, corrected = gray,
        ocr = choice.image, ocrLabel = choice.labelFa,
        quality = ScanQuality.analyze(gray), displayRotation = 0,
        notes = listOf("برش و اصلاح پرسپکتیو توسط اسکنر سند"),
        elapsedMs = System.currentTimeMillis() - started
    )
}
