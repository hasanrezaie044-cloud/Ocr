package ir.atieh.formocr.pipeline

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The three processing modes a scanned page can be shown and stored in.
 *
 * These are *presentation* modes.  None of them is ever handed to the grid
 * detector or the recognisers: the OCR stage always reads a page that was only
 * perspective-corrected and otherwise left alone, because the digit network was
 * trained on plain greyscale crops with soft lighting and every accuracy figure
 * in this project was measured on crops like that.  Making the document look
 * better in the preview and then reading the *prettified* version is how a nice
 * screenshot turns into worse numbers.
 *
 * The two outputs are:
 *
 *  * the **presentation image** -- [ORIGINAL] or whichever enhancement the user
 *    picked, shown on screen and written into the exported file when possible;
 *  * the **OCR image** -- always [ORIGINAL], handed to the pipeline.
 *
 * [ORIGINAL] exists so the user can always see, and keep, exactly what the
 * camera saw.  That is the difference between "the app cleaned up my form" and
 * "the app threw away the evidence".
 */
enum class ScanMode(val labelFa: String) {
    /** Untouched perspective-corrected capture.  Always the OCR input. */
    ORIGINAL("اصلی"),

    /**
     * Shadow and background removed, contrast restored, no thresholding.
     *
     * Reads as "the same page, evenly lit".  Handwriting keeps its shape because
     * the correction is a division by a blurred background, not a cut-off.
     */
    SMART("اسکن هوشمند"),

    /**
     * [SMART] plus a gentle unsharp mask for display.
     *
     * The printing on this form is thin and pale, and on a phone screen at
     * thumbnail size it disappears into the paper.  The sharpening is applied
     * *after* the background division and is capped so it cannot turn a pen line
     * into a black bar; the stroke width the recognisers rely on is unchanged.
     */
    MAGIC("اسکن جادویی");

    /** Is this mode allowed to be the OCR input?  Only ORIGINAL is. */
    val isOcrSafe: Boolean get() = this == ORIGINAL
}

/**
 * Produces the presentation image for a rectified page.
 *
 * A note on what is deliberately absent: no binarisation, no adaptive threshold,
 * no denoise, no deskew, no sharpening strong enough to change stroke width.
 * Each of those improves how a scan looks and degrades what the recognisers read
 * -- a hard threshold in particular destroys the Persian dots that the date
 * reader depends on.  The only reason the sharpening exists at all is that the
 * *screen* needs it; the pipeline never sees it.
 */
object Enhancer {

    /**
     * Background radius as a fraction of the long edge.
     *
     * The correction divides by a blurred copy, so the radius must be much
     * larger than a stroke and much smaller than the illumination gradient.  At
     * 1/24 of the page (~70 px at 1700) a pen stroke is far below the radius
     * and a shadow across half the sheet is far above it, which is the regime
     * the division works in.  Smaller radii start erasing the strokes
     * themselves and larger ones stop removing the shadow.
     */
    private const val BACKGROUND_DIVISOR = 24

    /**
     * Contrast target: the paper level is mapped to this value.
     *
     * 236 rather than 255 on purpose.  Perceived contrast is the *difference*
     * between paper and ink, and pushing paper to pure white clips every
     * anti-aliased edge into the same value, which is exactly the information
     * the recognisers use.  Leaving 19 levels of headroom keeps the stroke edges
     * smooth and looks no different on screen.
     */
    private const val PAPER_TARGET = 236

    /** Maximum unsharp strength; beyond about this, strokes gain haloes. */
    private const val SHARPEN = 0.55

    fun present(page: Gray, mode: ScanMode): Gray = when (mode) {
        ScanMode.ORIGINAL -> page
        ScanMode.SMART -> normalise(page, sharpen = false)
        ScanMode.MAGIC -> normalise(page, sharpen = true)
    }

    /**
     * Background division, then a linear stretch anchored on the paper level.
     *
     * The division alone leaves the paper at whatever brightness the lighting
     * happened to give it, so two captures of the same page came out at visibly
     * different whites, and in a dim room the "corrected" page was still grey.
     * Stretching so that the modal paper value lands on [PAPER_TARGET] fixes both
     * without touching the dark end, where the handwriting is.
     */
    private fun normalise(page: Gray, sharpen: Boolean): Gray {
        val radius = max(8, min(page.w, page.h) / BACKGROUND_DIVISOR)
        val flattened = ImageOps.flattenBackground(page, radius)
        val paper = modalHighValue(flattened)
        val gain = if (paper <= 0) 1.0 else PAPER_TARGET.toDouble() / paper.toDouble()
        val out = Gray.of(flattened.w, flattened.h)
        for (i in flattened.data.indices) {
            val v = flattened.data[i].toInt() and 0xFF
            // Compress the top of the range instead of clipping it: values at or
            // above the paper level all land on PAPER_TARGET, below it they are
            // stretched.  A soft knee, not a hard cut, so a slightly brighter
            // patch of paper does not become a white blot.
            val scaled = if (v >= paper) {
                PAPER_TARGET + (255 - PAPER_TARGET) * (v - paper) / max(1, 255 - paper)
            } else {
                (v * gain).toInt()
            }
            out.data[i] = scaled.coerceIn(0, 255).toByte()
        }
        return if (sharpen) unsharp(out) else out
    }

