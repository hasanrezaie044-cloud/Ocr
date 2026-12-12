package ir.atieh.formocr.pipeline.training

import android.graphics.Bitmap
import ir.atieh.formocr.pipeline.Gray
import ir.atieh.formocr.pipeline.ImageOps
import java.io.File
import java.security.MessageDigest

/**
 * Where collected crops live on the phone.
 *
 * One directory, greyscale PNG, a content hash per file.  Append-only: nothing
 * here rewrites a crop, because a training sample whose pixels changed silently
 * is a sample the evaluation can no longer explain.  Deletion is explicit and
 * is what the training centre's delete button calls.
 *
 * The directory is app-private (`filesDir/training_samples`) and never leaves
 * the phone unless the user exports it.  No network, no shared storage.
 */
object SampleStorage {

    const val DIR = "training_samples"

    data class Saved(val path: String, val hash: String, val bytes: Int)

    fun dir(root: File): File = File(root, DIR).apply { mkdirs() }

    /** Writes [gray] as PNG under a deterministic name and returns its hash. */
    fun savePng(root: File, gray: Gray, name: String): Saved {
        val target = File(dir(root), if (name.endsWith(".png")) name else "$name.png")
        val bmp = Bitmap.createBitmap(gray.w, gray.h, Bitmap.Config.ARGB_8888)
        val argb = IntArray(gray.w * gray.h)
        for (i in argb.indices) {
            val v = gray.data[i].toInt() and 0xFF
            argb[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        bmp.setPixels(argb, 0, gray.w, 0, 0, gray.w, gray.h)
        val bytes = java.io.ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, bytes)
        bmp.recycle()
        val png = bytes.toByteArray()
        target.writeBytes(png)
        return Saved(relative(target), sha256(png), png.size)
    }

    fun readBytes(root: File, relativePath: String): ByteArray? {
        val f = File(root, relativePath)
        if (!f.isFile) return null
        return runCatching { f.readBytes() }.getOrNull()
    }

    /** Decodes a stored crop back to greyscale, or null when it is gone. */
    fun load(root: File, relativePath: String): Gray? {
        val f = File(root, relativePath)
        if (!f.isFile) return null
        return runCatching {
            val bmp = android.graphics.BitmapFactory.decodeFile(f.absolutePath) ?: return null
            val w = bmp.width
            val h = bmp.height
            val argb = IntArray(w * h)
            bmp.getPixels(argb, 0, w, 0, 0, w, h)
            bmp.recycle()
            ImageOps.fromArgb(argb, w, h)
        }.getOrNull()
    }

    fun delete(root: File, relativePath: String?) {
        if (relativePath.isNullOrBlank()) return
        runCatching { File(root, relativePath).delete() }
    }

    /**
     * Writes already-encoded crop bytes (a PNG restored from a backup).
     *
     * Used only by restore: the bytes are the original crop, so they are written
     * verbatim -- re-encoding them would change the pixels a training sample is
     * supposed to explain.  Returns the relative path stored in the database.
     */
    fun saveBytes(root: File, bytes: ByteArray, name: String): String? = runCatching {
        val target = File(dir(root), if (name.endsWith(".png")) name else "$name.png")
        target.writeBytes(bytes)
        relative(target)
    }.getOrNull()

    fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun relative(f: File): String {
        val marker = "/$DIR/"
        val p = f.absolutePath
        val at = p.indexOf(marker)
        return if (at >= 0) p.substring(at + 1) else f.name
    }

    /** True when the sample's crop is still on disk. */
    fun exists(root: File, relativePath: String?): Boolean =
        !relativePath.isNullOrBlank() && File(root, relativePath).isFile
}
