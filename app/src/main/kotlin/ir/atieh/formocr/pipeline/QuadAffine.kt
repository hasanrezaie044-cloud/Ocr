package ir.atieh.formocr.pipeline

import kotlin.math.abs

/**
 * The affine map between two views of the same four corners, and its inverse.
 *
 * Why this exists: the preview draws its quad in **widget** coordinates (the
 * size of the preview box on screen) while the capture pipeline works in the
 * analyser's **frame** coordinates.  A corner the user drags is known in widget
 * coordinates and the crop needs it in frame coordinates, so one of the two
 * directions has to be computed.  Rather than duplicate the analyser's
 * rotation/scale logic — which is exactly the kind of second copy that drifts —
 * the map is fitted from the four corners that are already known in both
 * spaces, and then inverted.
 *
 * The fit is a least-squares affine (six coefficients, four point pairs), which
 * is exact for the rotation + scale + translation the analyser applies and does
 * not blow up on the small rounding error in between.
 */
object QuadAffine {

    /**
     * `dst ≈ [a b c; d e f] · (x, y, 1)`, fitted to the four corners of [src]
     * and [dst] (each 8 floats, TL TR BR BL).  Null when the fit is degenerate.
     */
    fun fit(src: FloatArray, dst: FloatArray): DoubleArray? {
        if (src.size < 8 || dst.size < 8) return null
        val a = Array(3) { DoubleArray(3) }
        val bx = DoubleArray(3)
        val by = DoubleArray(3)
        for (i in 0 until 4) {
            val x = src[i * 2].toDouble()
            val y = src[i * 2 + 1].toDouble()
            val row = doubleArrayOf(x, y, 1.0)
            for (r in 0..2) {
                for (c in 0..2) a[r][c] += row[r] * row[c]
                bx[r] += row[r] * dst[i * 2].toDouble()
                by[r] += row[r] * dst[i * 2 + 1].toDouble()
            }
        }
        val sx = solve3(a, bx) ?: return null
        val sy = solve3(a, by) ?: return null
        return doubleArrayOf(sx[0], sx[1], sx[2], sy[0], sy[1], sy[2])
    }

    /** Applies a fitted map to one point. */
    fun apply(m: DoubleArray, x: Float, y: Float): FloatArray =
        floatArrayOf(
            (m[0] * x + m[1] * y + m[2]).toFloat(),
            (m[3] * x + m[4] * y + m[5]).toFloat()
        )

    /** The inverse map, or null when [m] collapses the plane. */
    fun invert(m: DoubleArray): DoubleArray? {
        if (m.size < 6) return null
        val det = m[0] * m[4] - m[1] * m[3]
        if (abs(det) < 1e-9) return null
        return doubleArrayOf(
            m[4] / det,
            -m[1] / det,
            (m[1] * m[5] - m[4] * m[2]) / det,
            -m[3] / det,
            m[0] / det,
            (m[3] * m[2] - m[0] * m[5]) / det
        )
    }

    /**
     * A quad dragged in widget space, expressed in the analyst's frame space.
     *
     * [frameQuad] and [widgetQuad] are the *same* detected page in the two
     * spaces — they are what makes the mapping knowable.  Null when they do not
     * exist (nothing to derive the map from) or when the map is degenerate.
     */
    fun manualToFrame(
        frameQuad: FloatArray,
        widgetQuad: FloatArray,
        manualWidgetQuad: FloatArray
    ): FloatArray? {
        val forward = fit(frameQuad, widgetQuad) ?: return null
        val back = invert(forward) ?: return null
        if (manualWidgetQuad.size < 8) return null
        val out = FloatArray(8)
        for (i in 0 until 4) {
            val p = apply(back, manualWidgetQuad[i * 2], manualWidgetQuad[i * 2 + 1])
            out[i * 2] = p[0]
            out[i * 2 + 1] = p[1]
        }
        if (!finite(out)) return null
        if (!ImageOps.isConvexQuad(
                floatArrayOf(out[0], out[2], out[4], out[6]),
                floatArrayOf(out[1], out[3], out[5], out[7])
            )
        ) {
            return null
        }
        return out
    }

    /** A pure scale, for the case where only the frame size is known. */
    fun scaleTo(quad: FloatArray, sx: Float, sy: Float): FloatArray? {
        if (quad.size < 8 || !sx.isFinite() || !sy.isFinite() || sx == 0f || sy == 0f) return null
        return FloatArray(8) { i -> if (i % 2 == 0) quad[i] * sx else quad[i] * sy }
    }

    private fun finite(q: FloatArray): Boolean = q.all { it.isFinite() }

    /** Cramer's rule on a 3x3 system; null when it is singular. */
    private fun solve3(a: Array<DoubleArray>, b: DoubleArray): DoubleArray? {
        val det = a[0][0] * (a[1][1] * a[2][2] - a[1][2] * a[2][1]) -
            a[0][1] * (a[1][0] * a[2][2] - a[1][2] * a[2][0]) +
            a[0][2] * (a[1][0] * a[2][1] - a[1][1] * a[2][0])
        if (abs(det) < 1e-9) return null
        // Cramer's rule: three determinants, no allocation games, and nothing to
        // get wrong when reading it.
        fun det3(m: Array<DoubleArray>): Double =
            m[0][0] * (m[1][1] * m[2][2] - m[1][2] * m[2][1]) -
                m[0][1] * (m[1][0] * m[2][2] - m[1][2] * m[2][0]) +
                m[0][2] * (m[1][0] * m[2][1] - m[1][1] * m[2][0])

        val out = DoubleArray(3)
        for (col in 0..2) {
            val m = Array(3) { r ->
                val row = a[r].copyOf()
                row[col] = b[r]
                row
            }
            out[col] = det3(m) / det
        }
        return out
    }
}