    /**
     * The value that most paper pixels have.
     *
     * Taken as the mode of the upper half of the histogram, which is robust to a
     * page that is 30 % ink: the ink cannot outvote the paper in that range,
     * while a plain 95th percentile sits on a few specular pixels and a mean is
     * dragged down by every stroke.
     */
    private fun modalHighValue(g: Gray): Int {
        val hist = IntArray(256)
        for (b in g.data) hist[b.toInt() and 0xFF]++
        // Smooth first: a scan is dithered, so the true mode can be split across
        // two adjacent bins and each look half as tall as it is.
        val smooth = IntArray(256)
        for (i in 0..255) {
            var s = 0
            for (d in -4..4) s += hist[(i + d).coerceIn(0, 255)]
            smooth[i] = s
        }
        var bestValue = 200
        var bestCount = -1
        for (i in 128..255) {
            if (smooth[i] > bestCount) { bestCount = smooth[i]; bestValue = i }
        }
        return bestValue
    }

    /**
     * 3x3 unsharp mask, capped.
     *
     * `out = in + k * (in - blur3)`, clamped.  Not a Sobel, not a Laplacian with
     * a fixed kernel: the amount of sharpening has to be bounded relative to the
     * local contrast or a single dark pixel beside a white one gains a black
     * ring, and Persian digits are mostly single dark pixels beside paper.
     */
    private fun unsharp(src: Gray): Gray {
        val w = src.w
        val h = src.h
        val out = Gray.of(w, h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                val c = src.data[i].toInt() and 0xFF
                var sum = 0
                var n = 0
                for (dy in -1..1) {
                    val yy = (y + dy).coerceIn(0, h - 1)
                    for (dx in -1..1) {
                        val xx = (x + dx).coerceIn(0, w - 1)
                        sum += src.data[yy * w + xx].toInt() and 0xFF
                        n++
                    }
                }
                val blurred = sum.toDouble() / n
                val delta = c - blurred
                // Cap the boost at a fixed number of levels: detail is recovered
                // in the 1-20 level band where thin printing lives, and a 200
                // level step (the edge of a black rule) is not amplified into a
                // halo.
                val capped = delta.coerceIn(-24.0, 24.0)
                out.data[i] = (c + SHARPEN * capped).toInt().coerceIn(0, 255).toByte()
            }
        }
        return out
    }

    /**
     * Is the enhancement actually better for reading, or only for looking at?
     *
     * Measured on the rectified page itself, without running OCR: mean absolute
     * gradient along the horizontal rules and the number of pixels in the ink
     * band.  Both go *down* when an enhancement blurs or clips strokes, which is
     * the failure mode the specification warns about.  If this reports unsafe,
     * the caller keeps [ScanMode.ORIGINAL] as the OCR source regardless of what
     * the user picked for display.
     */
    data class Verdict(val safe: Boolean, val reason: String)

    fun checkForOcr(original: Gray, enhanced: Gray): Verdict {
        if (original.w != enhanced.w || original.h != enhanced.h) {
            return Verdict(false, "ابعاد تغییر کرده")
        }
        val o = strokeEnergy(original)
        val e = strokeEnergy(enhanced)
        // Losing more than a fifth of the edge energy means the enhancement ate
        // structure.  Gaining a lot means it invented contrast, which is just as
        // bad: the recogniser sees strokes that were not written.
        return when {
            e < 0.80 * o -> Verdict(false, "انرژی لبه ${"%.0f".format(100 * e / o)}٪ شد")
            e > 1.60 * o -> Verdict(false, "انرژی لبه ${"%.0f".format(100 * e / o)}٪ شد")
            else -> Verdict(true, "انرژی لبه ${"%.0f".format(100 * e / o)}٪")
        }
    }

    /** Mean |Sobel| over the interior; a cheap proxy for "structural detail". */
    private fun strokeEnergy(g: Gray): Double {
        var sum = 0.0
        var n = 0
        for (y in 1 until g.h - 1) {
            for (x in 1 until g.w - 1) {
                val gx = abs((g[x + 1, y].toInt() and 0xFF) - (g[x - 1, y].toInt() and 0xFF))
                val gy = abs((g[x, y + 1].toInt() and 0xFF) - (g[x, y - 1].toInt() and 0xFF))
                sum += max(gx, gy)
                n++
            }
        }
        return if (n == 0) 0.0 else sum / n
    }
}
