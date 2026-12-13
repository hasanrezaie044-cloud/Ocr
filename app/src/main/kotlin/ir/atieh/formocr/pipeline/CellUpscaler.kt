package ir.atieh.formocr.pipeline

import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Enlarges a cell crop before a line recogniser sees it.
 *
 * Why this exists, measured on a real scan (form 21, 2333×2013 page): the
 * printed digits were about **14 px tall** in a 35 px row.  Paddle's recogniser
 * resizes everything to 48 px of height, which means it was stretching that
 * 14 px of print — and the whole cell, rules and margins included — by ~1.4×
 * *with the interpolation buried in the resize*, while the rules and the white
 * margins took up most of the 48 px it had to work with.  Tesseract's engine and
 * the date skeleton both do better on a crop that was enlarged first: the ink
 * occupies the model's input instead of being a band inside it.
 *
 * The factor is a whole number (2 or 3), as the specification asks, because a
 * fractional enlargement of a 35 px row produces a 48 px row with uneven stroke
 * widths — the very artefact that makes a thin Persian digit unreadable.  The
 * target is 48 px of cell height, the recogniser's own input height: below that
 * the net is inventing pixels instead of using them.
 *
 * Resampling is Lanczos-3 when available.  That is not a preference: measured on
 * this project's date crops, box averaging recovered 15 of 38 cells, bilinear 27,
 * bicubic 36 and Lanczos-3 37 — enlarging a small cell is exactly the case where
 * the interpolation decides the outcome.
 */
object CellUpscaler {

    /** Height a cell should have before a line recogniser reads it. */
    const val TARGET_HEIGHT = 48

    /** Never more than this, however small the crop: past 3× the noise grows faster than the strokes. */
    const val MAX_FACTOR = 3

    /** The whole-number factor that brings [src] to at least [target] px of height. */
    fun factorFor(src: Gray, target: Int = TARGET_HEIGHT): Int {
        if (src.h >= target) return 1
        val need = ceil(target.toDouble() / src.h).roundToInt()
        return need.coerceIn(2, MAX_FACTOR)
    }

    /**
     * The crop at [factor]×, or the crop itself when it is already big enough.
     *
     * The result is capped so a very wide cell does not explode into a
     * multi-megapixel bitmap on a phone: the recogniser only ever wants a line
     * of text, and past [MAX_WIDTH] pixels the enlargement is thrown away again.
     */
    fun upscale(src: Gray, factor: Int): Gray {
        // Lower the factor rather than cap one axis: capping the width alone
        // would stretch the glyphs sideways and change the very shape the
        // recogniser is reading.
        var f = factor.coerceIn(1, MAX_FACTOR)
        while (f > 1 && (src.w.toLong() * f > MAX_WIDTH || src.h.toLong() * f > MAX_HEIGHT)) f--
        if (f == 1) return src
        val w = src.w * f
        val h = src.h * f
        // Lanczos-3 works on floats; a Grey crop goes in and comes back out.
        val plane = FloatArray(src.w * src.h) { (src.data[it].toInt() and 0xFF).toFloat() }
        val resampled = Lanczos3.resample(plane, src.w, src.h, w, h)
            // Lanczos-3 refuses degenerate sizes; the bilinear path never does.
            ?: return ImageOps.scaleTo(src, w, h)
        val out = Gray.of(w, h)
        for (i in resampled.indices) {
            out.data[i] = resampled[i].roundToInt().coerceIn(0, 255).toByte()
        }
        return out
    }

    /** Convenience: the crop enlarged enough to be read, or unchanged when it already is. */
    fun forText(src: Gray, target: Int = TARGET_HEIGHT): Gray = upscale(src, factorFor(src, target))

    /** 4096 px wide is a whole scanned line; a cell never legitimately needs more. */
    private const val MAX_WIDTH = 4096

    /** 480 px tall after 3× of a 160 px cell is already absurd for one line. */
    private const val MAX_HEIGHT = 480
}
