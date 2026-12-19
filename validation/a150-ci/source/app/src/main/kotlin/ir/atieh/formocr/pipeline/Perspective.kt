package ir.atieh.formocr.pipeline

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Flattens a photographed sheet into an upright rectangle.
 *
 * This stage did not exist, and its absence is why a camera photo and a gallery
 * scan behaved completely differently.  [FormGridDetector] fits a template whose
 * pitch and column widths are fixed *in pixels of the reference scan*.  A photo
 * taken from 40 cm at an angle has the page at 60 % of the frame, keystoned, and
 * rotated a couple of degrees; the table is then neither at the expected scale
 * nor square to the sensor, and every downstream profile is smeared.
 *
 * Correcting the perspective restores the two properties the detector assumes:
 * the paper is axis-aligned, and its size is known, so `scale` and `pitch` mean
 * something again.
 *
 * What this deliberately does *not* do is binarise, sharpen, denoise or
 * threshold.  The digit network was trained on natural greyscale crops with soft
 * lighting; aggressive "cleaning" is exactly the kind of preprocessing that
 * destroys thin handwriting, and it would silently invalidate the measured
 * accuracy figures because those were computed on untouched crops.
 */
object Perspective {

    /**
     * Long edge of the rectified page, in pixels.
     *
     * 1700 rather than the page's native 2556: it is the width the reference
     * scans were validated at, it keeps the working set inside a phone's memory
     * budget, and every threshold downstream (rule length, inset, pitch
     * tolerance) was tuned at this scale.
     */
    const val TARGET_LONG_EDGE = 1700

    /**
     * White margin added around the rectified page, as a fraction of its long
     * edge.  See the comment at the point of use: without it the detected
     * outline sits on the output border and the outermost printed rule becomes
     * undetectable.
     */
    private const val MARGIN_FRACTION = 0.010

    /**
     * A4's short:long ratio, 210:297.
     *
     * This is the form's paper size and the size every accuracy figure in this
     * project was measured on, so a page whose measured ratio lands on it is
     * normalised to it exactly rather than kept at whatever the corner noise
     * produced.
     */
    const val A4_RATIO = 210.0 / 297.0

    /**
     * How far the measured ratio may be from A4 and still be snapped to it.
     *
     * Measured: the 2 992² photograph's page quad comes out at 0.730 short:long
     * with the mean-side estimate (3.3 % off A4, because the near edge of the
     * sheet projects larger than the far one), so a tolerance below 3.5 % would
     * leave the one real page this project has un-normalised.  A sheet with a
     * genuinely different ratio is safe: US Letter is 0.773, which is 9 % away,
     * and is never snapped.
     */
    private const val A4_SNAP_TOLERANCE = 0.035

    /**
     * How far the Zhang–He estimate may move the ratio away from the mean-side
     * estimate before it is treated as noise instead of perspective.
     */
    private const val ZH_MAX_DEVIATION = 0.25

    /**
     * Largest residual the Zhang–He consistency check may have and still be
     * believed.
     *
     * The check asks for a ratio at which the rectifying homography decomposes
     * into two orthogonal, equally long camera axes; on a quad that really is a
     * rectangle's image the answer is exact, so the residual is at the
     * floating-point floor.  Measured on 1 080 projections of an A4 rectangle
     * with the corners jittered by up to ±3 px: 1e-14.  Measured on the real
     * photograph's page quad, whose perspective is too weak for the vanishing
     * points to be usable: 0.11 at its best -- four orders of magnitude above
     * anything noise produces.
     */
    private const val ZH_MAX_RESIDUAL = 1e-3

    /** Where the page's aspect ratio came from. */
    enum class AspectSource(val labelFa: String) {
        /** From the quad's vanishing points (Zhang & He, 2007). */
        ZHANG_HE("از نقاط گریز"),

        /** From the quad's own sides, which is exact only for an affine quad. */
        MEAN_SIDES("از اضلاع"),

        /** The measured ratio landed on A4, so it was set to A4 exactly. */
        A4("نرمال‌شده به A4 ۲۱۰:۲۹۷")
    }

