package ir.atieh.formocr.pipeline

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Sub-pixel refinement of a detected document quad.
 *
 * [DocumentDetector] simplifies a thresholded blob's outline with
 * Douglas-Peucker.  That gives corners that are correct to within the
 * simplification tolerance — a few pixels at working width — but they sit on
 * the *thresholded* edge, which is biased by the blur radius and the
 * morphological close.  A warp driven by corners that are 3-5 px inside the
 * real paper edge crops the outermost printed rule; corners 3-5 px outside
 * pull desk into the page.  Both are visible in the grid fit as a scale or
 * pitch error.
 *
 * This stage snaps each edge to the strongest gradient along its length:
 *
 *  1. sample points along the edge, away from the corners;
 *  2. at each sample, walk along the edge normal and keep the position of
 *     maximum gradient magnitude (the physical paper edge);
 *  3. fit a straight line to those positions (total least squares);
 *  4. intersect adjacent edge lines to get the refined corners.
 *
 * Fitting a line to ~20 samples is what makes this stable: one noisy sample
 * cannot move the corner, which is the failure mode of snapping each corner
 * independently.  Every step has a fallback to the original corner, so a
 * frame with no usable gradient returns the input quad unchanged — refinement
 * can only move a corner when the pixels actually support the move.
 *
 * Pure Kotlin over [Gray], no OpenCV, unit-testable on synthetic scenes.
 */
object CornerRefiner {

    /** Samples taken along each edge. */
    private const val SAMPLES = 24

    /** Fraction of the edge kept clear of the corners when sampling. */
    private const val EDGE_MARGIN = 0.12

    /** Minimum gradient magnitude (levels) for a sample to be trusted. */
    private const val MIN_GRADIENT = 8.0

    /** A sample must reach this share of the edge's peak gradient. */
    private const val PEAK_FRACTION = 0.35

    /** Minimum samples for a line fit. */
    private const val MIN_POINTS = 6

    /**
     * Refine [quad] against [gray].
     *
     * @param gray the frame the quad was detected in (same coordinates)
     * @param quad corners TL, TR, BR, BL in [gray] coordinates
     * @return a quad with the same winding; identical to [quad] when the
     *   gradient does not support a move
     */
    fun refine(gray: Gray, quad: DocumentDetector.Quad): DocumentDetector.Quad {
        if (gray.w < 40 || gray.h < 40) return quad
        val sm = ImageOps.boxBlur(gray, 1)
        val grad = gradientMagnitude(sm)

        // Fit one line per edge.  Edge i runs corner i -> corner i+1.
        val lines = Array(4) { e ->
            fitEdgeLine(grad, gray.w, gray.h, quad, e)
        }
        // A corner needs both of its edges.  When one edge could not be
        // fitted, its two corners keep their original position instead of
        // being dragged by the neighbour's line -- a partial refinement is
        // strictly better than a wrong one.

        val rx = FloatArray(4)
        val ry = FloatArray(4)
        var moved = 0.0
        for (i in 0 until 4) {
            val prevEdge = (i + 3) % 4
            val thisEdge = i
            val l1 = lines[prevEdge]
            val l2 = lines[thisEdge]
            val p = if (l1 != null && l2 != null) {
                intersect(l1, l2)
            } else {
                null
            }
            if (p == null) {
                rx[i] = quad.x[i]
                ry[i] = quad.y[i]
            } else {
                // Clamp the move: a line fit that runs away (a desk edge
                // parallel to the paper edge) must not teleport a corner.
                val ox = quad.x[i].toDouble()
                val oy = quad.y[i].toDouble()
                val dx = p.first - ox
                val dy = p.second - oy
                val dist = hypot(dx, dy)
                val maxMove = max(10.0, edgeLength(quad, thisEdge) * 0.10)
                if (dist > maxMove) {
                    val k = maxMove / dist
                    rx[i] = (ox + dx * k).toFloat()
                    ry[i] = (oy + dy * k).toFloat()
                } else {
                    rx[i] = p.first.toFloat()
                    ry[i] = p.second.toFloat()
                }
                moved += dist
            }
        }
        if (moved < 0.5) return quad
        val refined = DocumentDetector.Quad(rx, ry)
        // A refinement that folds the quad or changes its area wildly is a
        // fit that latched onto something else; keep the original.
        if (!ImageOps.isConvexQuad(rx, ry)) return quad
        val a0 = ImageOps.quadArea(quad.x, quad.y)
        val a1 = ImageOps.quadArea(rx, ry)
        if (a0 <= 0.0 || a1 / a0 !in 0.70..1.30) return quad
        return refined
    }

    /** Largest corner displacement between [a] and [b], in pixels. */
    fun maxDisplacement(a: DocumentDetector.Quad, b: DocumentDetector.Quad): Double {
        var m = 0.0
        for (i in 0 until 4) {
            m = max(m, hypot((a.x[i] - b.x[i]).toDouble(), (a.y[i] - b.y[i]).toDouble()))
        }
        return m
    }

