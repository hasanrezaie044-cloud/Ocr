package ir.atieh.formocr.pipeline

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min

/**
 * Decodes a picture to the upright, greyscale [Gray] the pipeline expects.
 *
 * Two traps this handles, both of which silently destroy accuracy if ignored:
 *
 *  * **EXIF orientation.**  Phone cameras and scanners store the photo rotated
 *    and record the rotation in the file.  Decoding without applying it hands
 *    the pipeline a sideways table, which the row detector then reads as
 *    columns.
 *  * **Huge bitmaps.**  A 4000x3000 photo decoded at full ARGB depth is 48 MB;
 *    two or three of those will OOM an 8 GB device in the review screen.  We
 *    decode with `inSampleSize` and then rescale to a working width.
 */
object ImageLoader {

    /** Working width the pipeline runs at.  Wider improves thin strokes. */
    const val TARGET_WIDTH = 1700
    /** Refuse to allocate more than this many pixels. */
    private const val MAX_PIXELS = 16_000_000

    data class Loaded(val gray: Gray, val originalWidth: Int, val originalHeight: Int)

    /** Decode from a content [Uri] (gallery / share sheet). */
    fun fromUri(context: Context, uri: Uri, targetWidth: Int = TARGET_WIDTH): Loaded? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        } ?: return null
        if (opts.outWidth <= 0) return null
        val sample = sampleFor(opts.outWidth, opts.outHeight, targetWidth)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: return null
        val rotation = readExifRotation(context, uri)
        return finish(bmp, rotation, targetWidth)
    }

    fun fromFile(file: File, targetWidth: Int = TARGET_WIDTH): Loaded? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        if (opts.outWidth <= 0) return null
        val sample = sampleFor(opts.outWidth, opts.outHeight, targetWidth)
        val bmp = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        ) ?: return null
        val rotation = try {
            when (ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
            )) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        } catch (t: Throwable) {
            0
        }
        return finish(bmp, rotation, targetWidth)
    }

    private fun sampleFor(w: Int, h: Int, targetWidth: Int): Int {
        var sample = 1
        while (w / sample > targetWidth * 2 && (w / sample).toLong() * (h / sample) > MAX_PIXELS / 4) {
            sample *= 2
        }
        return max(1, sample)
    }

    private fun readExifRotation(context: Context, uri: Uri): Int = try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            when (ExifInterface(input).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
            )) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        } ?: 0
    } catch (t: Throwable) {
        0
    }

    private fun finish(src: Bitmap, rotationDegrees: Int, targetWidth: Int): Loaded {
        var bmp = src
        if (rotationDegrees % 360 != 0) {
            val m = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
            bmp = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
            if (bmp !== src) src.recycle()
        }
        val ow = bmp.width
        val oh = bmp.height
        if (bmp.width > targetWidth) {
            val sc = targetWidth.toDouble() / bmp.width
            val nw = targetWidth
            val nh = max(1, (bmp.height * sc).toInt())
            val scaled = Bitmap.createScaledBitmap(bmp, nw, nh, true)
            if (scaled !== bmp) bmp.recycle()
            bmp = scaled
        }
        val argb = IntArray(bmp.width * bmp.height)
        bmp.getPixels(argb, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        val w = bmp.width
        val h = bmp.height
        bmp.recycle()
        return Loaded(
            gray = ImageOps.fromArgb(argb, w, h),
            originalWidth = ow,
            originalHeight = oh
        )
    }

    /** Persist an upright copy so the review screen can show the source image. */
    fun saveJpeg(context: Context, gray: Gray, name: String): File {
        val bmp = Bitmap.createBitmap(gray.w, gray.h, Bitmap.Config.ARGB_8888)
        val argb = IntArray(gray.w * gray.h)
        for (i in argb.indices) {
            val v = gray.data[i].toInt() and 0xFF
            argb[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        bmp.setPixels(argb, 0, gray.w, 0, 0, gray.w, gray.h)
        val dir = File(context.filesDir, "pages").apply { mkdirs() }
        val f = File(dir, name)
        FileOutputStream(f).use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
        }
        bmp.recycle()
        return f
    }
}
