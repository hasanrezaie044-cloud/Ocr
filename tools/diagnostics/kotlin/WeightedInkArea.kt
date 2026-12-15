package ir.atieh.formocr.pipeline

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Offline diagnostic only: deliberately NOT part of the Android source set. */
object WeightedInkArea {
    var enabled = false
    var opencvCompatible = false

    /** Pixel intensities are piecewise constant over unit squares. */
    fun resize(src: FloatArray, stride: Int, x0: Int, y0: Int,
               width: Int, height: Int, outW: Int, outH: Int): FloatArray {
        require(stride > 0 && src.size % stride == 0)
        require(width > 0 && height > 0 && outW > 0 && outH > 0)
        require(x0 >= 0 && y0 >= 0 && x0 + width <= stride && y0 + height <= src.size / stride)
        require(src.all { it.isFinite() && it >= 0f })
        // OpenCV uses a distinct two-tap area-emulation branch for enlargement.
        // Kept separate from mathematically exact box integration for diagnostics.
        if (opencvCompatible && (outW > width || outH > height)) {
            val out = FloatArray(outW * outH)
            fun axis(t: Int, n: Int, m: Int): Pair<Int, Float> {
                var index = floor(t * (1.0 / (m.toDouble() / n))).toInt()
                var fraction = ((t + 1) - (index + 1) * (m.toDouble() / n)).toFloat()
                fraction = if (fraction <= 0f) 0f else fraction - floor(fraction.toDouble()).toFloat()
                if (index < 0) { index = 0; fraction = 0f }
                if (index >= n - 1) { index = n - 1; fraction = 0f }
                return index to fraction
            }
            for (ty in 0 until outH) {
                val (iy, fy) = axis(ty, height, outH)
                for (tx in 0 until outW) {
                    val (ix, fx) = axis(tx, width, outW)
                    fun at(y: Int, x: Int) = src[(y0 + min(height - 1, y)) * stride + x0 + min(width - 1, x)]
                    val upper = at(iy, ix) * (1f - fx) + at(iy, ix + 1) * fx
                    val lower = at(iy + 1, ix) * (1f - fx) + at(iy + 1, ix + 1) * fx
                    out[ty * outW + tx] = upper * (1f - fy) + lower * fy
                }
            }
            return out
        }
        val sx = width.toDouble() / outW
        val sy = height.toDouble() / outH
        val out = FloatArray(outW * outH)
        for (ty in 0 until outH) {
            val ya = ty * sy; val yb = (ty + 1) * sy
            for (tx in 0 until outW) {
                val xa = tx * sx; val xb = (tx + 1) * sx
                var sum = 0.0
                for (yy in floor(ya).toInt() until min(height, ceil(yb).toInt())) {
                    val wy = max(0.0, min(yb, yy + 1.0) - max(ya, yy.toDouble()))
                    for (xx in floor(xa).toInt() until min(width, ceil(xb).toInt())) {
                        val wx = max(0.0, min(xb, xx + 1.0) - max(xa, xx.toDouble()))
                        sum += src[(y0 + yy) * stride + x0 + xx] * wx * wy
                    }
                }
                out[ty * outW + tx] = (sum / (sx * sy)).toFloat()
            }
        }
        return out
    }

    fun selfTest() {
        check(resize(floatArrayOf(0f, 100f, 200f, 100f), 2, 0, 0, 2, 2, 1, 1).single() == 100f)
        check(resize(floatArrayOf(0f, 120f), 2, 0, 0, 2, 1, 3, 1).contentEquals(floatArrayOf(0f, 60f, 120f)))
        check(resize(FloatArray(12) { 77f }, 4, 0, 0, 4, 3, 7, 8).all { it == 77f })
        val source = FloatArray(12) { it.toFloat() }
        val before = source.copyOf()
        check(resize(source, 4, 1, 1, 2, 2, 2, 2).contentEquals(floatArrayOf(5f, 6f, 9f, 10f)))
        check(source.contentEquals(before))
        for (invalid in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, -1f)) {
            check(runCatching { resize(floatArrayOf(invalid), 1, 0, 0, 1, 1, 1, 1) }.isFailure)
        }
        check(runCatching { resize(source, 4, 3, 0, 2, 2, 1, 1) }.isFailure)
    }
}
