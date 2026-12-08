package ir.atieh.formocr.pipeline

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Turns a raw cell crop into the exact tensor the digit network was trained on.
 *
 * This must stay byte-for-byte compatible with `fit_to_canvas` in
 * `tools/training/train_final.py`; if the two drift apart the model degrades
 * silently, which is the most dangerous kind of bug in an OCR pipeline.  The
 * unit tests pin the invariants.
 */
object CellPreparer {

    const val OUT_H = DigitRecognizer.INPUT_H      // 32
    const val OUT_W = DigitRecognizer.INPUT_W      // 128

    /** Side margin kept free of ink, in output pixels (mirrors training). */
    private const val MARGIN_X = 14

    /**
     * @return 32*128 floats, ink-positive and normalised to [0,1], or null when
     *         the cell holds no usable ink.
     */
    fun toModelInput(cell: Gray): FloatArray? {
        val d = inkMap(cell)
        var maxV = 0f
        for (v in d) if (v > maxV) maxV = v
        if (maxV <= 1f) return null

        // ink bounding box
        val thr = max(8.0f, 0.28f * maxV)
        var x0 = Int.MAX_VALUE; var x1 = -1; var y0 = Int.MAX_VALUE; var y1 = -1
        for (y in 0 until cell.h) {
            val row = y * cell.w
            for (x in 0 until cell.w) {
                if (d[row + x] >= thr) {
                    if (x < x0) x0 = x
                    if (x > x1) x1 = x
                    if (y < y0) y0 = y
                    if (y > y1) y1 = y
                }
            }
        }
        if (x1 < 0) return null
        val bw = x1 - x0 + 1
        val bh = y1 - y0 + 1
        if (bw < 2 && bh < 2) return null

        // Vertical headroom must match training and evaluation exactly.  The
        // network learned the digit height relative to the canvas from images
        // prepared with a 2 px top/bottom margin; preparing inference images
        // with 6 px shifts the apparent stroke weight and costs ~10 points of
        // exact match (measured: 76.8 % with 2 px, 67.2 % with 6 px).
        val sc = min((OUT_W - 2 * MARGIN_X).toFloat() / bw, (OUT_H - 2).toFloat() / bh)
        val nw = max(1, (bw * sc).roundToInt())
        val nh = max(1, (bh * sc).roundToInt())

        // area-average resize of the ink boxes into an OUT_H x OUT_W canvas
        val out = FloatArray(OUT_H * OUT_W)
        val ox = (OUT_W - nw) / 2
        val oy = (OUT_H - nh) / 2
        for (ty in 0 until nh) {
            val sy0 = y0 + (ty * bh / nh)
            val sy1 = y0 + max(sy0 - y0 + 1, ((ty + 1) * bh / nh)).coerceAtMost(y1 + 1)
            for (tx in 0 until nw) {
                val sx0 = x0 + (tx * bw / nw)
                val sx1 = x0 + max(sx0 - x0 + 1, ((tx + 1) * bw / nw)).coerceAtMost(x1 + 1)
                var sum = 0f
                var n = 0
                for (yy in sy0 until sy1) {
                    val row = yy * cell.w
                    for (xx in sx0 until sx1) {
                        sum += d[row + xx]
                        n++
                    }
                }
                val px = ox + tx
                val py = oy + ty
                if (px in 0 until OUT_W && py in 0 until OUT_H) {
                    out[py * OUT_W + px] = sum / max(1, n)
                }
            }
        }
        // normalise
        var m = 0f
        for (v in out) if (v > m) m = v
        if (m <= 0f) return null
        for (i in out.indices) out[i] /= m
        return out
    }

    /**
     * Flattened illumination and ink extraction: divides out the paper shading
     * with a large blur, then measures how much darker each pixel is than its
     * neighbourhood.  This is what makes the same model work on a phone photo
     * with a hand-shadow as on a flatbed scan.
     */
    fun inkMap(cell: Gray): FloatArray {
        val w = cell.w
        val h = cell.h
        val sigma = max(3.0, w / 14.0)
        val bg = boxBlur(cell, (sigma * 2).roundToInt().coerceAtLeast(3))
        val out = FloatArray(w * h)
        for (i in out.indices) {
            val ink = (bg[i] - (cell.data[i].toInt() and 0xFF))
            out[i] = if (ink > 0) ink.toFloat() else 0f
        }
        return out
    }

    /** Separable box blur, O(1) per pixel via prefix sums. */
    fun boxBlur(src: Gray, radius: Int): IntArray {
        val w = src.w; val h = src.h
        val r = max(1, radius)
        val tmp = IntArray(w * h)
        val rowSum = LongArray(w + 1)
        for (y in 0 until h) {
            var s = 0L
            for (x in 0 until w) {
                s += src.data[y * w + x].toInt() and 0xFF
                rowSum[x + 1] = s
            }
            for (x in 0 until w) {
                val x0 = max(0, x - r)
                val x1 = min(w - 1, x + r)
                tmp[y * w + x] = ((rowSum[x1 + 1] - rowSum[x0]) / (x1 - x0 + 1)).toInt()
            }
        }
        val colSum = LongArray(h + 1)
        val out = IntArray(w * h)
        for (x in 0 until w) {
            var s = 0L
            for (y in 0 until h) {
                s += tmp[y * w + x]
                colSum[y + 1] = s
            }
            for (y in 0 until h) {
                val y0 = max(0, y - r)
                val y1 = min(h - 1, y + r)
                out[y * w + x] = ((colSum[y1 + 1] - colSum[y0]) / (y1 - y0 + 1)).toInt()
            }
        }
        return out
    }

    /**
     * How much ink the cell contains, as a fraction of its area.  Used to tell
     * an intentionally blank cell from one that is merely faint, so that blanks
     * are recorded as blank and faint marks are flagged for review instead of
     * being silently dropped.
     */
    fun inkFraction(cell: Gray): Double {
        val d = inkMap(cell)
        var m = 0f
        for (v in d) if (v > m) m = v
        if (m <= 1f) return 0.0
        val thr = max(8f, 0.30f * m)
        var n = 0
        for (v in d) if (v >= thr) n++
        return n.toDouble() / d.size
    }
}