    private fun edgeLength(q: DocumentDetector.Quad, e: Int): Double {
        val a = e
        val b = (e + 1) % 4
        return hypot((q.x[b] - q.x[a]).toDouble(), (q.y[b] - q.y[a]).toDouble())
    }

    /** Central-difference gradient magnitude of a smoothed frame. */
    private fun gradientMagnitude(sm: Gray): DoubleArray {
        val w = sm.w
        val h = sm.h
        val out = DoubleArray(w * h)
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val gx = (sm.data[row + x + 1].toInt() and 0xFF) - (sm.data[row + x - 1].toInt() and 0xFF)
                val gy = (sm.data[row + w + x].toInt() and 0xFF) - (sm.data[row - w + x].toInt() and 0xFF)
                out[row + x] = hypot(gx.toDouble(), gy.toDouble())
            }
        }
        return out
    }

    /** A fitted line: a point on it and its direction (unit). */
    private class Line(val px: Double, val py: Double, val dx: Double, val dy: Double)

    /**
     * Fit the physical edge under quad edge [e] by gradient maxima.
     *
     * Returns null when fewer than [MIN_POINTS] samples agree on a line, or
     * when the samples do not span a useful share of the edge.
     */
    private fun fitEdgeLine(
        grad: DoubleArray,
        w: Int,
        h: Int,
        quad: DocumentDetector.Quad,
        e: Int
    ): Line? {
        val a = e
        val b = (e + 1) % 4
        val ax = quad.x[a].toDouble()
        val ay = quad.y[a].toDouble()
        val bx = quad.x[b].toDouble()
        val by = quad.y[b].toDouble()
        val ex = bx - ax
        val ey = by - ay
        val len = hypot(ex, ey)
        if (len < 24.0) return null
        val ux = ex / len
        val uy = ey / len
        // Outward normal for TL,TR,BR,BL (clockwise on screen): (dy, -dx).
        val nx = uy
        val ny = -ux
        val searchR = max(6.0, min(24.0, len * 0.04))

        // First pass: find the peak gradient along this edge so the
        // acceptance bar is relative to what the edge actually has.
        val raw = ArrayList<Triple<Double, Double, Double>>(SAMPLES)
        var peak = 0.0
        for (k in 0 until SAMPLES) {
            val t = EDGE_MARGIN + (1.0 - 2.0 * EDGE_MARGIN) * (k / (SAMPLES - 1).toDouble())
            val cx = ax + ex * t
            val cy = ay + ey * t
            var bestD = 0.0
            var bestG = -1.0
            var d = -searchR
            while (d <= searchR) {
                val sx = (cx + nx * d).toInt()
                val sy = (cy + ny * d).toInt()
                if (sx in 1 until w - 1 && sy in 1 until h - 1) {
                    val g = grad[sy * w + sx]
                    if (g > bestG) {
                        bestG = g
                        bestD = d
                    }
                }
                d += 1.0
            }
            if (bestG > peak) peak = bestG
            raw.add(Triple(cx + nx * bestD, cy + ny * bestD, bestG))
        }
        if (peak < MIN_GRADIENT) return null

        val pts = raw.filter { it.third >= max(MIN_GRADIENT, PEAK_FRACTION * peak) }
        if (pts.size < MIN_POINTS) return null

        // Total least squares: centroid + principal axis.
        var mx = 0.0
        var my = 0.0
        for (p in pts) {
            mx += p.first
            my += p.second
        }
        mx /= pts.size
        my /= pts.size
        var sxx = 0.0
        var syy = 0.0
        var sxy = 0.0
        var minT = Double.MAX_VALUE
        var maxT = Double.MIN_VALUE
        for (p in pts) {
            val dx = p.first - mx
            val dy = p.second - my
            sxx += dx * dx
            syy += dy * dy
            sxy += dx * dy
        }
        val theta = 0.5 * atan2(2.0 * sxy, sxx - syy)
        val dirX = cos(theta)
        val dirY = sin(theta)
        for (p in pts) {
            val t = (p.first - mx) * dirX + (p.second - my) * dirY
            if (t < minT) minT = t
            if (t > maxT) maxT = t
        }
        // The samples must actually span the edge; a cluster at one end is
        // a corner artefact, not an edge.
        if (maxT - minT < len * 0.30) return null
        return Line(mx, my, dirX, dirY)
    }

    /** Intersection of two lines, or null when they are near-parallel. */
    private fun intersect(l1: Line, l2: Line): Pair<Double, Double>? {
        // Solve l1.p + s*l1.d = l2.p + t*l2.d
        val det = l1.dx * (-l2.dy) - l1.dy * (-l2.dx)
        if (abs(det) < 1e-9) return null
        val rx = l2.px - l1.px
        val ry = l2.py - l1.py
        val s = (rx * (-l2.dy) - ry * (-l2.dx)) / det
        return Pair(l1.px + s * l1.dx, l1.py + s * l1.dy)
    }
}
