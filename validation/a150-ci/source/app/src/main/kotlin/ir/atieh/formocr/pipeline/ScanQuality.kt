package ir.atieh.formocr.pipeline

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Measurable capture quality for the live scanner and the still pipeline.
 *
 * The camera screen previously had exactly one quality signal: the level
 * sensor.  A frame can be perfectly level and still be unusable — out of
 * focus, too dark, blown out by a flash reflection, or moving.  Each of those
 * destroys the grid detector in a different way, and each needs a different
 * instruction from the user ("hold still", "add light", "tilt the phone"),
 * so they are measured separately rather than folded into one number.
 *
 * Everything here is pure arithmetic on a [Gray] buffer, so it runs
 * identically on the device and in JVM unit tests.  Thresholds are the ones
 * already measured elsewhere in this codebase: the blur bar is
 * [Enhancer]'s `BLUR_VARIANCE`, the darkness bar matches the "تیره" statistic
 * the engine already logs, and the shadow bar is set so a flatbed scan
 * (gradient ~0.05) passes and a desk-lamp shadow (0.4+) does not.
 */
object ScanQuality {

    /** Laplacian-variance bar below which a frame is called blurry. */
    const val BLUR_VARIANCE = 60.0

    /** Mean luminance below which the frame is too dark to read. */
    const val DARK_MEAN = 70.0

    /** Share of blown-out pixels above which the frame has glare. */
    const val GLARE_FRACTION = 0.25

    /** Left/right luminance split above which the light is uneven. */
    const val UNEVEN_GRADIENT = 0.35

    /** Mean absolute frame-to-frame change above which the phone is moving. */
    const val MOTION_MEAN = 14.0

    data class Quality(
        val mean: Double,
        val std: Double,
        val darkFraction: Double,
        val brightFraction: Double,
        val laplacianVariance: Double,
        val edgeEnergy: Double,
        val shadowGradient: Double,
        /**
         * Share of the frame that is brighter than the Otsu split — i.e. how
         * much of the picture the paper occupies.  A value near 1.0 means the
         * page fills the frame and its outline cannot be found, which is the
         * single most common way a camera capture fails; the camera says
         * "کمی عقب‌تر بگیرید" for exactly that measurement.
         */
        val paperShare: Double,
        val isBlurry: Boolean,
        val isTooDark: Boolean,
        val hasGlare: Boolean,
        val isUneven: Boolean,
        /** 0..1, higher is better.  Drives the "ready" indicator only. */
        val readiness: Float,
        /** One Persian sentence naming the worst problem, or null when fine. */
        val hintFa: String?
    )

