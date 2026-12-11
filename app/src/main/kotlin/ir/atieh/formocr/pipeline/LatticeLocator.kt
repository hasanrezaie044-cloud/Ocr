package ir.atieh.formocr.pipeline

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Finds the sheet by finding the **printed lattice of a form**, for the shots
 * where no paper outline can be found at all.
 *
 * Why this exists, in measurements rather than in principle
 * --------------------------------------------------------
 * On the two real photographs this project has to survive, `DocumentDetector`
 * returns nothing and `PageLocator` reports «برگه پیدا نشد»:
 *
 *  * the 2400x1800 capture of the form on a **white sofa** — the sheet is not
 *    brighter than what surrounds it (measured brightness step across its own
 *    outline **+0.027**, the bar is +0.22), and the whole frame is one bright
 *    class (81.7 % of it), so the brightness stages are blind;
 *  * the 2992x2992 capture of the form on a wooden floor — the edge map's Otsu
 *    cut leaves an 11 % mask in which **no connected region reaches 12 % of the
 *    frame**, so the contour stage has no candidate, and the strongest closed
 *    rectangle in the picture is the form's *printed* border, whose brightness
 *    step is **−0.100** (inside is inkier than the paper margin outside).
 *
 * What both photos *do* have is the thing this file looks for: a printed table —
 * many long thin rules with regular spacing, twice over, at right angles. A sofa,
 * a rug, a picture frame and a knitted blanket never have that. So the lattice is
 * a more specific signal than "a bright region" or "a long edge", and it is
 * cheap: two morphological openings, a block-density map and four line fits.
 *
 * Why not Hough, and why not contours
 * -----------------------------------
 * Both were prototyped against these two photos before this file was written.
 * The Hough accumulator's top peaks belong to the **picture frame behind the
 * page** (a 302-vote vertical line spanning the frame height) and to the rug, and
 * its rho profiles are dense enough that autocorrelation reports the minimum lag
 * on every orientation. Connected components do not help either: every printed
 * rule touches the table's border, so the entire grid is *one* component of
 * 2 596 px whose convex hull needs 10 points. Density of *rule-shaped* ink in
 * 16 px blocks survives both problems — measured on the same two photos it
 * lands on the table every time (see [locate]).
 *
 * What it deliberately does not do
 * --------------------------------
 * It does not decide that a lattice is a *page*. When the frame is already a
 * scan, the lattice is printing inside a page and cropping there would cut a
 * gallery import down to its own table. The test is applied to the **frame's
 * own border band**, not to the area around the lattice, because that is the
 * question being asked ("is there a background at all?"): a photographed sheet
 * always has scene at the frame edge, a scan has paper.
 *
 * Measured, outer 6 % of a 700 px working frame:
 *
 * | frame | median | share ≥ 210 | verdict |
 * |---|---|---|---|
 * | 2992² photograph, form on a wooden floor | 151 | 0.01 | crop |
 * | 825×1090 capture, form on a white sofa | 236 | 0.72 | crop |
 * | three reference scans this project ships | 254 | 0.92–0.93 | no crop |
 *
 * The two populations are not close, and the sofa is on the correct side of the
 * line even though it is white paper on white upholstery.
 */
object LatticeLocator {

    /**
     * Working width for the search. Wider than [DocumentDetector]'s 420 on
     * purpose: a form's rules are 8-12 px apart in a 2400 px frame, and at 420
     * they blur into one grey band. This runs once per capture, not per preview
     * frame.
     */
    const val WORK_WIDTH = 700

    /** Local darkness that counts as printed ink, in grey levels. */
    private const val INK_CONTRAST = 18

    /** Bridge for rules interrupted by handwriting, as a kernel size. */
    private const val CLOSE = 9

    /** A rule is at least this share of the frame's width (height) long. */
    private const val OPEN_FRACTION = 0.05

    /** Density block, in working pixels. */
    private const val BLOCK = 16

    /** A block belongs to the lattice above this share of the busiest block. */
    private const val DENSITY_FRACTION = 0.18

    /** The lattice must be at least this much of the frame, or it is noise. */
    private const val MIN_AREA = 0.06

