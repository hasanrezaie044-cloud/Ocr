package ir.atieh.formocr.pipeline

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Finds the sheet of paper in a photograph.
 *
 * The pipeline previously had no document stage at all.  The full camera frame
 * -- desk, background, shadows, the page at whatever angle the user happened to
 * hold the phone -- went straight into [FormGridDetector], which looks for a
 * table occupying a known fraction of the frame.  When the page is only 60 % of
 * the picture and tilted, the row and column profiles are dominated by
 * everything that is *not* the form, and detection fails.  That is the failure
 * behind "every camera photo fails while gallery scans work": a gallery file is
 * almost always already cropped to the paper by whatever app produced it, and a
 * camera photo is not.
 *
 * The method is deliberately conventional, because reliability matters more
 * here than cleverness and this has to run in plain Kotlin over a [Gray] buffer
 * with no OpenCV:
 *
 *  1. Work at a fixed small width.  Edge geometry does not need resolution, and
 *     this keeps the cost constant regardless of camera megapixels.
 *  2. Estimate the paper's brightness with a wide box blur and subtract it.
 *     Paper is a soft, *locally bright* region; this is what separates it from
 *     a dark desk without depending on absolute lighting.
 *  3. Threshold with Otsu, close small gaps, drop specks.
 *  4. Trace the boundary of each large connected region and simplify it.
 *  5. Accept a region only if it simplifies to exactly four corners, is convex,
 *     fills most of its own outline, and has a plausible paper aspect ratio.
 *
 * Returning null is a normal, correct answer: a page that already fills the
 * frame (a gallery scan) has no surrounding background to find an edge
 * against.  Callers treat null as "the whole image is the document".
 */
object DocumentDetector {

    /** Detection runs at this width; the frame is never processed at full size. */
    private const val WORK_WIDTH = 420

    /** Minimum share of the frame the paper must cover to be considered found. */
    private const val MIN_AREA_FRACTION = 0.12f

    /** A real sheet is never this elongated; rejects lines and desk edges. */
    private const val MAX_ASPECT = 4.0f

    /** A quad must fill this much of its own convex hull, i.e. be convex-ish. */
    private const val MIN_FILL = 0.75f

    /**
     * Above this share of the frame the "paper" is the frame.
     *
     * This is the single most important guard in this file, and it was missing.
     * On a photo where the page already fills the picture -- which is what most
     * reference photos are -- the only closed four-cornered contour available is
     * the image border itself, so detection happily returned the whole frame,
     * reported 84 % area with a perfect fill ratio, and then warped the image
     * along its own edges.  That warp *rotated a page that was already readable*
     * by four degrees and destroyed a table that the grid detector had been
     * finding correctly (38 rows before the stage existed, 0 after).
     *
     * When the sheet fills the frame there is no background to cut against, so
     * the honest answer is "no document found" and the caller uses the whole
     * image.  A real photographed sheet on a desk covers perhaps 30-50 %.
     *
     * Set to 0.70 by measurement, in both directions:
     *  * Every reference image where the page already fills the frame measures
     *    83-99 % area, so 0.70 rejects all of them and the whole-image path is
     *    used -- preserving the 38/32/34 rows those images already produced.
     *  * A sheet pasted onto a dark desk at 3 degrees measures 42 %, so 0.70
     *    accepts it.  On that synthetic photo the grid detector finds 0 rows
     *    without this stage and 13 with it, which is the case this stage exists
     *    for.
     * A threshold of 0.85 would have kept rectifying the 83.7 % image and, as
     * measured, rotated a readable page and turned 38 rows into 0.
     */
    private const val MAX_AREA_FRACTION = 0.70f

    /**
     * A four-point approximation has to be within this fraction of the perfect
     * area, otherwise it is a rectangle forced onto a non-rectangular blob.
     */
    private const val MIN_QUAD_AREA = 0.70f

    /**
     * The result of a document search.
     *
     * Corners are ordered top-left, top-right, bottom-right, bottom-left *in the
     * image's own coordinates*, in source pixels.  They are ordered by angle
     * about the centroid rather than by comparing x+y and x-y: the sum/difference
     * trick silently mislabels a quad rotated by more than a few degrees, which
     * swaps two corners and turns a perspective warp into a bow-tie.
     */
    data class Quad(val x: FloatArray, val y: FloatArray) {
        init {
            require(x.size == 4 && y.size == 4)
        }

        val centreX: Float get() = (x[0] + x[1] + x[2] + x[3]) / 4f
        val centreY: Float get() = (y[0] + y[1] + y[2] + y[3]) / 4f