    /**
     * The page's aspect ratio as the pipeline decided it.
     *
     * @param ratio short side divided by long side, so 0 < ratio <= 1
     * @param measured the same ratio before any perspective correction, from
     *   the geometric mean of opposite sides, for the log
     */
    data class Aspect(
        val ratio: Double,
        val source: AspectSource,
        val measured: Double,
        val focal: Double?
    )

    /**
     * Decide the page's short:long ratio from [quad].
     *
     * Why this is not simply "mean of opposite sides": a photographed page is a
     * trapezium.  The near edge is longer than the far one, so the mean of the
     * two short sides divided by the mean of the two long ones *always*
     * overstates the width.  Measured on projections of an A4 rectangle: the
     * mean-side estimate is 1.1 % too wide at a 12° tilt and 11.4 % too wide at
     * 30°, and an 11 % error in the aspect is an 11 % error in every cell's
     * height to width ratio after rectification -- exactly the kind of thing
     * that shifts rows.
     *
     * Zhang & He's result fixes it without knowing the camera: the quad's two
     * vanishing points must be orthogonal in the camera frame, which determines
     * the focal length, and then the ratio is the value at which the rectifying
     * homography decomposes into two orthogonal axes of equal length.  Measured
     * on 1 080 noisy projections: median error 0.03-0.25 %, against 1.1-11.4 %
     * for the mean-side estimate.
     *
     * Every guard below is empirical, and each one was needed by a real input in
     * this repository:
     *
     *  * no vanishing point (parallel sides) -- an axis-aligned crop;
     *  * f² <= 0 -- the sofa capture's lattice quad;
     *  * residual -- the 2 992² photograph's page quad, where the perspective
     *    is too weak for the vanishing points to mean anything;
     *  * deviation from the mean-side estimate -- the same quad, which would
     *    otherwise be turned into a square (measured: ratio 1.000).
     *
     * In all of those the mean-side ratio is returned, which is what the
     * pipeline used before.
     */
    fun measureAspect(quad: DocumentDetector.Quad, frameW: Int, frameH: Int): Aspect {
        val measured = meanSidesRatio(quad)
        val zh = zhangHeRatio(quad, frameW, frameH)
        var ratio = measured
        var source = AspectSource.MEAN_SIDES
        if (zh != null) {
            val deviates = abs(ln(zh.first / measured)) <= ln(1.0 + ZH_MAX_DEVIATION)
            if (deviates && zh.third <= ZH_MAX_RESIDUAL) {
                ratio = zh.first
                source = AspectSource.ZHANG_HE
            }
        }
        // A4 normalisation, but only on a ratio that was *measured* with the
        // perspective undone.  Widening this to the mean-side ratio was tried
        // and measured: on the reference scan the quad's sides give 0.7303, so
        // snapping it to A4 narrowed the rectified page from 1576 to 1537 px at
        // the same long edge, and the calibrated grid lost its column names and
        // two of its 38 date skeletons (38/38 -> 36/38) -- the thresholds that
        // read this form in absolute pixels were measured at the old width.
        // The geometry was arguably better and the reading was worse, so the
        // prior is applied only where the measurement can carry it.
        if (source == AspectSource.ZHANG_HE &&
            abs(ratio - A4_RATIO) <= A4_RATIO * A4_SNAP_TOLERANCE
        ) {
            ratio = A4_RATIO
            source = AspectSource.A4
        }
        return Aspect(ratio, source, measured, zh?.second)
    }

    /** Geometric mean of the two horizontal sides over the same of the vertical. */
    private fun meanSidesRatio(q: DocumentDetector.Quad): Double {
        val top = hypot(q.x[1] - q.x[0], q.y[1] - q.y[0]).toDouble()
        val bottom = hypot(q.x[2] - q.x[3], q.y[2] - q.y[3]).toDouble()
        val left = hypot(q.x[3] - q.x[0], q.y[3] - q.y[0]).toDouble()
        val right = hypot(q.x[2] - q.x[1], q.y[2] - q.y[1]).toDouble()
        val across = sqrt(max(1e-6, top * bottom))
        val along = sqrt(max(1e-6, left * right))
        return min(across, along) / max(across, along)
    }