    /**
     * Above this share the "lattice" is the whole picture, which cannot be
     * cropped meaningfully — and would only happen on a page that fills the
     * frame, where the whole-frame path is already correct.
     */
    private const val MAX_AREA = 0.80

    /**
     * The frame's border band is paper when its median brightness is at least
     * this and this share of it is at least [PAPER_PIXEL].  Measured: scans
     * 254/0.93, the sofa capture 236/0.72, the wooden-floor capture 151/0.01.
     */
    private const val PAPER_BORDER_MEDIAN = 240
    private const val PAPER_BORDER_SHARE = 0.88
    private const val PAPER_PIXEL = 210

    /** Width of the border band as a share of the frame's short side. */
    private const val BORDER_FRACTION = 0.06

    /**
     * How far the lattice has to stay clear of the frame's edge, as a share of
     * the short side, for its corners to be the sheet's rather than the
     * frame's.  Measured: the two real captures 8.6-27 %, every scan and
     * screenshot in the repository 0-2.3 %.
     */
    private const val MARGIN_FRACTION = 0.05

    /** Points a line fit needs before it is allowed to produce a corner. */
    private const val MIN_FIT_POINTS = 40

    /**
     * A lattice, in [gray]'s coordinates.
     *
     * @param quad the four corners, ordered TL TR BR BL
     * @param rules how many rule-shaped ink runs the density map found, for the
     *   event log
     * @param ringMean brightness of the band outside the lattice (0..255)
     * @param ringGrad mean gradient magnitude of the same band
     */
    data class Lattice(
        val quad: DocumentDetector.Quad,
        val rules: Int,
        /** Brightness of the band just outside the lattice, for the event log. */
        val ringMean: Double,
        /** Mean gradient of the same band, for the event log. */
        val ringGrad: Double,
        /** Median brightness of the frame's border band, for the event log. */
        val borderMedian: Double
    )

    /** What the frame's own border band looks like. */
    private class Border(val median: Double, val share: Double)

    /**
     * @param gray the upright capture
     * @param workWidth search width; the default is the one the thresholds above
     *   were measured at, and a test may shrink it for speed
     * @return the lattice's quad, or null when there is no lattice, when it is
     *   too small or too large, or when the frame around it is paper
     */
    fun locate(gray: Gray, workWidth: Int = WORK_WIDTH): Lattice? {
        if (gray.w < 160 || gray.h < 160) return null
        val small = ImageOps.resizeToWidth(gray, workWidth.coerceAtMost(gray.w))
        if (small.w < 160 || small.h < 160) return null
        val w = small.w
        val h = small.h

        // ---- rule-shaped ink ------------------------------------------------
        val ink = inkMask(small)
        val closed = closeH(ink, w, h, CLOSE)
        // Horizontal rules and vertical rules are extracted separately: the
        // union of the two openings is "the ink that is part of a line", which
        // is what a table is made of. Running text, a knitted blanket and a rug
        // are thin in both directions and survive neither.
        val hRules = openH(closed, w, h, oddAtLeast(OPEN_FRACTION * w, 5))
        val vRules = openV(closed, w, h, oddAtLeast(OPEN_FRACTION * h, 5))
        val rules = BooleanArray(w * h) { hRules[it] || vRules[it] }
        var ruleCount = 0
        for (i in rules.indices) if (rules[i]) ruleCount++
        if (ruleCount < MIN_FIT_POINTS) return null

        // ---- where the rules are dense -------------------------------------
        val bbox = denseBox(rules, w, h) ?: return null
        val bw = (bbox[2] - bbox[0])
        val bh = (bbox[3] - bbox[1])
        if (bw < w * 0.18f || bh < h * 0.18f) return null
        val area = bw.toDouble() * bh / (w.toDouble() * h)
        if (area < MIN_AREA || area > MAX_AREA) return null
        // A lattice that reaches the frame's edge cannot give the sheet's
        // corners: the surroundings were never photographed, so any quad drawn
        // for it would be invented.  Insisting on a margin costs nothing on the
        // two real captures, whose lattices are 14-27 % of the frame clear of
        // the edge, and it is what keeps three other kinds of input on the
        // whole-frame path they had before: a competitor's scan cropped at the
        // page edge (1 700x2 397, lattice 2.3 % from the edge), the reference
        // scan, and the app's own processing screenshot, whose form is cut off
        // at the left — cropping that one to the visible part of its table took
        // its grid from 34 rows to 17 (RealCaptureBenchmarkTest).
        val margin = max(2, (min(w, h) * MARGIN_FRACTION).roundToInt())
        if (bbox[0] < margin || bbox[1] < margin || bbox[2] > w - margin || bbox[3] > h - margin) {
            return null
        }

        // ---- is this frame already a page? --------------------------------
        val border = borderStats(small)
        if (border.median >= PAPER_BORDER_MEDIAN && border.share >= PAPER_BORDER_SHARE) return null
        val (ringMean, ringGrad) = ring(small, bbox)
        val borderMedian = border.median

        // ---- four sides, fitted to the rules themselves ---------------------
        val quad = tiltedQuad(rules, w, h, bbox) ?: axisAlignedQuad(bbox)
        val k = gray.w.toFloat() / w
        val scaled = scaleTo(quad, k)
        // A tilted fit that is not a believable quad is a fit to the wrong
        // points; the block bounds are then the honest answer.
        val out = if (ImageOps.isConvexQuad(scaled.x, scaled.y, minEdge = min(gray.w, gray.h) * 0.15)) {
            scaled
        } else {
            scaleTo(axisAlignedQuad(bbox), k)
        }
        return Lattice(out, ruleCount, ringMean, ringGrad, borderMedian)
    }

