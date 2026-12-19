package ir.atieh.formocr.ui

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import ir.atieh.formocr.pipeline.Gray

/**
 * Convert the pipeline's greyscale buffer into something Compose can draw.
 *
 * The conversion goes through a single ARGB bitmap and is cached by the caller
 * (a full page is several megabytes); converting per frame would drop the
 * review screen to a slideshow.
 */
fun Gray.toImageBitmap(): ImageBitmap {
    val argb = IntArray(w * h)
    for (i in argb.indices) {
        val v = data[i].toInt() and 0xFF
        argb[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
    }
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    bmp.setPixels(argb, 0, w, 0, 0, w, h)
    return bmp.asImageBitmap()
}

/** Downscaled preview so the review canvas stays cheap on large pages. */
fun Gray.previewBitmap(maxDim: Int = 1400): ImageBitmap {
    if (w <= maxDim && h <= maxDim) return toImageBitmap()
    val f = maxDim.toDouble() / maxOf(w, h)
    val nw = maxOf(1, (w * f).toInt())
    val nh = maxOf(1, (h * f).toInt())
    val argb = IntArray(nw * nh)
    for (y in 0 until nh) {
        val sy = y * h / nh
        for (x in 0 until nw) {
            val sx = x * w / nw
            val v = data[sy * w + sx].toInt() and 0xFF
            argb[y * nw + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
    }
    val bmp = Bitmap.createBitmap(nw, nh, Bitmap.Config.ARGB_8888)
    bmp.setPixels(argb, 0, nw, 0, 0, nw, nh)
    return bmp.asImageBitmap()
}
