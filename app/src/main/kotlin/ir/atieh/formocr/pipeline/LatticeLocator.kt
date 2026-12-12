package ir.atieh.formocr.pipeline

import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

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
 * Measured, outer 6 % of the frame at the 1400 px working width:
 *
 * | frame | median | share ≥ 210 | verdict |
 * |---|---|---|---|
 * | 2992² photograph, form on a wooden floor | 151 | 0.01 | crop |
 * | 825×1030 capture, form on a white sofa | 238 | 0.78 | crop |
 * | the four reference scans this project ships | 240–255 | 0.65–0.90 | no crop |
 *
 * The two populations are not close, and the sofa is on the correct side of the
 * line even though it is white paper on white upholstery.
 */
object LatticeLocator {

    /**
     * Working width for the search.  Wider than [DocumentDetector]'s 420 on
     * purpose: a form's rules are 8-12 px apart in a 2400 px frame, and at 420
     * they blur into one grey band.  This runs once per capture, not per preview
     * frame.
     *
     * 1400 rather than 700, and the reason is measured on the one real
     * photograph rather than argued: at 700 the form's *outer* rules — the left
     * border and the narrow header columns — are thinner than a working pixel
     * and never enter the rule mask, so the density box stopped 37-40 px short
     * of the table's printed frame, i.e. it cut roughly 7 % of the table's width
     * and with it the form's leftmost columns.  The grid then had to fit eleven
     * columns into nine or ten, which is exactly the "columns moved" report.
     * At 1400 the same code, same thresholds, lands within 14 px of the frame.
     * Cost: one pass over 2 M pixels per capture.
     */
    const val WORK_WIDTH = 1400

    /** Half-width of the band, as a share of the box, the side slopes are read in. */
    private const val BAND_FRACTION = 0.20

    /** A tilt larger than this is a bad fit, not a rotated sheet. */
    private const val MAX_TILT_DEGREES = 12.0