    // ---------------------------------------------------------------- masks

    /** Printed ink: darker than its own wide neighbourhood. */
    private fun inkMask(g: Gray): BooleanArray {
        val bg = ImageOps.boxBlur(g, 4)
        return BooleanArray(g.w * g.h) {
            ((bg.data[it].toInt() and 0xFF) - (g.data[it].toInt() and 0xFF)) >= INK_CONTRAST
        }
    }

    /**
     * Bridge horizontal gaps, then require horizontal continuity.
     *
     * A printed rule is interrupted by handwriting, by the photocopier and by
     * the camera's own noise. Without the closing the opening below keeps only
     * the few rules that happen to be clean, which was measured at 10-14 bands
     * on the photographs instead of the form's 40.
     */
    private fun closeH(m: BooleanArray, w: Int, h: Int, k: Int): BooleanArray {
        val d = dilateH(m, w, h, k)
        return erodeH(d, w, h, k)
    }

    private fun openH(m: BooleanArray, w: Int, h: Int, k: Int): BooleanArray {
        val e = erodeH(m, w, h, k)
        return dilateH(e, w, h, k)
    }

    private fun openV(m: BooleanArray, w: Int, h: Int, k: Int): BooleanArray {
        val e = erodeV(m, w, h, k)
        return dilateV(e, w, h, k)
    }