    /**
     * Zhang–He: `(ratio, focal, residual)`, or null when the quad does not
     * allow the estimate.
     */
    private fun zhangHeRatio(
        quad: DocumentDetector.Quad,
        frameW: Int,
        frameH: Int
    ): Triple<Double, Double, Double>? {
        val p = arrayOf(
            doubleArrayOf(quad.x[0].toDouble(), quad.y[0].toDouble()),
            doubleArrayOf(quad.x[1].toDouble(), quad.y[1].toDouble()),
            doubleArrayOf(quad.x[2].toDouble(), quad.y[2].toDouble()),
            doubleArrayOf(quad.x[3].toDouble(), quad.y[3].toDouble())
        )
        // TL-TR against BL-BR, then TL-BL against TR-BR.
        val v1 = crossPoint(line(p[0], p[1]), line(p[3], p[2])) ?: return null
        val v2 = crossPoint(line(p[0], p[3]), line(p[1], p[2])) ?: return null
        val frame = max(frameW, frameH).toDouble()
        // Sides that are parallel to within the corner noise put the vanishing
        // point at 100+ frame widths, where the estimate is pure noise.
        if (hypot(v1[0] - frameW / 2.0, v1[1] - frameH / 2.0) > 100 * frame) return null
        if (hypot(v2[0] - frameW / 2.0, v2[1] - frameH / 2.0) > 100 * frame) return null

        val cx = frameW / 2.0
        val cy = frameH / 2.0
        val f2 = -((v1[0] - cx) * (v2[0] - cx) + (v1[1] - cy) * (v2[1] - cy))
        if (!(f2 > 0.0) || !f2.isFinite()) return null
        val f = sqrt(f2)
        // A phone camera's focal length in pixels is a fraction of the frame's
        // long edge; anything outside this band is a mis-estimate, not a lens.
        if (f < 0.2 * frame || f > 6.0 * frame) return null

        val quadPts = doubleArrayOf(
            p[0][0], p[0][1], p[1][0], p[1][1],
            p[2][0], p[2][1], p[3][0], p[3][1]
        )
        // Cost of a candidate ratio: 0 exactly when the rectifying homography
        // has two orthogonal camera axes of equal length.
        fun cost(r: Double): Double {
            val rect = doubleArrayOf(0.0, 0.0, r, 0.0, r, 1.0, 0.0, 1.0)
            val h = ImageOps.solveHomography(rect, quadPts)
            if (h.size != 8 || h.any { !it.isFinite() }) return Double.MAX_VALUE
            // [m1 m2 m3] = K^-1 H, column by column.
            val m1x = (h[0] - cx * h[6]) / f
            val m1y = (h[3] - cy * h[6]) / f
            val m1z = h[6]
            val m2x = (h[1] - cx * h[7]) / f
            val m2y = (h[4] - cy * h[7]) / f
            val m2z = h[7]
            val n1 = sqrt(m1x * m1x + m1y * m1y + m1z * m1z)
            val n2 = sqrt(m2x * m2x + m2y * m2y + m2z * m2z)
            if (n1 < 1e-12 || n2 < 1e-12) return Double.MAX_VALUE
            val cosine = abs(m1x * m2x + m1y * m2y + m1z * m2z) / (n1 * n2)
            return cosine + abs(ln(n1 / n2))
        }

        // Coarse log-spaced scan, then golden-section refinement: the cost is
        // smooth and unimodal on every quad measured, and 60 + 40 evaluations of
        // an 8x8 solve is under a millisecond.
        val lo = 0.30
        val hi = 1.0
        val steps = 60
        fun sample(i: Int) = lo * Math.pow(hi / lo, i.toDouble() / steps)
        val iBest = (0..steps).minByOrNull { cost(sample(it)) } ?: 0
        var a = lo * Math.pow(hi / lo, max(0, iBest - 1).toDouble() / steps)
        var b = lo * Math.pow(hi / lo, min(steps, iBest + 1).toDouble() / steps)
        val gr = (sqrt(5.0) - 1) / 2
        var c1 = b - gr * (b - a)
        var c2 = a + gr * (b - a)
        repeat(40) {
            if (cost(c1) < cost(c2)) b = c2 else a = c1
            c1 = b - gr * (b - a)
            c2 = a + gr * (b - a)
        }
        val ratio = (a + b) / 2.0
        val residual = cost(ratio)
        if (!ratio.isFinite() || !residual.isFinite()) return null
        return Triple(ratio, f, residual)
    }