    /**
     * How far the crop is grown past the density box, as a share of the frame's
     * short side.
     *
     * The box is built from 16 px blocks that are either on or off, so its edge
     * lies somewhere in the *outermost rule* of the form: the crop boundary and
     * the form's printed border are the same line, give or take one block.
     * Measured on the two real captures (`eval/corners.json`), the crop missed
     * the printed border by 1-2 px at 700 px on two of the four sides — and after
     * rectification to a 2400 px page that is 3-7 px of the form's outer rule
     * gone, which the grid then has to invent a column boundary without.
     *
     * 1.5 % of the short side is 10 px at 700 and 21 px at 1400, i.e. more than
     * one block (the quantisation) and less than the paper margin the two
     * captures actually have (23-87 px at their working widths), so it cannot
     * pull in the scene.  Cost: the table occupies ~3 % less of the rectified
     * page, which is the price of not cutting its border.
     */
    private const val CROP_PAD_FRACTION = 0.015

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
        // The tilt is fitted on the *unpadded* box: growing it first would move
        // the bands outward, and 1.5 % of the frame is enough to bring the
        // paper's own edge - the very thing this stage must not latch onto -
        // into a band that is 20 % wide.
        val fitted = tiltedBox(rules, w, h, bbox) ?: axisAlignedQuad(bbox)
        val quad = padQuad(fitted, min(w, h) * CROP_PAD_FRACTION, w, h)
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
     * The density box, rotated by the tilt of its own rules.
     *
     * The *extent* comes from the box and the *tilt* from the rules, and they
     * are deliberately not the same fit: intersecting four fitted lines was
     * measured to shrink the crop to 70-74 % of the box on both real captures,
     * because the outermost line the fit can see is an interior rule — the
     * printed border is thinner than the rule mask catches.  The box, at
     * 1400 px, is the better extent (it lands within 14 px of the real
     * photograph's printed frame), and the fitted slopes carry the rotation the
     * box cannot express.  Measured tilts on the real captures: -0.58 degrees
     * on the photograph, +0.40 on the sofa capture.
     *
     * Returns null when any side has too few points or a slope that is not
     * believable; the caller then falls back to the axis-aligned box.
     */
    private fun tiltedBox(rules: BooleanArray, w: Int, h: Int, bbox: IntArray): DocumentDetector.Quad? {
        val angles = DoubleArray(4)
        for (side in 0 until 4) {
            val slope = sideSlope(rules, w, h, bbox, side) ?: return null
            // The first two sides are horizontal (y = c*x + d) and the last two
            // vertical (x = c*y + d), so their tilt is the negation.
            angles[side] = if (side < 2) atan(slope) else -atan(slope)
        }
        val tilt = angles.sorted()[1] + angles.sorted()[2] // mean of the two middle ones
        var angle = tilt / 2.0
        if (!angle.isFinite()) return null
        if (abs(Math.toDegrees(angle)) > MAX_TILT_DEGREES) angle = 0.0

        val cx = (bbox[0] + bbox[2]) / 2.0
        val cy = (bbox[1] + bbox[3]) / 2.0
        val hw = (bbox[2] - bbox[0]) / 2.0
        val hh = (bbox[3] - bbox[1]) / 2.0
        val ca = cos(angle)
        val sa = sin(angle)
        val qx = FloatArray(4)
        val qy = FloatArray(4)
        val corners = arrayOf(
            doubleArrayOf(-hw, -hh),
            doubleArrayOf(hw, -hh),
            doubleArrayOf(hw, hh),
            doubleArrayOf(-hw, hh)
        )
        for (i in 0 until 4) {
            val dx = corners[i][0]
            val dy = corners[i][1]
            qx[i] = (cx + dx * ca - dy * sa).toFloat()
            qy[i] = (cy + dx * sa + dy * ca).toFloat()
        }
        return DocumentDetector.Quad(qx, qy)
    }

    /**
     * Slope of the *outermost* rule on each scanline of one side's band.
     *
     * Per scanline rather than over all the band's pixels: a band contains two
     * or three printed rules, and a least-squares line through all of them is a
     * line through their average, which is what pulled the crop inwards.
     */
    private fun sideSlope(
        rules: BooleanArray,
        w: Int,
        h: Int,
        bbox: IntArray,
        side: Int
    ): Double? {
        val bw = bbox[2] - bbox[0]
        val bh = bbox[3] - bbox[1]
        val bandX = max(4, (bw * BAND_FRACTION).roundToInt())
        val bandY = max(4, (bh * BAND_FRACTION).roundToInt())
        var n = 0
        var sx = 0.0
        var sy = 0.0
        var sxx = 0.0
        var sxy = 0.0
        when (side) {
            0, 1 -> {
                val y0 = if (side == 0) max(0, bbox[1]) else max(0, bbox[3] - bandY)
                val y1 = if (side == 0) min(h, bbox[1] + bandY) else min(h, bbox[3])
                for (x in max(0, bbox[0]) until min(w, bbox[2])) {
                    var hit = -1
                    if (side == 0) {
                        for (y in y0 until y1) if (rules[y * w + x]) { hit = y; break }
                    } else {
                        for (y in y1 - 1 downTo y0) if (rules[y * w + x]) { hit = y; break }
                    }
                    if (hit >= 0) { n++; sx += x; sy += hit; sxx += x.toDouble() * x; sxy += x.toDouble() * hit }
                }
            }
            else -> {
                val x0 = if (side == 2) max(0, bbox[0]) else max(0, bbox[2] - bandX)
                val x1 = if (side == 2) min(w, bbox[0] + bandX) else min(w, bbox[2])
                for (y in max(0, bbox[1]) until min(h, bbox[3])) {
                    var hit = -1
                    if (side == 2) {
                        for (x in x0 until x1) if (rules[y * w + x]) { hit = x; break }
                    } else {
                        for (x in x1 - 1 downTo x0) if (rules[y * w + x]) { hit = x; break }
                    }
                    if (hit >= 0) { n++; sx += y; sy += hit; sxx += y.toDouble() * y; sxy += y.toDouble() * hit }
                }
            }
        }
        if (n < MIN_FIT_POINTS) return null
        val den = n * sxx - sx * sx
        if (abs(den) < 1e-6) return null
        return (n * sxy - sx * sy) / den
    }

    /**
     * Grow [q] outwards by [pad] pixels on every side, clamped to the frame.
     *
     * Each corner moves along the outward normals of its own two edges, which
     * is exact for a rectangle and harmless for the near-rectangle this stage
     * produces.  A pad that would push a corner outside the frame is clamped
     * there rather than abandoned: half a pad on one side still clears the
     * printed border on that side.
     */
    private fun padQuad(q: DocumentDetector.Quad, pad: Double, w: Int, h: Int): DocumentDetector.Quad {
        if (pad <= 0.0) return q
        val nx = DoubleArray(4)
        val ny = DoubleArray(4)
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            val dx = (q.x[j] - q.x[i]).toDouble()
            val dy = (q.y[j] - q.y[i]).toDouble()
            val len = hypot(dx, dy)
            if (len < 1e-6) return q
            // TL,TR,BR,BL winds clockwise on screen, so (dy, -dx) points out.
            nx[i] = dy / len
            ny[i] = -dx / len
        }
        val rx = FloatArray(4)
        val ry = FloatArray(4)
        for (i in 0 until 4) {
            val prev = (i + 3) % 4
            rx[i] = (q.x[i] + (nx[i] + nx[prev]) * pad).toFloat().coerceIn(0f, (w - 1).toFloat())
            ry[i] = (q.y[i] + (ny[i] + ny[prev]) * pad).toFloat().coerceIn(0f, (h - 1).toFloat())
        }
        return if (ImageOps.isConvexQuad(rx, ry)) DocumentDetector.Quad(rx, ry) else q
    }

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
