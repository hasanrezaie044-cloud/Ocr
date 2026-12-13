package ir.atieh.formocr.pipeline

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Stage 1's AI half: turning a corner **heatmap** from an ONNX model into four
 * corners, or into nothing.
 *
 * A heatmap detector (the `docaligner_heatmap` family) does not return four
 * points.  It returns a small image — either four channels, one per corner, or
 * one channel with four blobs — whose bright pixels mean "a corner is here".
 * Everything that decides whether the answer is trustworthy happens in this
 * file, which is why it is a pure function with tests instead of code inside an
 * ONNX session: the session can be swapped, the thresholds and the rules cannot
 * drift with it.
 *
 * The rules, all of which are refusals:
 *
 *  * a peak below [MIN_PEAK] is not a corner, it is noise;
 *  * four peaks that do not form a convex quad are not a page (the model, like
 *    any model, produces those on a cluttered desk);
 *  * two peaks closer than [minSeparation] are one corner counted twice;
 *  * and when any of that fails the caller gets null — which is what makes the
 *    traditional detector the fallback rather than a second opinion nobody reads.
 */
object HeatmapCorners {

    /** Below this the peak is noise; the reference implementation uses ~0.3. */
    const val MIN_PEAK = 0.30f

    /** Shortest side of a quad we will call a page, in heatmap pixels. */
    const val MIN_EDGE = 4f

    /**
     * Four corners in image coordinates, with the confidence that produced them.
     *
     * [x] and [y] are TL, TR, BR, BL — the order the rest of the pipeline uses,
     * so a decoded quad can be handed to `ImageOps.warpQuad` unchanged.
     */
    data class Result(
        val x: FloatArray,
        val y: FloatArray,
        val confidence: Double,
        val channels: Int
    ) {
        val labelFa: String
            get() = "گوشه‌یاب AI: $channels کانال، اطمینان ${(confidence * 100).toInt()}٪"
    }

    /**
     * Decodes a heatmap of [channels] channels, `w × h` each, laid out
     * channel-major (`index = c * w * h + y * w + x`).
     *
     * [scaleX] and [scaleY] map heatmap pixels to the analysed image, so the
     * model can run at 256×256 while the corners are reported at 1088×1088.
     */
    fun decode(
        heatmap: FloatArray,
        w: Int,
        h: Int,
        channels: Int,
        scaleX: Float = 1f,
        scaleY: Float = 1f
    ): Result? {
        if (w < 8 || h < 8 || channels < 1) return null
        if (heatmap.size < w * h * channels) return null
        return when (channels) {
            4 -> fourChannel(heatmap, w, h, scaleX, scaleY)
            1 -> singleChannel(heatmap, w, h, scaleX, scaleY)
            // Some exports carry a background channel plus four corners; the
            // background is skipped rather than mistaken for a corner.
            // Background channel 0 plus four corner channels: start at 1, or
            // the background's brightest pixel becomes the top-left corner.
            5 -> offsets(heatmap, w, h, start = 1, sx = scaleX, sy = scaleY)
            else -> null
        }
    }

    /** One channel per corner — the layout `docaligner_heatmap` uses. */
    private fun fourChannel(heatmap: FloatArray, w: Int, h: Int, sx: Float, sy: Float): Result? =
        offsets(heatmap, w, h, start = 0, sx = sx, sy = sy)

    private fun offsets(
        heatmap: FloatArray,
        w: Int,
        h: Int,
        start: Int,
        sx: Float,
        sy: Float
    ): Result? {
        val px = FloatArray(4)
        val py = FloatArray(4)
        var sum = 0.0
        for (c in 0 until 4) {
            var best = -1
            var bestV = Float.NEGATIVE_INFINITY
            val base = (start + c) * w * h
            for (i in 0 until w * h) {
                val v = heatmap[base + i]
                if (v > bestV) { bestV = v; best = i }
            }
            if (best < 0 || bestV < MIN_PEAK) return null
            px[c] = (best % w).toFloat()
            py[c] = (best / w).toFloat()
            sum += bestV
        }
        return finish(px, py, sum / 4.0, 4, sx, sy, w, h)
    }

    /**
     * One channel with four blobs — used by single-class corner models.
     *
     * Non-maximum suppression is done explicitly (a 3×3 neighbourhood) instead
     * of taking the four brightest pixels: without it, one strong blob yields
     * four neighbours and the quad collapses to a point.
     */
    private fun singleChannel(heatmap: FloatArray, w: Int, h: Int, sx: Float, sy: Float): Result? {
        val peaks = ArrayList<IntArray>(16)
        val separation = max(3f, min(w, h) * 0.08f)
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val i = y * w + x
                val v = heatmap[i]
                if (v < MIN_PEAK) continue
                var isMax = true
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        if (heatmap[(y + dy) * w + (x + dx)] > v) { isMax = false; break }
                    }
                    if (!isMax) break
                }
                if (isMax) peaks.add(intArrayOf(x, y, (v * 1000f).toInt()))
            }
        }
        if (peaks.size < 4) return null
        peaks.sortByDescending { it[2] }
        val chosen = ArrayList<IntArray>(4)
        for (p in peaks) {
            if (chosen.size == 4) break
            val far = chosen.all { hypot((it[0] - p[0]).toFloat(), (it[1] - p[1]).toFloat()) >= separation }
            if (far) chosen.add(p)
        }
        if (chosen.size < 4) return null
        val px = FloatArray(4) { chosen[it][0].toFloat() }
        val py = FloatArray(4) { chosen[it][1].toFloat() }
        val conf = chosen.sumOf { it[2] / 1000.0 } / 4.0
        return finish(px, py, conf, 1, sx, sy, w, h)
    }

    /** Ordering + geometry validation, shared by both layouts. */
    private fun finish(
        px: FloatArray,
        py: FloatArray,
        confidence: Double,
        channels: Int,
        sx: Float,
        sy: Float,
        w: Int,
        h: Int
    ): Result? {
        // The same corner twice is not a quad, and it is what a single-channel
        // peak pair looks like when the suppression radius is too small.
        for (i in 0 until 4) {
            for (j in i + 1 until 4) {
                if (hypot(px[i] - px[j], py[i] - py[j]) < MIN_EDGE) return null
            }
        }
        val ordered = ImageOps.orderQuad(px, py)
        val qx = FloatArray(4) { ordered.first[it] * sx }
        val qy = FloatArray(4) { ordered.second[it] * sy }
        if (!ImageOps.isConvexQuad(qx, qy, minEdge = MIN_EDGE.toDouble())) return null
        // A quad pinned to the heatmap border is the model answering "the page
        // is the frame", which is not an answer.  The margin is 1.5 heatmap
        // pixels — the peak sits on the last pixel index, one short of the
        // border — and is scaled with the coordinates.
        val mX = 1.5f * sx
        val mY = 1.5f * sy
        val edgeHugging = qx.all { it <= mX || it >= w * sx - mX } &&
            qy.all { it <= mY || it >= h * sy - mY }
        if (edgeHugging) return null
        if (!(confidence in 0.0..1.0) || confidence < MIN_PEAK) return null
        return Result(qx, qy, confidence, channels)
    }

    /** Area share, for the caller's own accept/reject rules. */
    fun share(r: Result, imageW: Int, imageH: Int): Double {
        if (imageW <= 0 || imageH <= 0) return 0.0
        var a = 0.0
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            a += r.x[i] * r.y[j] - r.x[j] * r.y[i]
        }
        return abs(a) / 2.0 / (imageW.toDouble() * imageH)
    }
}