    /**
     * Analyse one frame.  Runs on a downscaled copy so the cost is constant
     * regardless of sensor megapixels.
     */
    fun analyze(gray: Gray): Quality {
        val small = ImageOps.downscale(gray, 700)
        val w = small.w
        val h = small.h
        val n = (w * h).toDouble().coerceAtLeast(1.0)

        var sum = 0.0
        var sum2 = 0.0
        var dark = 0L
        var bright = 0L
        var leftSum = 0.0
        var leftN = 0L
        var rightSum = 0.0
        var rightN = 0L
        val third = w / 3
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val v = small.data[row + x].toInt() and 0xFF
                sum += v
                sum2 += v.toDouble() * v
                if (v < 100) dark++
                if (v > 245) bright++
                if (x < third) {
                    leftSum += v
                    leftN++
                } else if (x >= w - third) {
                    rightSum += v
                    rightN++
                }
            }
        }
        val mean = sum / n
        val std = kotlin.math.sqrt(max(0.0, sum2 / n - mean * mean))
        val darkFraction = dark / n
        val brightFraction = bright / n

        val lap = ImageOps.laplacianVariance(small)
        val edge = edgeEnergy(small)

        // Otsu split on the same histogram: the share of the frame above it is
        // the paper's footprint.  Computed here because it costs one pass and
        // the camera needs it every frame.
        var otsu = 127
        run {
            val hist = IntArray(256)
            for (b in small.data) hist[b.toInt() and 0xFF]++
            otsu = ImageOps.otsuHistogram(hist, small.data.size)
        }
        var above = 0L
        for (b in small.data) if ((b.toInt() and 0xFF) > otsu) above++
        val paperShare = above / n

        val leftMean = if (leftN > 0) leftSum / leftN else mean
        val rightMean = if (rightN > 0) rightSum / rightN else mean
        val shadowGradient = abs(leftMean - rightMean) / max(1.0, mean)

        val isBlurry = lap < BLUR_VARIANCE
        val isTooDark = mean < DARK_MEAN
        val hasGlare = brightFraction > GLARE_FRACTION
        val isUneven = shadowGradient > UNEVEN_GRADIENT

        // Readiness is a product of independent sub-scores, not a sum: one
        // fatal defect (a blurry frame) must not be averaged away by good
        // lighting.  Each sub-score is 0..1 and saturates, so a frame that is
        // merely adequate scores the same as a perfect one.
        val blurScore = (lap / (BLUR_VARIANCE * 2.5)).coerceIn(0.0, 1.0)
        val lightScore = ((mean - DARK_MEAN) / 90.0).coerceIn(0.0, 1.0)
        val glareScore = (1.0 - (brightFraction / (GLARE_FRACTION * 2.0))).coerceIn(0.0, 1.0)
        val evenScore = (1.0 - (shadowGradient / (UNEVEN_GRADIENT * 2.0))).coerceIn(0.0, 1.0)
        val edgeScore = (edge / 28.0).coerceIn(0.0, 1.0)
        val readiness = (blurScore * lightScore * glareScore * evenScore * edgeScore).toFloat()

        val hintFa = when {
            isBlurry -> "تصویر تار است؛ گوشی را ثابت نگه دارید و صبر کنید فوکوس قفل شود"
            isTooDark -> "نور کم است؛ چراغ را روشن کنید یا به جای روشن‌تر بروید"
            hasGlare -> "بازتاب نور روی برگه است؛ زاویهٔ گوشی را کمی تغییر دهید"
            isUneven -> "سایه روی برگه افتاده؛ برگه را از سایه بیرون بیاورید"
            else -> null
        }

        return Quality(
            mean = mean,
            std = std,
            darkFraction = darkFraction,
            brightFraction = brightFraction,
            laplacianVariance = lap,
            edgeEnergy = edge,
            shadowGradient = shadowGradient,
            paperShare = paperShare,
            isBlurry = isBlurry,
            isTooDark = isTooDark,
            hasGlare = hasGlare,
            isUneven = isUneven,
            readiness = readiness,
            hintFa = hintFa
        )
    }

    /**
     * Mean absolute difference between two frames of the same size, in
     * luminance levels.  A handheld phone breathes at ~2-5; a deliberate pan
     * or a shake is well above [MOTION_MEAN].  Returns 0 when the frames
     * cannot be compared (different sizes), which is the safe answer: no
     * motion warning rather than a false one.
     */
    fun motionScore(prev: Gray, cur: Gray): Double {
        if (prev.w != cur.w || prev.h != cur.h) return 0.0
        val a = ImageOps.downscale(prev, 320)
        val b = ImageOps.downscale(cur, 320)
        if (a.w != b.w || a.h != b.h) return 0.0
        var sum = 0L
        for (i in a.data.indices) {
            sum += abs((a.data[i].toInt() and 0xFF) - (b.data[i].toInt() and 0xFF))
        }
        return if (a.data.isEmpty()) 0.0 else sum.toDouble() / a.data.size
    }

    /** Mean |Sobel| over the interior; a cheap "is there structure" proxy. */
    private fun edgeEnergy(g: Gray): Double {
        if (g.w < 3 || g.h < 3) return 0.0
        var sum = 0.0
        var n = 0L
        for (y in 1 until g.h - 1) {
            val row = y * g.w
            for (x in 1 until g.w - 1) {
                val gx = abs((g.data[row + x + 1].toInt() and 0xFF) - (g.data[row + x - 1].toInt() and 0xFF))
                val gy = abs((g.data[row + g.w + x].toInt() and 0xFF) - (g.data[row - g.w + x].toInt() and 0xFF))
                sum += max(gx, gy)
                n++
            }
        }
        return if (n == 0L) 0.0 else sum / n
    }

    /** Log line for the event log, in the same style as the other stages. */
    fun describe(q: Quality): String =
        "کیفیت: روشنایی=${"%.0f".format(q.mean)} انحراف=${"%.0f".format(q.std)} " +
            "تیره=${"%.1f".format(100.0 * q.darkFraction)}٪ " +
            "بازتاب=${"%.1f".format(100.0 * q.brightFraction)}٪ " +
            "وضوح=${"%.0f".format(q.laplacianVariance)} " +
            "سایه=${"%.2f".format(q.shadowGradient)} " +
            "آمادگی=${"%.2f".format(q.readiness)}"
}
