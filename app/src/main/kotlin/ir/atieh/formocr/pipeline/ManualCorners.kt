package ir.atieh.formocr.pipeline

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The four corners become the user's, when the detector cannot see them.
 *
 * Measured reason this exists (1.16.7): on the user's own frame the sheet's top
 * edge carries a normalised gradient of 0.8 while its bottom edge carries 0.1 —
 * white paper on white tile has no boundary to find, and two different
 * single-frame detectors (Hough line pairs, and a perspective-tolerant
 * four-line assembly) both produced zero candidates on it.  Colour/saturation
 * masks were already measured as insufficient.  So the app stops claiming it can
 * see the edge and hands the last 30 % to the one sensor that can: the user,
 * who can drag four handles onto the paper's real corners.
 *
 * The rules here are the part that has to be right, so they are pure functions
 * with tests rather than logic inside a gesture handler: a drag may never make
 * the quad non-convex, self-intersecting, too small to be a page, or leave the
 * frame — and a rejected drag leaves the previous corners in place instead of
 * snapping to something the user did not ask for.
 */
object ManualCorners {

    /** Shortest side a corner may produce; below this the crop cannot hold a row. */
    const val MIN_EDGE_PX = 28f

    /** Smallest share of the frame that can still be a page. */
    const val MIN_AREA_SHARE = 0.03

    /**
     * Moves one corner, or returns null when that position is not allowed.
     *
     * [index] is 0..3 in TL TR BR BL order and refers to the *visual* corner, so
     * a handle stays under the same finger: the quad is never re-ordered
     * underneath the drag, which is what makes a handle jump on other apps.
     */
    fun move(
        quad: FloatArray,
        index: Int,
        x: Float,
        y: Float,
        frameW: Int,
        frameH: Int
    ): FloatArray? {
        if (quad.size < 8 || index !in 0..3 || frameW < 16 || frameH < 16) return null
        if (!x.isFinite() || !y.isFinite()) return null
        val out = quad.copyOf()
        // Clamped to the frame: a finger that leaves the preview must not put a
        // corner outside the pixels that exist.
        out[index * 2] = x.coerceIn(0f, (frameW - 1).toFloat())
        out[index * 2 + 1] = y.coerceIn(0f, (frameH - 1).toFloat())
        return if (usable(out, frameW, frameH)) out else null
    }

    /** True when [quad] can be used as a page at this frame size. */
    fun usable(quad: FloatArray, frameW: Int, frameH: Int): Boolean {
        if (quad.size < 8) return false
        if (!quad.all { it.isFinite() }) return false
        val xs = floatArrayOf(quad[0], quad[2], quad[4], quad[6])
        val ys = floatArrayOf(quad[1], quad[3], quad[5], quad[7])
        // Convex with one consistent winding, which also rules out a bow-tie.
        var sign = 0
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            val k = (i + 2) % 4
            val cross = (xs[j] - xs[i]) * (ys[k] - ys[j]) - (ys[j] - ys[i]) * (xs[k] - xs[j])
            if (abs(cross) < 1e-3) return false
            val s = if (cross > 0) 1 else -1
            if (sign == 0) sign = s else if (s != sign) return false
        }
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            if (hypot(xs[j] - xs[i], ys[j] - ys[i]) < MIN_EDGE_PX) return false
        }
        val area = abs(
            (xs[0] * ys[1] - xs[1] * ys[0]) + (xs[1] * ys[2] - xs[2] * ys[1]) +
                (xs[2] * ys[3] - xs[3] * ys[2]) + (xs[3] * ys[0] - xs[0] * ys[3])
        ) / 2.0
        val frame = frameW.toDouble() * frameH.toDouble()
        return area >= MIN_AREA_SHARE * frame
    }

    /**
     * A starting rectangle when the detector has not found anything at all.
     *
     * Adjust mode must be reachable even when the screen shows no quad — that is
     * precisely the case the user is in — so the handles begin on a centred
     * page-shaped rectangle and the user pulls them onto the sheet.
     */
    fun guideRect(frameW: Float, frameH: Float): FloatArray {
        val w = min(frameW * 0.86f, frameH * 0.86f * 0.72f)
        val h = min(frameH * 0.86f, w * 1.414f)
        val l = (frameW - w) / 2f
        val t = (frameH - h) / 2f
        return floatArrayOf(l, t, l + w, t, l + w, t + h, l, t + h)
    }

    /** One line for the log: what the user's corners came out as. */
    fun describe(quad: FloatArray): String {
        if (quad.size < 8) return "گوشه‌ها: نامعتبر"
        val xs = floatArrayOf(quad[0], quad[2], quad[4], quad[6])
        val ys = floatArrayOf(quad[1], quad[3], quad[5], quad[7])
        val w = ((xs.maxOrNull() ?: 0f) - (xs.minOrNull() ?: 0f)).roundToInt()
        val h = ((ys.maxOrNull() ?: 0f) - (ys.minOrNull() ?: 0f)).roundToInt()
        val corners = (0 until 4).joinToString(" ") { "(${quad[it * 2].roundToInt()},${quad[it * 2 + 1].roundToInt()})" }
        return "گوشه‌ها: دستی ${w}×${h} — $corners"
    }
}
