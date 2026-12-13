package com.zynksoftware.documentscanner.common.utils

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

/** Checks a small decoded sample without altering or recompressing the original JPEG. */
internal object CaptureBrightness {
    fun isAcceptable(brightness: Double): Boolean =
        brightness.isFinite() && brightness >= 10.0 && brightness <= 240.0

    fun meanLuminance(pixels: IntArray): Double {
        require(pixels.isNotEmpty())
        var total = 0L
        for (pixel in pixels) {
            total += (pixel shr 16 and 255) * 299L +
                (pixel shr 8 and 255) * 587L + (pixel and 255) * 114L
        }
        return total.toDouble() / (pixels.size * 1000.0)
    }

    /** Call off the main thread. Null means the saved photo could not be decoded. */
    fun read(file: File): Double? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 128) sample *= 2
        val bitmap = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }) ?: return null
        try {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            return meanLuminance(pixels)
        } finally {
            bitmap.recycle()
        }
    }
}
