package ir.atieh.formocr.pipeline

/**
 * Minimal ARGB container for the colour enhancement modes.
 *
 * The OCR pipeline works on [Gray] almost everywhere, but the presentation
 * layer needs colour: "Magic Color" and "Smart Document" are colour modes, and
 * converting a page to grey just to brighten it throws information away.
 *
 * Stored as packed `0xAARRGGBB` ints, exactly the way the rest of the app and
 * the camera surface already represent frames, so conversions are free of
 * copies wherever possible.  No android.* types are referenced, which keeps
 * the enhancement logic unit-testable on the JVM.
 */
class ArgbImage(val w: Int, val h: Int, val data: IntArray) {

    init {
        require(data.size == w * h) { "ArgbImage($w x $h) needs ${w * h} pixels, got ${data.size}" }
    }

    fun copy(): ArgbImage = ArgbImage(w, h, data.copyOf())

    operator fun get(x: Int, y: Int): Int = data[y * w + x]
    operator fun set(x: Int, y: Int, v: Int) { data[y * w + x] = v }

    /** Rec.601 luma of the pixel, ignoring alpha. */
    fun grayAt(x: Int, y: Int): Int {
        val p = data[y * w + x]
        val r = (p shr 16) and 0xFF
        val g = (p shr 8) and 0xFF
        val b = p and 0xFF
        return (r * 299 + g * 587 + b * 114) / 1000
    }

    fun toGray(): Gray {
        val out = ByteArray(w * h)
        for (i in 0 until w * h) {
            val p = data[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            out[i] = ((r * 299 + g * 587 + b * 114) / 1000).toByte()
        }
        return Gray(w, h, out)
    }

    companion object {
        /** Opaque grey image; the alpha is forced to 0xFF. */
        fun fromGray(g: Gray): ArgbImage {
            val out = IntArray(g.w * g.h)
            for (i in g.data.indices) {
                val v = g.data[i].toInt() and 0xFF
                out[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
            return ArgbImage(g.w, g.h, out)
        }

        /** Mean brightness 0..255 of the whole image. */
        fun meanLuma(img: ArgbImage): Double {
            var sum = 0L
            for (p in img.data) {
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                sum += (r * 299 + g * 587 + b * 114) / 1000
            }
            return sum.toDouble() / img.data.size
        }
    }
}