    private fun dilateH(m: BooleanArray, w: Int, h: Int, k: Int): BooleanArray {
        val r = max(1, k / 2)
        val out = BooleanArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            var count = 0
            for (x in -r..r) if (x in 0 until w && m[row + x]) count++
            for (x in 0 until w) {
                if (count > 0) out[row + x] = true
                val add = (x + r + 1).coerceAtMost(w - 1)
                val rem = (x - r).coerceAtLeast(0)
                if (x + r + 1 < w && m[row + add]) count++
                if (x - r >= 0 && m[row + rem]) count--
            }
        }
        return out
    }

    private fun erodeH(m: BooleanArray, w: Int, h: Int, k: Int): BooleanArray {
        val r = max(1, k / 2)
        val out = BooleanArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            var count = 0
            for (x in -r..r) if (x in 0 until w && m[row + x]) count++
            var inWindow = 0
            for (x in -r..r) if (x in 0 until w) inWindow++
            for (x in 0 until w) {
                if (count == inWindow) out[row + x] = true
                if (x + r + 1 < w) {
                    if (m[row + x + r + 1]) count++
                    inWindow++
                }
                if (x - r >= 0) {
                    if (m[row + x - r]) count--
                    inWindow--
                }
            }
        }
        return out
    }

    private fun dilateV(m: BooleanArray, w: Int, h: Int, k: Int): BooleanArray {
        val r = max(1, k / 2)
        val out = BooleanArray(w * h)
        for (x in 0 until w) {
            var count = 0
            for (y in -r..r) if (y in 0 until h && m[y * w + x]) count++
            for (y in 0 until h) {
                if (count > 0) out[y * w + x] = true
                if (y + r + 1 < h && m[(y + r + 1) * w + x]) count++
                if (y - r >= 0 && m[(y - r) * w + x]) count--
            }
        }
        return out
    }

    private fun erodeV(m: BooleanArray, w: Int, h: Int, k: Int): BooleanArray {
        val r = max(1, k / 2)
        val out = BooleanArray(w * h)
        for (x in 0 until w) {
            var count = 0
            var inWindow = 0
            for (y in -r..r) {
                if (y in 0 until h) {
                    inWindow++
                    if (m[y * w + x]) count++
                }
            }
            for (y in 0 until h) {
                if (count == inWindow) out[y * w + x] = true
                if (y + r + 1 < h) {
                    if (m[(y + r + 1) * w + x]) count++
                    inWindow++
                }
                if (y - r >= 0) {
                    if (m[(y - r) * w + x]) count--
                    inWindow--
                }
            }
        }
        return out
    }

    // -------------------------------------------------------------- density

    /**
     * The largest blob of rule-dense blocks, as pixel bounds `[x0, y0, x1, y1]`.
     *
     * Work on 16 px blocks rather than on pixels: a rule that stops for a word,
     * a shadow that darkens one column, or a 1.5° tilt all move a *pixel*
     * measurement, and none of them moves a block's density much. That is why
     * this survives what the contour and Hough stages do not.
     */
    private fun denseBox(rules: BooleanArray, w: Int, h: Int): IntArray? {
        val gw = w / BLOCK
        val gh = h / BLOCK
        if (gw < 6 || gh < 6) return null
        val density = DoubleArray(gw * gh)
        var peak = 0.0
        val cell = (BLOCK * BLOCK).toDouble()
        for (by in 0 until gh) {
            for (bx in 0 until gw) {
                var n = 0
                for (y in by * BLOCK until (by + 1) * BLOCK) {
                    val row = y * w
                    for (x in bx * BLOCK until (bx + 1) * BLOCK) if (rules[row + x]) n++
                }
                val d = n / cell
                density[by * gw + bx] = d
                if (d > peak) peak = d
            }
        }
        if (peak <= 0.0) return null
        val cut = peak * DENSITY_FRACTION
        val on = BooleanArray(gw * gh) { density[it] >= cut }

        // largest 8-connected block region
        val seen = BooleanArray(gw * gh)
        var best: IntArray? = null
        var bestCount = 0
        val stack = IntArray(gw * gh)
        for (start in 0 until gw * gh) {
            if (!on[start] || seen[start]) continue
            var sp = 0
            stack[sp++] = start
            seen[start] = true
            var count = 0
            var minX = gw
            var minY = gh
            var maxX = -1
            var maxY = -1
            while (sp > 0) {
                val i = stack[--sp]
                count++
                val bx = i % gw
                val by = i / gw
                if (bx < minX) minX = bx
                if (bx > maxX) maxX = bx
                if (by < minY) minY = by
                if (by > maxY) maxY = by
                for (dy in -1..1) {
                    val yy = by + dy
                    if (yy < 0 || yy >= gh) continue
                    for (dx in -1..1) {
                        val xx = bx + dx
                        if (xx < 0 || xx >= gw) continue
                        val j = yy * gw + xx
                        if (on[j] && !seen[j]) {
                            seen[j] = true
                            stack[sp++] = j
                        }
                    }
                }
            }
            if (count > bestCount) {
                bestCount = count
                best = intArrayOf(minX * BLOCK, minY * BLOCK, (maxX + 1) * BLOCK, (maxY + 1) * BLOCK)
            }
        }
        return best
    }

    /**
     * Median brightness and the share of bright pixels in the frame's border.
     *
     * The border band is the outer [BORDER_FRACTION] of the short side on all
     * four sides: on a scan that band is the page's own margin, on a photograph
     * it is whatever the sheet was lying on.
     */
    private fun borderStats(g: Gray): Border {
        val sm = ImageOps.boxBlur(g, 1)
        val w = g.w
        val h = g.h
        val bx = max(1, (min(w, h) * BORDER_FRACTION).roundToInt())
        val bd = bx
        val hist = IntArray(256)
        var total = 0
        var bright = 0
        for (y in 0 until h) {
            val row = y * w
            val inRows = y < bd || y >= h - bd
            for (x in 0 until w) {
                if (!inRows && x >= bx && x < w - bx) continue
                val v = sm.data[row + x].toInt() and 0xFF
                hist[v]++
                total++
                if (v >= PAPER_PIXEL) bright++
            }
        }
        if (total == 0) return Border(0.0, 0.0)
        var acc = 0
        var median = 255.0
        val half = total / 2
        for (v in 0..255) {
            acc += hist[v]
            if (acc >= half) { median = v.toDouble(); break }
        }
        return Border(median, bright.toDouble() / total)
    }

    /**
     * Mean brightness and mean gradient of the band just outside [bbox].
     *
     * The band is 16 px wide and skips the 8 px immediately outside the bounds,
     * which are the table's own outermost rule and its blur.
     */
    private fun ring(g: Gray, bbox: IntArray): Pair<Double, Double> {
        val w = g.w
        val h = g.h
        val sm = ImageOps.boxBlur(g, 1)
        val x0 = (bbox[0] - 16).coerceIn(0, w - 1)
        val y0 = (bbox[1] - 16).coerceIn(0, h - 1)
        val x1 = (bbox[2] + 16).coerceIn(0, w - 1)
        val y1 = (bbox[3] + 16).coerceIn(0, h - 1)
        val ix0 = (bbox[0] + 8).coerceIn(0, w - 1)
        val iy0 = (bbox[1] + 8).coerceIn(0, h - 1)
        val ix1 = (bbox[2] - 8).coerceIn(0, w - 1)
        val iy1 = (bbox[3] - 8).coerceIn(0, h - 1)
        var sum = 0.0
        var grad = 0.0
        var n = 0
        for (y in y0..y1) {
            val row = y * w
            for (x in x0..x1) {
                val inside = x in ix0..ix1 && y in iy0..iy1
                if (inside) continue
                sum += sm.data[row + x].toInt() and 0xFF
                if (x in 1 until w - 1 && y in 1 until h - 1) {
                    val gx = (sm.data[row + x + 1].toInt() and 0xFF) - (sm.data[row + x - 1].toInt() and 0xFF)
                    val gy = (sm.data[row + w + x].toInt() and 0xFF) - (sm.data[row - w + x].toInt() and 0xFF)
                    grad += hypot(gx.toDouble(), gy.toDouble())
                }
                n++
            }
        }
        if (n < 200) return Pair(255.0, 0.0)
        return Pair(sum / n, grad / n)
    }

    // ----------------------------------------------------------------- quad

    /**
     * Four lines fitted to the outermost rules of each side, intersected.
     *
     * The bounds come from the density map, so the points fed to each fit are
     * rule pixels of *this* lattice — which is the whole difference between this
     * and `DocumentDetector.lineQuad`, whose "outermost gradient pixel on every
     * scanline" latches onto the picture frame behind the sheet.
     *
     * Returns null when any side has too few points or a fit that is not
     * believable; the caller then falls back to the block bounds.
     */
    private fun tiltedQuad(rules: BooleanArray, w: Int, h: Int, bbox: IntArray): DocumentDetector.Quad? {
        val bw = bbox[2] - bbox[0]
        val bh = bbox[3] - bbox[1]
        val bandX = max(4, (bw * 0.14).roundToInt())
        val bandY = max(4, (bh * 0.14).roundToInt())

        val topX = ArrayList<Float>()
        val topY = ArrayList<Float>()
        val botX = ArrayList<Float>()
        val botY = ArrayList<Float>()
        val leftX = ArrayList<Float>()
        val leftY = ArrayList<Float>()
        val rightX = ArrayList<Float>()
        val rightY = ArrayList<Float>()
        for (y in bbox[1] until bbox[3]) {
            val row = y * w
            for (x in bbox[0] until bbox[2]) {
                if (!rules[row + x]) continue
                when {
                    y <= bbox[1] + bandY -> { topX.add(x.toFloat()); topY.add(y.toFloat()) }
                    y >= bbox[3] - bandY -> { botX.add(x.toFloat()); botY.add(y.toFloat()) }
                    x <= bbox[0] + bandX -> { leftX.add(x.toFloat()); leftY.add(y.toFloat()) }
                    x >= bbox[2] - bandX -> { rightX.add(x.toFloat()); rightY.add(y.toFloat()) }
                }
            }
        }
        if (topX.size < MIN_FIT_POINTS || botX.size < MIN_FIT_POINTS) return null
        if (leftX.size < MIN_FIT_POINTS || rightX.size < MIN_FIT_POINTS) return null

        // y = c*x + d for the horizontal sides, x = a*y + b for the vertical ones
        val top = fitYOnX(topX, topY) ?: return null
        val bottom = fitYOnX(botX, botY) ?: return null
        val left = fitXOnY(leftX, leftY) ?: return null
        val right = fitXOnY(rightX, rightY) ?: return null

        fun corner(yOnX: FloatArray, xOnY: FloatArray): FloatArray? {
            val c = yOnX[0]
            val d = yOnX[1]
            val a = xOnY[0]
            val b = xOnY[1]
            val det = 1f - c * a
            if (abs(det) < 0.25f) return null
            val y = (c * b + d) / det
            return floatArrayOf(a * y + b, y)
        }

        val tl = corner(top, left) ?: return null
        val tr = corner(top, right) ?: return null
        val br = corner(bottom, right) ?: return null
        val bl = corner(bottom, left) ?: return null
        val qx = floatArrayOf(tl[0], tr[0], br[0], bl[0])
        val qy = floatArrayOf(tl[1], tr[1], br[1], bl[1])
        // A fit that leaves the lattice by more than 15 % of its own size is not
        // a refinement of those bounds, it is a different quad.
        val slackX = bw * 0.15f
        val slackY = bh * 0.15f
        for (i in 0 until 4) {
            if (qx[i] < bbox[0] - slackX || qx[i] > bbox[2] + slackX) return null
            if (qy[i] < bbox[1] - slackY || qy[i] > bbox[3] + slackY) return null
        }
        return DocumentDetector.Quad(qx, qy)
    }

    /** Least squares `y = c*x + d`; null when x hardly varies. */
    private fun fitYOnX(xs: List<Float>, ys: List<Float>): FloatArray? {
        val n = xs.size
        if (n < MIN_FIT_POINTS) return null
        var sx = 0.0
        var sy = 0.0
        var sxx = 0.0
        var sxy = 0.0
        for (i in 0 until n) {
            val x = xs[i].toDouble()
            val y = ys[i].toDouble()
            sx += x; sy += y; sxx += x * x; sxy += x * y
        }
        val den = n * sxx - sx * sx
        if (abs(den) < 1e-6) return null
        val c = (n * sxy - sx * sy) / den
        val d = (sy - c * sx) / n
        return floatArrayOf(c.toFloat(), d.toFloat())
    }

    /** Least squares `x = a*y + b`; null when y hardly varies. */
    private fun fitXOnY(xs: List<Float>, ys: List<Float>): FloatArray? = fitYOnX(ys, xs)

    private fun axisAlignedQuad(bbox: IntArray): DocumentDetector.Quad = DocumentDetector.Quad(
        floatArrayOf(bbox[0].toFloat(), bbox[2].toFloat(), bbox[2].toFloat(), bbox[0].toFloat()),
        floatArrayOf(bbox[1].toFloat(), bbox[1].toFloat(), bbox[3].toFloat(), bbox[3].toFloat())
    )

    private fun scaleTo(q: DocumentDetector.Quad, k: Float): DocumentDetector.Quad = DocumentDetector.Quad(
        FloatArray(4) { q.x[it] * k },
        FloatArray(4) { q.y[it] * k }
    )

    private fun oddAtLeast(v: Double, minV: Int): Int {
        val i = v.roundToInt().coerceAtLeast(minV)
        return if (i % 2 == 0) i + 1 else i
    }
}
