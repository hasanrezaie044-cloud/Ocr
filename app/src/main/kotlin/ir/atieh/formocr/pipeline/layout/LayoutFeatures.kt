package ir.atieh.formocr.pipeline.layout

import ir.atieh.formocr.pipeline.Gray
import ir.atieh.formocr.pipeline.ImageOps
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The eight boundary features, computed exactly as `tools/layout/features.py`
 * computes them during training.
 *
 * This file is the reason the model can be trained on a laptop and run on a
 * phone: the network never sees pixels, only these numbers.  Both sides derive
 * them from the same recipe — a local-ink mask (darker than the paper by more
 * than 8 levels, paper = box blur of radius 1/24 of the short side), then, per
 * candidate position, coverage, wide coverage, contrast against the local mean,
 * longest unbroken run, fragmentation, local mean, normalised position and the
 * page's global ink.
 *
 * A mismatch here would silently invalidate every training number, so the test
 * `LayoutFeaturesTest` pins the values on a hand-drawn page.
 */
object LayoutFeatures {

    /** Working width the features are computed at; must match WORK_WIDTH in Python. */
    const val WORK_WIDTH = 800

    /** Ink is "darker than the paper around it" by this many grey levels. */
    private const val INK_DELTA = 8.0

    const val FEATURE_COUNT = 8

    /** Ink mask of a page, at [WORK_WIDTH] pixels wide. */
    fun inkMask(page: Gray): Gray {
        val small = if (page.w == WORK_WIDTH) page else ImageOps.resizeToWidth(page, WORK_WIDTH)
        val w = small.w
        val h = small.h
        val r = max(3, min(w, h) / 24)
        val bg = boxBlur(small, r)
        val out = ByteArray(w * h)
        for (i in out.indices) {
            val g = small.data[i].toInt() and 0xFF
            out[i] = if (g < bg[i] - INK_DELTA) 1 else 0
        }
        return Gray(w, h, out)
    }

    /** Separable box blur via an integral image, mirroring `_box_blur`. */
    private fun boxBlur(src: Gray, r: Int): FloatArray {
        val w = src.w
        val h = src.h
        val k = 2 * r + 1
        val stride = w + 1
        // integral[y][x] summed over [0,y) x [0,x)
        val integral = DoubleArray((h + 1) * stride)
        for (y in 0 until h) {
            var rowSum = 0.0
            for (x in 0 until w) {
                rowSum += (src.data[y * w + x].toInt() and 0xFF).toDouble()
                integral[(y + 1) * stride + (x + 1)] = integral[y * stride + (x + 1)] + rowSum
            }
        }
        fun at(x: Int, y: Int): Double =
            integral[y.coerceIn(0, h) * stride + x.coerceIn(0, w)]

        val out = FloatArray(w * h)
        val area = (k * k).toDouble()
        for (y in 0 until h) {
            val y0 = y - r
            val y1 = y + r + 1
            for (x in 0 until w) {
                val x0 = x - r
                val x1 = x + r + 1
                val sum = at(x1, y1) - at(x0, y1) - at(x1, y0) + at(x0, y0)
                out[y * w + x] = (sum / area).toFloat()
            }
        }
        return out
    }

    /**
     * Features for every column position (`axis = COLUMNS`) or row position
     * (`axis = ROWS`) of [mask].
     */
    fun features(mask: Gray, axis: Axis): Array<FloatArray> {
        val w = mask.w
        val h = mask.h
        val n = if (axis == Axis.COLUMNS) w else h
        val length = if (axis == Axis.COLUMNS) h else w
        val coverage = FloatArray(n)
        val wide = FloatArray(n)
        val longest = FloatArray(n)
        val fragment = FloatArray(n)

        for (i in 0 until n) {
            var ink = 0
            var run = 0
            var best = 0
            var runs = 0
            for (j in 0 until length) {
                val v = if (axis == Axis.COLUMNS) {
                    (mask.data[j * w + i].toInt() and 0xFF) != 0
                } else {
                    (mask.data[i * w + j].toInt() and 0xFF) != 0
                }
                if (v) {
                    ink++
                    run++
                    if (run > best) best = run
                } else {
                    if (run > 0) runs++
                    run = 0
                }
            }
            if (run > 0) runs++
            coverage[i] = ink.toFloat() / length
            longest[i] = best.toFloat() / length
            // A printed rule is one long run; handwriting is many short ones.
            // Below three ink pixels the ratio saturates and says nothing, so it
            // is zero — the same rule the trainer applies.
            fragment[i] = if (ink < 3) 0f else min(1f, runs * 3f / ink)
        }
        for (i in 0 until n) {
            var sum = 0f
            for (d in -1..1) {
                val k = i + d
                if (k in 0 until n) sum += coverage[k] else sum += coverage[i]
            }
            wide[i] = sum / 3f
        }
        val radius = max(2, (length * 0.01).roundToInt())
        val local = FloatArray(n)
        for (i in 0 until n) {
            val lo = max(0, i - radius)
            val hi = min(n, i + radius + 1)
            var s = 0f
            for (k in lo until hi) s += coverage[k]
            local[i] = s / (hi - lo)
        }
        var glob = 0f
        for (v in coverage) glob += v
        glob /= n
        val out = Array(n) { FloatArray(FEATURE_COUNT) }
        for (i in 0 until n) {
            out[i][0] = coverage[i]
            out[i][1] = wide[i]
            out[i][2] = coverage[i] - local[i]
            out[i][3] = longest[i]
            out[i][4] = fragment[i]
            out[i][5] = local[i]
            out[i][6] = i.toFloat() / max(1f, (n - 1).toFloat())
            out[i][7] = glob
        }
        return out
    }

    enum class Axis { COLUMNS, ROWS }
}