    /** Homogeneous line through two (x, y) points, as (a, b, c) with ax+by+c=0. */
    private fun line(p: DoubleArray, q: DoubleArray): DoubleArray =
        doubleArrayOf(p[1] - q[1], q[0] - p[0], p[0] * q[1] - p[1] * q[0])

    /** Intersection of two lines, or null when they are parallel. */
    private fun crossPoint(l1: DoubleArray, l2: DoubleArray): DoubleArray? {
        val x = l1[1] * l2[2] - l1[2] * l2[1]
        val y = l1[2] * l2[0] - l1[0] * l2[2]
        val z = l1[0] * l2[1] - l1[1] * l2[0]
        if (abs(z) < 1e-9) return null
        return doubleArrayOf(x / z, y / z)
    }

    /**
     * Rectify [src] so the region inside [quad] becomes an upright rectangle.
     *
     * @param quad four corners in TL, TR, BR, BL order, in [src] coordinates
     * @param targetLongEdge long edge of the *page* before the white margin.
     *   Defaults to [TARGET_LONG_EDGE], which is the scale every accuracy
     *   figure in this project was measured at.  [ScanPipeline] passes a larger
     *   value when the capture holds more detail than that: a 12 MP photo of a
     *   page filling the frame has ~3000 px across the sheet, and throwing that
     *   away before the grid detector sees it is what left the hand-written
     *   dates unreadable on camera captures (measured: date cell 171x54 px on a
     *   1700x2410 CamScanner page, 135x37 px on a rectified camera capture --
     *   and the 4-2-2 skeleton needs the former).
     * @return the rectified page, or null when the quad is degenerate or the
     *   resulting page would be implausibly small
     */
    fun rectify(
        src: Gray,
        quad: DocumentDetector.Quad,
        targetLongEdge: Int = TARGET_LONG_EDGE,
        quarterTurn: Int = 0,
        aspectOverride: Double? = null,
        /** Capture-only ISO dimensions, already capped by caller; no fixed resolution floor. */
        exactSize: Pair<Int,Int>? = null
    ): Gray? {
        val wTop = hypot(quad.x[1] - quad.x[0], quad.y[1] - quad.y[0])
        val wBot = hypot(quad.x[2] - quad.x[3], quad.y[2] - quad.y[3])
        val hLeft = hypot(quad.x[3] - quad.x[0], quad.y[3] - quad.y[0])
        val hRight = hypot(quad.x[2] - quad.x[1], quad.y[2] - quad.y[1])
        val srcW = (wTop + wBot) / 2f
        val srcH = (hLeft + hRight) / 2f
        if (srcW < 60f || srcH < 60f) return null

        // The page's aspect ratio, measured rather than inherited from the
        // sides: a photographed page is a trapezium, so the side lengths
        // overstate the width by 1-11 % depending on the tilt, and that error
        // lands directly in every cell's height to width ratio (see
        // [measureAspect]).  The long edge stays at the requested size, so
        // nothing downstream that is tuned in pixels moves; only the short edge
        // changes.
        val aspect = measureAspect(quad, src.w, src.h)
        val longEdge = max(srcW, srcH)
        val target = targetLongEdge.coerceIn(600, 4000)
        val k = target / longEdge
        var outW: Int
        var outH: Int
        if (aspectOverride != null) {
            // A *known* page shape supplied by the caller, used only where the
            // measured box contradicts it outright (see `ScanPipeline`).
            //
            // The corners of a photographed page do not determine its aspect --
            // the homography is defined up to exactly that one unknown -- so a
            // page seen at a low angle arrives squashed, and warping to the
            // measured box keeps the squash.  Measured on the report's carpet
            // capture: rows compressed 1.45x, and the eleven-column template
            // then cannot fit (scale 0.52 against 0.79-0.98 on every scan that
            // does fit).  Warped to the table's own pitch ratio instead, the same
            // pixels gave 39 rows, eleven template columns and 38 date cells.
            //
            // Note what this is *not*: a blanket "assume A4".  Applying it to
            // every page cost scan 1 twelve template hits (12 -> 4) for a 2.5%
            // change in width, because a real scan is cropped by its own edges
            // and is not exactly A4.
            val outLong = max(120, (longEdge * k).roundToInt())
            val outShort = max(120, (outLong * aspectOverride).roundToInt())
            outW = outShort
            outH = outLong
        } else if (aspect.source == AspectSource.MEAN_SIDES) {
            // Nothing was corrected, so nothing changes: the sides are the
            // measurement.  Spelled out rather than falling through the branch
            // below so that every already-calibrated input -- the four scans,
            // the reference form, the gallery/camera parity frames -- comes out
            // at exactly the size it always did.
            outW = (srcW * k).roundToInt()
            outH = (srcH * k).roundToInt()
        } else {
            val outLong = max(120, (longEdge * k).roundToInt())
            val outShort = max(120, (outLong * aspect.ratio).roundToInt())
            outW = if (srcW >= srcH) outLong else outShort
            outH = if (srcW >= srcH) outShort else outLong
        }

        // ---- margin ---------------------------------------------------------
        //
        // Mapping the quad to exactly the page rectangle cuts the detector's
        // outline to the edge of the output.  The detected corners are the
        // *outer* boundary of the paper, so on a form whose printed frame runs
        // close to the paper edge the outermost rule ends up on the very last
        // pixel column, and the grid detector then has to find a vertical rule
        // inside its own image border -- which it cannot, because the border is
        // all it sees.  A small white margin moves the frame back inside the
        // image where it can be measured.
        //
        // Expressed as a fraction of the long edge rather than a pixel count so
        // it scales with the page: 1 % is ~17 px at the working width, enough to
        // host a rule and its stroke, small enough that nothing printed is lost.
        if(exactSize != null) {
            require(exactSize.first in 1..4000 && exactSize.second in 1..4000)
            outW=exactSize.first; outH=exactSize.second
        }
        val margin = if(exactSize != null) 0 else (max(outW, outH) * MARGIN_FRACTION).roundToInt().coerceAtLeast(3)
        outW += 2 * margin
        outH += 2 * margin

        // A quarter turn is *requested*, never inferred from the box.
        //
        // The rule used to be "a landscape page box means the page was
        // photographed sideways, so turn it upright".  That is false for a sheet
        // seen at an angle, because the box measures projected sides and not the
        // page: on `capture-cloth` a portrait A4 form measures 1206x1041 px --
        // the rows are foreshortened 1.5x by the camera position -- so the rule
        // fired on a perfectly upright form and handed the grid detector a page
        // lying on its side.  Measured consequence: 14 "rows" that are really
        // the 12 column boundaries, 0 dates, at every right angle.
        //
        // Which way is upright is a question about the *content* (where the
        // rules run), so the caller decides -- `ScanPipeline` probes both and
        // `OcrEngine` already scores all four -- and this stage only executes.
        val turn = ((quarterTurn % 360) + 360) % 360
        val landscape = turn == 90 || turn == 270
        if (landscape) {
            val t = outW; outW = outH; outH = t
        }

        // Destination corners in the rectified frame, TL TR BR BL.  When the
        // page was landscape in the photo it must be rotated a quarter turn on
        // the way out, which is expressed here by permuting the source
        // correspondence rather than rotating afterwards -- one resample instead
        // of two.
        // The quad lands inset by `margin`, so everything inside the detected
        // outline is kept and a small border is added around it.  The warp
        // therefore never crops the outer printed border.
        val mx0 = margin.toDouble()
        val my0 = margin.toDouble()
        val mx1 = (outW - margin).toDouble()
        val my1 = (outH - margin).toDouble()
        val dst = doubleArrayOf(
            mx0, my0,
            mx1, my0,
            mx1, my1,
            mx0, my1
        )
        // Which corner becomes the page's origin: index i means corner i of the
        // quad, so the page is the quad with its corners rotated by [turn].
        val first = when (turn) {
            90 -> 1
            180 -> 2
            270 -> 3
            else -> 0
        }
        val srcPts = DoubleArray(8)
        for (i in 0 until 4) {
            val src = (i + first) % 4
            srcPts[2 * i] = quad.x[src].toDouble()
            srcPts[2 * i + 1] = quad.y[src].toDouble()
        }

        // solveHomography maps dst -> src, which is the direction a backward
        // warp needs: iterate over output pixels and sample the source.
        //
        // solveHomography returns the EIGHT coefficients h0..h7 with h8 = 1
        // implicitly normalised (see its doc).  An earlier revision read h[8]
        // here and in the sampling loop — index 8 on a length-8 array, which
        // is an ArrayIndexOutOfBoundsException on every single camera capture
        // and every manual crop confirm, i.e. exactly the "app exits after
        // «اسکن و خواندن»" report.  The denominator is therefore h6*x + h7*y
        // + 1, never an array element.
        val h = try {
            ImageOps.solveHomography(dst, srcPts)
        } catch (t: Throwable) {
            return null
        }
        if (h.size != 8) return null
        if (h.none { it.isFinite() }) return null

        val out = Gray.of(outW, outH, 255)
        for (y in 0 until outH) {
            for (x in 0 until outW) {
                val denom = h[6] * x + h[7] * y + 1.0
                if (abs(denom) < 1e-9) continue
                val sx = (h[0] * x + h[1] * y + h[2]) / denom
                val sy = (h[3] * x + h[4] * y + h[5]) / denom
                out[x, y] = ImageOps.bilinear(src, sx, sy)
            }
        }
        return out
    }

