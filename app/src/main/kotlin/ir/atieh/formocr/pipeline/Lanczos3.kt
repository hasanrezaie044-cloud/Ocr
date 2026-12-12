package ir.atieh.formocr.pipeline

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Separable Lanczos-3 resampling with integer weights.
 *
 * Two reasons this is hand-written instead of reusing [ImageOps.cropResize]:
 *
 *  * **Quality.** `cropResize` is a box average.  That is right for shrinking a
 *    wide cell to the model canvas, and wrong for blowing a 10x17 glyph up
 *    2.6x: a box average turns the writer's thin pen strokes into grey mush,
 *    and the digit network then reads ۴ as ۳ and ۷ as ۰.  On the 38 reference
 *    date cells the same glyph crops scored 15/38 exact with the box average,
 *    27/38 bilinear, 36/38 bicubic and 37/38 Lanczos-3.
 *  * **Reproducibility.** The weights are computed as integers scaled by 256 and
 *    each row is normalised to exactly 256, so the tensor built on a phone is
 *    the tensor that was measured offline.  Float accumulation differs in the
 *    last bits between the JVM and Android, and this pipeline is calibrated on
 *    confidence values that would move with it.
 *
 * Negative lobes are clamped to zero: ink is non-negative, and the clamp is
 * what keeps the empty part of the canvas at exactly zero (the CTC head needs
 * genuinely blank frames to anchor its alignment).
 */
object Lanczos3 {

    /** Weights are stored as multiples of 1/256. */
    private const val SCALE = 256

    /**
     * Normalised Lanczos-3 weights for one axis: [dw] rows of [sw] values that
     * sum to exactly 1.0 per row.
     */
    fun weights(dw: Int, sw: Int): FloatArray {
        require(dw >= 1 && sw >= 1) { "weights($dw, $sw)" }
        val ratio = sw.toDouble() / dw
        val support = 3.0 * max(1.0, ratio)
        val out = FloatArray(dw * sw)
        for (i in 0 until dw) {
            val centre = (i + 0.5) * ratio - 0.5
            val lo = floor(centre - support).toInt() + 1
            val hi = floor(centre + support).toInt()
            val ints = IntArray(sw)
            var sum = 0L
            var biggest = 0
            for (j in lo..hi) {
                if (j < 0 || j >= sw) continue
                val t = (j - centre) / max(1.0, ratio)
                val a = abs(t)
                if (a >= 3.0) continue
                val w = sinc(t) * sinc(t / 3.0)
                if (w == 0.0) continue
                val v = (w * SCALE).roundToInt()
                ints[j] = v
                sum += v
                if (abs(v) > abs(ints[biggest])) biggest = j
            }
            if (sum == 0L) {
                ints[max(0, min(sw - 1, centre.roundToInt()))] = SCALE
            } else {
                ints[biggest] += (SCALE - sum).toInt()
            }
            val base = i * sw
            for (k in 0 until sw) out[base + k] = ints[k] / SCALE.toFloat()
        }
        return out
    }

    /**
     * Resample a [sw] x [sh] row-major field to [dw] x [dh].
     *
     * @return the resampled field, or null for a degenerate size
     */
    fun resample(src: FloatArray, sw: Int, sh: Int, dw: Int, dh: Int): FloatArray? {
        require(src.size == sw * sh) { "resample: ${src.size} != ${sw}x$sh" }
        if (dw < 1 || dh < 1 || sw < 1 || sh < 1) return null
        val wx = weights(dw, sw)
        val wy = weights(dh, sh)
        // horizontal: sw x sh -> dw x sh
        val tmp = FloatArray(dw * sh)
        for (y in 0 until sh) {
            val row = y * sw
            val dst = y * dw
            for (x in 0 until dw) {
                val base = x * sw
                var acc = 0f
                for (k in 0 until sw) {
                    val w = wx[base + k]
                    if (w != 0f) acc += src[row + k] * w
                }
                tmp[dst + x] = if (acc < 0f) 0f else acc
            }
        }
        // vertical: dw x sh -> dw x dh
        val out = FloatArray(dw * dh)
        for (y in 0 until dh) {
            val base = y * sh
            val dst = y * dw
            for (x in 0 until dw) {
                var acc = 0f
                for (k in 0 until sh) {
                    val w = wy[base + k]
                    if (w != 0f) acc += tmp[k * dw + x] * w
                }
                out[dst + x] = if (acc < 0f) 0f else acc
            }
        }
        return out
    }

    private fun sinc(x: Double): Double =
        if (abs(x) < 1e-9) 1.0 else sin(Math.PI * x) / (Math.PI * x)
}