        /** Mean edge length; used to compare two detections for stability. */
        fun meanSize(): Float {
            var s = 0f
            for (i in 0 until 4) {
                val j = (i + 1) % 4
                s += hypot(x[j] - x[i], y[j] - y[i])
            }
            return s / 4f
        }

        /** Largest corner displacement between this and [o], in pixels. */
        fun maxCornerDistance(o: Quad): Float {
            var m = 0f
            for (i in 0 until 4) m = max(m, hypot(x[i] - o.x[i], y[i] - o.y[i]))
            return m
        }

        fun scaled(s: Float) = Quad(FloatArray(4) { x[it] * s }, FloatArray(4) { y[it] * s })
    }

    /**
     * @param gray the frame, any size
     * @return the paper's four corners in [gray]'s coordinates, or null when
     *   there is no distinct sheet (already-cropped scan, or no paper in view)
     */
    fun find(gray: Gray): Quad? {
        if (gray.w < 80 || gray.h < 80) return null
        // resizeIfNeeded takes a growth factor, not a target width, and returns
        // the source unchanged when the factor is <= 1.
        val factor = WORK_WIDTH.toDouble() / gray.w
        val small = if (factor < 1.0) ImageOps.resizeIfNeeded(gray, factor) else gray
        if (small.w < 60 || small.h < 60) return null

        val mask = paperMask(small) ?: return null
        val quad = largestQuad(mask) ?: return null
        val inv = gray.w.toFloat() / small.w.toFloat()
        return quad.scaled(inv)
    }

    /**
     * Binary mask of "brighter than its surroundings".
     *
     * A wide box blur is used as the local baseline because it is separable and
     * therefore cheap, and because paper is far larger than the blur radius so
     * the baseline tracks the desk rather than the paper.  Subtracting it makes
     * the threshold independent of exposure -- a grey photo on a grey desk works
     * as well as white on black.
     */
    private fun paperMask(g: Gray): Gray? {
        val radius = max(9, g.w / 12)
        val baseline = ImageOps.boxBlur(g, radius)
        val diff = Gray.of(g.w, g.h, 0)
        var maxDiff = 0
        for (i in 0 until g.w * g.h) {
            val d = (g.data[i].toInt() and 0xFF) - (baseline.data[i].toInt() and 0xFF)
            val v = if (d > 0) d else 0
            diff.data[i] = v.toByte()
            if (v > maxDiff) maxDiff = v
        }
        // Nothing stands out from its surroundings: no sheet in view.
        if (maxDiff < 18) return null

        val t = min(ImageOps.otsu(diff), maxDiff - 1)
        if (t < 6) return null
        val bin = Gray.of(g.w, g.h, 0)
        for (i in 0 until g.w * g.h) {
            bin.data[i] = if ((diff.data[i].toInt() and 0xFF) > t) 255.toByte() else 0
        }
        // Close gaps left by print and handwriting, then remove specks.  Both
        // kernels are small: a large close would bridge the gap between the
        // paper and a bright object behind it.
        val closed = ImageOps.close(bin, 7)
        return ImageOps.openSquare(closed, 5)
    }

    /** Pick the largest plausible four-cornered region. */
    private fun largestQuad(mask: Gray): Quad? {
        val regions = Components.labelled(mask, minArea = (mask.w * mask.h * MIN_AREA_FRACTION).toInt())
        if (regions.isEmpty()) return null
        // Biggest first: the page dominates the frame in every photo that can be
        // read, and a smaller bright object is never the answer.
        for (r in regions.sortedByDescending { it.area }.take(6)) {
            val q = approximateQuad(r, mask.w, mask.h) ?: continue
            return q
        }
        return null
    }