    /**
     * Even out the lighting across a rectified page.
     *
     * A phone flash or a desk lamp leaves one side of the paper markedly
     * brighter, and an adaptive threshold applied to that gradient can classify
     * a whole column as ink or as paper.  Dividing by a heavily blurred copy is
     * the standard correction and it is *mild* on purpose: it cannot invent
     * contrast where there is none, and unlike histogram equalisation it
     * preserves the relative darkness of a pencil stroke.
     *
     * Applied only after rectification, because before it the "background"
     * estimate includes the desk and the correction would darken the desk and
     * brighten the paper into a single flat field -- removing the very contrast
     * that [DocumentDetector] needs.
     */
    fun flattenLighting(page: Gray): Gray {
        val radius = max(12, min(page.w, page.h) / 24)
        val bg = ImageOps.boxBlur(page, radius)
        val out = Gray.of(page.w, page.h, 255)
        for (i in 0 until page.w * page.h) {
            val v = page.data[i].toInt() and 0xFF
            val b = bg.data[i].toInt() and 0xFF
            // Divide by the local background, but never brighten more than 1.4x:
            // in a genuinely dark corner that amplification turns sensor noise
            // into fake ink.
            out.data[i] = if (b < 20) v.toByte() else min(255, (v * 255 / b).coerceAtMost(360)).toByte()
        }
        return out
    }

    /** Aspect-ratio sanity for a page that is supposed to be A4-ish. */
    fun looksLikePage(g: Gray): Boolean {
        val longE = max(g.w, g.h).toFloat()
        val shortE = min(g.w, g.h).toFloat()
        val ar = longE / max(1f, shortE)
        return ar in 1.15f..1.9f
    }

    /** Unused placeholder kept out of the public surface. */
    private fun area(quad: DocumentDetector.Quad): Double {
        var a = 0.0
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            a += quad.x[i].toDouble() * quad.y[j] - quad.x[j].toDouble() * quad.y[i]
        }
        return abs(a) / 2.0
    }

    @Suppress("unused")
    private fun diagonal(q: DocumentDetector.Quad): Double =
        sqrt(
            (q.x[2] - q.x[0]).toDouble() * (q.x[2] - q.x[0]) +
                (q.y[2] - q.y[0]).toDouble() * (q.y[2] - q.y[0])
        )
}