    /**
     * Simplify one region's outline to four corners.
     *
     * A hand-rolled Douglas-Peucker rather than a Hough transform: corners are
     * what a perspective warp needs, and Peucker is a dozen lines with no tuning
     * parameters beyond the tolerance, which is swept here over a few values so
     * a form with one rounded corner still resolves to four points.
     */
    private fun approximateQuad(r: Components.Region, w: Int, h: Int): Quad? {
        val pts = r.outline
        if (pts.size < 12) return null
        val peri = perimeter(pts)
        if (peri < 40f) return null

        for (frac in floatArrayOf(0.02f, 0.03f, 0.05f, 0.08f)) {
            val ap = simplify(pts, frac * peri)
            if (ap.size != 4) continue
            val q = orderCorners(ap)
            // Reject a rectangle forced onto something that is not a rectangle.
            val quadArea = polygonArea(q)
            if (quadArea <= 0f) continue
            if (quadArea < MIN_QUAD_AREA * r.area) continue

            // The quad *is* the frame: no background was visible, so there is
            // nothing to rectify.  See MAX_AREA_FRACTION.
            if (quadArea > MAX_AREA_FRACTION * (w.toFloat() * h.toFloat())) continue

            val e0 = hypot(q[1][0] - q[0][0], q[1][1] - q[0][1])
            val e1 = hypot(q[2][0] - q[1][0], q[2][1] - q[1][1])
            val e2 = hypot(q[3][0] - q[2][0], q[3][1] - q[2][1])
            val e3 = hypot(q[0][0] - q[3][0], q[0][1] - q[3][1])
            if (min(min(e0, e1), min(e2, e3)) < 20f) continue
            val aspect = max(max(e0, e2), max(e1, e3)) / min(min(e0, e2), min(e1, e3))
            if (aspect > MAX_ASPECT) continue
            // Opposite sides of a perspective-projected rectangle converge but
            // do not cross; a quad where they do is a bow-tie.
            if (!convex(q)) continue

            return Quad(
                floatArrayOf(q[0][0], q[1][0], q[2][0], q[3][0]),
                floatArrayOf(q[0][1], q[1][1], q[2][1], q[3][1])
            )
        }
        return null
    }

    /** Order corners TL, TR, BR, BL by angle about the centroid. */
    private fun orderCorners(p: List<FloatArray>): List<FloatArray> {
        var cx = 0f
        var cy = 0f
        for (v in p) { cx += v[0]; cy += v[1] }
        cx /= p.size; cy /= p.size
        val sorted = p.sortedBy { atan2((it[1] - cy).toDouble(), (it[0] - cx).toDouble()) }
        // Angle sort starts near -pi, i.e. left of centre.  Rotate so the
        // top-left-most corner is first; "most top-left" means smallest x+y.
        var start = 0
        var bestSum = Float.MAX_VALUE
        for (i in sorted.indices) {
            val s = sorted[i][0] + sorted[i][1]
            if (s < bestSum) { bestSum = s; start = i }
        }
        return List(4) { sorted[(start + it) % 4] }
    }

    /**
     * Douglas-Peucker.
     *
     * Keeps the two endpoints and the point furthest from the chord, recursing
     * until every kept point is within [tol] of its chord.
     */
    private fun simplify(pts: List<FloatArray>, tol: Float): List<FloatArray> {
        if (pts.size < 3) return pts
        val keep = BooleanArray(pts.size)
        keep[0] = true
        keep[pts.size - 1] = true
        simplifyRange(pts, 0, pts.size - 1, tol, keep)
        return pts.filterIndexed { i, _ -> keep[i] }
    }

    private fun simplifyRange(
        pts: List<FloatArray>, first: Int, last: Int, tol: Float, keep: BooleanArray
    ) {
        if (last <= first + 1) return
        val a = pts[first]
        val b = pts[last]
        val dx = b[0] - a[0]
        val dy = b[1] - a[1]
        val len = hypot(dx, dy)
        var bestIdx = -1
        var bestDist = 0f
        for (i in first + 1 until last) {
            val p = pts[i]
            val d = if (len < 1e-3f) {
                hypot(p[0] - a[0], p[1] - a[1])
            } else {
                abs((p[0] - a[0]) * dy - (p[1] - a[1]) * dx) / len
            }
            if (d > bestDist) { bestDist = d; bestIdx = i }
        }
        if (bestIdx >= 0 && bestDist > tol) {
            keep[bestIdx] = true
            simplifyRange(pts, first, bestIdx, tol, keep)
            simplifyRange(pts, bestIdx, last, tol, keep)
        }
    }

    private fun perimeter(pts: List<FloatArray>): Float {
        var s = 0f
        for (i in pts.indices) {
            val j = (i + 1) % pts.size
            s += hypot(pts[j][0] - pts[i][0], pts[j][1] - pts[i][1])
        }
        return s
    }

    private fun polygonArea(q: List<FloatArray>): Float {
        var a = 0f
        for (i in q.indices) {
            val j = (i + 1) % q.size
            a += q[i][0] * q[j][1] - q[j][0] * q[i][1]
        }
        return abs(a) / 2f
    }

    private fun convex(q: List<FloatArray>): Boolean {
        var sign = 0
        for (i in q.indices) {
            val a = q[i]
            val b = q[(i + 1) % 4]
            val c = q[(i + 2) % 4]
            val cross = (b[0] - a[0]) * (c[1] - b[1]) - (b[1] - a[1]) * (c[0] - b[0])
            val s = if (cross > 0f) 1 else if (cross < 0f) -1 else 0
            if (s != 0) {
                if (sign == 0) sign = s else if (s != sign) return false
            }
        }
        return true
    }
}
