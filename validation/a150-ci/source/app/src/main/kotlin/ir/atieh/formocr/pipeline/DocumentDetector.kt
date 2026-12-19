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
     * Set to 0.96.  The whole-frame case -- the page already fills the picture,
     * which is what gallery scans are -- is rejected in [quadsOf] by the
     * border-corner rule (three or more corners on the frame means there is no
     * background to rectify against), not by this cap.  0.96 still refuses a
     * "bright region" that is literally the sensor's full bleed while
     * accepting a close-up page that nearly fills the frame with a margin of
     * background still visible on every side.
     */
    private const val MAX_AREA_FRACTION = 0.96f

    /**
     * A four-point approximation has to be within this fraction of the perfect
     * area, otherwise it is a rectangle forced onto a non-rectangular blob.
     */
    private const val MIN_QUAD_AREA = 0.70f

    /**
     * Brightness step required across the quad boundary, as a fraction of the
     * brighter side, before stage 2 will call it a sheet.
     *
     * Measured: gallery scans (a printed block inside a page) 0.01-0.12,
     * photographs of a sheet on a desk 0.41-0.73.  Set in the middle of that
     * gap rather than at either edge.
     */
    private const val MIN_BRIGHTNESS_STEP = 0.22

    /** Share of the outline that must sit on real gradient. */
    private const val MIN_EDGE_SUPPORT = 0.55

    /**
     * The line stage is held to a lower bar, and deliberately so.
     *
     * Stage 2 hands [edgeSupport] an arbitrary closed contour found in the
     * gradient image, so a high share is needed to know the contour is really
     * the sheet's outline rather than a table's inner rectangle.  The line stage
     * does not guess: its four lines were *fitted to* edge pixels, one per side,
     * so the outline is on an edge by construction.  The support check there is
     * only a sanity guard against four lines fitted through printed text.  A
     * sheet whose border stops short of its corners (the "no closed contour"
     * case this stage exists for) can never reach 0.55: 24 % of each side has
     * nothing to measure, so 0.76 is already the ceiling and small offsets in
     * the fit bring it to about 0.5.
     */
    private const val MIN_LINE_SUPPORT = 0.45

    /** Local darkness that counts as printed ink, in grey levels. */
    private const val INK_CONTRAST = 22

    /**
     * Upside bound for a stage-2 quad.
     *
     * Deliberately looser than stage 1's [MAX_AREA_FRACTION].  That value exists
     * to stop stage 1 returning the whole frame, which it can do because "bright
     * region" and "bright frame" are the same measurement.  Stage 2 does not
     * have that failure mode: the brightness step already rejects a frame-filling
     * scan, so a page that genuinely covers 80-90 % of the picture is still a
     * page, and refusing it would send the desk into the grid detector again.
     */
    private const val MAX_AREA_FRACTION_EDGE = 0.95f

    /**
     * Floor for the Otsu threshold in [paperExtent].  Deliberately lower than
     * stage 1's 90: the split does not need to be clean, only useful, because
     * the result is a crop (a pure scale), never a perspective change.
     */
    private const val MIN_OTSU_EXTENT = 60

    /**
     * Minimum fill of a page's bounding box.  A sheet of paper is nearly
     * convex, so its bright body fills most of the box; a sliver of noise does
     * not.  Fingers and rulers crossing the page remove little (they are dark
     * against the clipping, and the morphological close re-joins the halves).
     */
    private const val MIN_BBOX_FILL = 0.55f

    /**
     * Upside bound on the bounding box's own aspect ratio.  A4 is 1.41; a
     * photographed page never exceeds ~2 at sane framing.  Beyond that the
     * "bright thing" is a blanket or a wall strip, not a form.
     */
    private const val MAX_BBOX_ASPECT = 3.2f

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
    fun find(gray: Gray): Quad? = locate(gray).quad

    /** Why the last search ended the way it did, for the event log. */
    /**
     * @param cornerConfidence how well each corner of [quad] is supported by a
     *   real edge in the frame, TL TR BR BL, 0..1.  Empty when there is no quad.
     *   The crop screen colours its handles from this and names the corner to
     *   fix, which is the difference between "adjust the four corners" and
     *   "adjust *that* corner" on a phone.
     */
    /**
     * How the quad was arrived at — the difference between a measurement and a
     * guess, and the reason the overlay is allowed to say which.
     *
     * The 2026-12-13 report (five camera screenshots) shows a green box the size
     * of the table with the sheet somewhere inside it.  That quad came from
     * [failOrExtent]: the bounding box of the bright region, which on a white
     * sheet lying on light wood is the sheet *and* the wood.  It is a legitimate
     * fallback for the grid detector -- an axis-aligned crop still contains the
     * printed rules -- but it is not the page edge, and it must never be shown
     * as one.
     */
    enum class Kind {
        /** Four edges were measured: the bright outline, a step edge, or four lines. */
        EDGE,

        /** An axis-aligned box around the bright region.  A crop, not an outline. */
        EXTENT,

        /** Nothing was found. */
        NONE
    }

    data class Result(
        val quad: Quad?,
        val reason: String,
        val cornerConfidence: List<Float> = listOf(0.5f, 0.5f, 0.5f, 0.5f),
        val kind: Kind = if (quad == null) Kind.NONE else Kind.EDGE
    )

    /**
     * Two independent searches, tried in order.
     *
     * The previous single-stage detector had exactly one idea: a bright region
     * against a darker background.  That is right for a sheet of paper lying on
     * a desk and it is the reason gallery scans work.  But it has no answer for
     * a *camera* photo in which the user filled the frame with the form -- page
     * cropped by all four edges, no background visible at all -- and in that
     * case it returned null and the whole frame, desk included, went into the
     * grid detector.  Measured on such a photo the row coverage that the grid
     * detector sees falls from 0.88 (page only) to 0.48 (page + desk) and the
     * number of horizontal rules from 55 to 9.  That is the device report
     * "فقط ۳ خط افقی ... پوشش بیشینه=۰٫۴۰" almost exactly: not a bad photo,
     * but a *page that was never cut out of it*.
     *
     * The second stage therefore looks for a closed step edge instead of a
     * brightness difference, which works when the page bleeds off the frame
     * because the desk is still visible on at least one side.  It is validated
     * by a brightness step across the boundary: outside a real sheet is a desk
     * or a table, i.e. a different surface, while outside a printed block inside
     * a scan is more of the same paper.  Measured: scans give a step of
     * 0.01-0.12, photographs 0.41-0.73, so the two are not close.
     */
    fun locate(gray: Gray): Result {
        val found = detect(gray)
        val q = found.quad ?: return found.copy(cornerConfidence = emptyList())
        return found.copy(cornerConfidence = cornerConfidence(gray, q))
    }

    /**
     * How well each corner of [q] sits on a real edge, 0..1, TL TR BR BL.
     *
     * Each corner is judged by the first fifth of the two edges that leave it.
     * A corner where both edges have gradient is a measured corner; a corner
     * where neither has any is an *extrapolated* one — the line stage fits four
     * lines and intersects them, so a corner can be a perfectly good guess with
     * no ink under it at all (a border that stops short, a finger over the
     * corner).  That distinction is what the manual-correction screen needs: it
     * highlights exactly the corners the user should move, instead of asking
     * them to re-check all four on a 6-inch screen.
     */
    fun cornerConfidence(gray: Gray, q: Quad): List<Float> {
        if (q.x.size < 4 || gray.w < 40 || gray.h < 40) return listOf(0.5f, 0.5f, 0.5f, 0.5f)
        val small = if (gray.w > WORK_WIDTH) ImageOps.resizeToWidth(gray, WORK_WIDTH) else gray
        if (small.w < 40 || small.h < 40) return listOf(0.5f, 0.5f, 0.5f, 0.5f)
        val k = small.w.toFloat() / gray.w.toFloat()
        val xs = FloatArray(4) { q.x[it] * k }
        val ys = FloatArray(4) { q.y[it] * k }
        val sm = ImageOps.boxBlur(small, 1)
        val w = small.w
        val h = small.h

        // The reference "strong edge" of this frame, measured on a coarse grid.
        var peak = 0.0
        var yy = 1
        while (yy < h - 1) {
            var xx = 1
            while (xx < w - 1) {
                val m = kotlin.math.hypot(
                    sm[xx + 1, yy].toDouble() - sm[xx - 1, yy].toDouble(),
                    sm[xx, yy + 1].toDouble() - sm[xx, yy - 1].toDouble()
                )
                if (m > peak) peak = m
                xx += 3
            }
            yy += 3
        }
        if (peak < 1.0) return listOf(0.5f, 0.5f, 0.5f, 0.5f)
        val required = max(5.0, 0.18 * peak)

        fun share(a: Int, b: Int): Double {
            val steps = 14
            var strong = 0
            var n = 0
            for (s in 0..steps) {
                // Skip the very corner itself (it is interpolated) and look at
                // the 4 %..22 % stretch of the edge.
                val t = 0.04f + 0.18f * (s / steps.toFloat())
                val px = (xs[a] + (xs[b] - xs[a]) * t).toInt()
                val py = (ys[a] + (ys[b] - ys[a]) * t).toInt()
                if (px < 1 || px >= w - 1 || py < 1 || py >= h - 1) continue
                // The strongest gradient in a 5x5 neighbourhood, not exactly at
                // the sample: a printed rule is one or two pixels wide and the
                // horizontal derivative *at its centre* is zero, while its two
                // flanks are the real edge.  Sampling the centre alone scored a
                // perfect border as 0.
                var m = 0.0
                for (oy in -2..2) {
                    for (ox in -2..2) {
                        val cx = (px + ox).coerceIn(1, w - 2)
                        val cy = (py + oy).coerceIn(1, h - 2)
                        val cand = kotlin.math.hypot(
                            sm[cx + 1, cy].toDouble() - sm[cx - 1, cy].toDouble(),
                            sm[cx, cy + 1].toDouble() - sm[cx, cy - 1].toDouble()
                        )
                        if (cand > m) m = cand
                    }
                }
                n++
                if (m >= required) strong++
            }
            return if (n == 0) 0.0 else strong.toDouble() / n
        }

        return (0 until 4).map { i ->
            val prev = (i + 3) % 4
            val next = (i + 1) % 4
            ((share(prev, i) + share(i, next)) / 2.0).toFloat().coerceIn(0f, 1f)
        }
    }

    private fun detect(gray: Gray): Result {
        if (gray.w < 80 || gray.h < 80) return Result(null, "فریم کوچک‌تر از حد")
        // Always work at a bounded width, whatever the megapixels.
        val small = ImageOps.resizeToWidth(gray, WORK_WIDTH)
        if (small.w < 60 || small.h < 60) return Result(null, "فریم کوچک‌تر از حد")

        val inv = gray.w.toFloat() / small.w.toFloat()

        // ---- stage 1: bright region on a darker background ----------------
        //
        // A global Otsu split on the working frame finds the page when it is
        // brighter than what it lies on.  Each surviving candidate must also
        // pass the same brightness-step test stage 2 applies: on a uniformly
        // lit white page on white paint the Otsu split is meaningless and the
        // step test is what refuses to rectify anything.
        val bright = brightMask(small)
        if (bright != null) {
            val candidates = quadsOf(bright, small.w, small.h, 0.10f, MAX_AREA_FRACTION)
            for (q in candidates) {
                if (hasBrightnessStep(small, q)) {
                    return Result(q.scaled(inv), "برگه: روشنایی (مرز روشنایی=${"%.2f".format(lastStep)})")
                }
            }
            // A bright region whose outline failed does not prove there is no
            // page with a visible seam elsewhere.  Fall through to stage 2;
            // the fall-through is reported through the returned reason, which
            // callers log throttled (analyser) or once (capture).
        }

        // ---- stage 2: closed step edge ------------------------------------
        val edge = edgeMask(small)
        if (edge == null) {
            // No gradient at all: the lines stage has nothing to fit either, but
            // it is asked anyway so every exit path has the same shape.
            val lined = acceptLineQuad(small)
            if (lined != null) return Result(lined.scaled(inv), "برگه: چهار خط لبه ($lastLineSupport)")
            return failOrExtent(small, inv, "برگه: نه ناحیهٔ روشن، نه لبهٔ قوی")
        }
        val candidates = quadsOf(edge, small.w, small.h, 0.10f, MAX_AREA_FRACTION_EDGE)
        if (candidates.isEmpty()) {
            // THE reported failure, and the reason this branch used to be a dead
            // end: "لبه پیدا شد ولی چهارگوشهٔ معتبر نبود" is exactly the case where
            // `quadsOf` found no closed contour to approximate, so the function
            // returned before any line-based fallback could run.  The fallback is
            // now part of this branch, not after it.
            val lined = acceptLineQuad(small)
            if (lined != null) {
                return Result(lined.scaled(inv), "برگه: چهار خط لبه بدون کانتور بسته ($lastLineSupport)")
            }
            return failOrExtent(small, inv, "برگه: لبه پیدا شد ولی نه چهارگوشهٔ معتبر بود نه چهار خط لبه")
        }
        // Try biggest first and take the first that passes both checks.  In a
        // photograph the page is usually the largest closed loop; when the desk
        // itself is bounded by something (a table edge, a shadow) the page is
        // the next candidate down, and the brightness step is what tells them
        // apart -- the table has the desk on both sides of its outline.
        val reasons = ArrayList<String>()
        for (q in candidates) {
            if (!edgeSupport(small, q, small.w, small.h)) {
                reasons.add("پشتیبانی لبه کم")
                continue
            }
            if (!hasBrightnessStep(small, q)) {
                reasons.add("بدون تفاوت روشنایی")
                continue
            }
            return Result(
                q.scaled(inv),
                "برگه: لبهٔ گام (مرز روشنایی=${"%.2f".format(lastStep)})"
            )
        }
        // ---- stage 2b: four edges without a closed outline ----------------
        //
        // This is the stage the device log was asking for: "لبه پیدا شد ولی
        // چهارگوشهٔ معتبر نبود" means the gradient picture contains the sheet's
        // edges but no closed contour traces them — a shadow eats one side, a
        // hand covers a corner, white paper sits on white paint.  Giving up
        // there and cropping to the bright blob throws away the keystone
        // correction on exactly the photos that need it most.
        val lined = acceptLineQuad(small)
        if (lined != null) {
            return Result(
                lined.scaled(inv),
                "برگه: چهار خط لبه بدون کانتور بسته ($lastLineSupport)"
            )
        }
        return failOrExtent(
            small,
            inv,
            "برگه: ${candidates.size} کاندید لبه رد شد (${reasons.joinToString("، ")})"
        )
    }

    /**
     * Stage 3: cut the paper out by its *extent* when no outline can be found.
     *
     * Stages 1 and 2 both require a closed outline, and both refuse a page
     * whose silhouette is not a quadrilateral — a ruler clamped across it, a
     * hand over the corner, a shadow eating one edge, a white sheet of cloth
     * fused with the page along a bright seam.  That is the normal failure
     * this device reports: a perfectly visible page that simply will not
     * resolve to four corners, after which the whole frame — desk, cloth,
     * shoes and all — went into the grid detector.
     *
     * The paper's body is still the biggest bright blob in the frame, and an
     * axis-aligned crop around that blob is enough for the grid detector: it
     * needs the page's printed rules, not the sheet's outline.  The crop is
     * deliberately not rotated (deskew handles the tilt) and not keystoned
     * (no four corners exist to keystone with).  A no-op crop is skipped: a
     * bbox that is the whole frame means the page fills it, which the rest of
     * the pipeline already handles.
     */
    private fun failOrExtent(small: Gray, inv: Float, reason: String): Result {
        val extent = paperExtent(small)
        return if (extent != null) {
            Result(
                extent.scaled(inv),
                "برگه: برش ناحیهٔ روشن (${reason})",
                kind = Kind.EXTENT
            )
        } else {
            Result(null, reason, kind = Kind.NONE)
        }
    }

    private fun paperExtent(g: Gray): Quad? {
        val w = g.w
        val h = g.h
        val t = ImageOps.otsu(g)
        if (t < MIN_OTSU_EXTENT) return null
        val bin = Gray.of(w, h, 0)
        for (i in bin.data.indices) {
            if ((g.data[i].toInt() and 0xFF) > t) bin.data[i] = 255.toByte()
        }
        // Re-join page regions broken by dark print, handwriting, a ruler or
        // a held hand crossing the sheet.
        val closed = ImageOps.close(bin, 9)
        val regions = Components.labelled(closed, minArea = (w * h * MIN_AREA_FRACTION).toInt())
        if (regions.isEmpty()) return null
        val r = regions.maxByOrNull { it.area } ?: return null
        val bw = (r.maxX - r.minX + 1).toFloat()
        val bh = (r.maxY - r.minY + 1).toFloat()
        if (bw < 40f || bh < 40f) return null
        val bboxArea = bw * bh
        if (r.area < bboxArea * MIN_BBOX_FILL) return null
        val aspect = maxOf(bw, bh) / minOf(bw, bh)
        if (aspect > MAX_BBOX_ASPECT) return null
        // A bbox that swallows essentially the whole frame is not a crop — it is
        // "the page fills the picture" with a sliver of background still
        // visible.  Cutting it out produces a jittering near-full-frame
        // quadrilateral (the live camera locked TL(0,0)..BR(1085,1064) on
        // successive frames), destroys nothing, and helps nothing: the page is
        // used whole.  Same answer for a bbox touching all four borders.
        if (bw * bh >= w * h * 0.80f) return null
        val touches = listOf(r.minX <= 1, r.maxX >= w - 2, r.minY <= 1, r.maxY >= h - 2).count { it }
        if (touches >= 4) return null
        return Quad(
            floatArrayOf(r.minX.toFloat(), r.maxX.toFloat(), r.maxX.toFloat(), r.minX.toFloat()),
            floatArrayOf(r.minY.toFloat(), r.minY.toFloat(), r.maxY.toFloat(), r.maxY.toFloat())
        )
    }

    /**
     * True when the brightness just outside [q] differs markedly from inside.
     *
     * This is the test that separates two situations that look identical to
     * every geometric check:
     *
     *  * a sheet of paper on a desk -- outside is a *different surface*, and
     *    it is darker;
     *  * a ruled block printed inside a scanned page -- outside is more of the
     *    same paper, at the same brightness.
     *
     * Without it, stage 2 stitches a rectangle around the printing on a gallery
     * scan and rectifies the page against its own table, which would break
     * every gallery import.  Measured on the reference set: scans give a step
     * of 0.01-0.12, photographs 0.41-0.73.  The threshold sits in the gap.
     */
    private fun hasBrightnessStep(gray: Gray, q: Quad): Boolean {
        val w = gray.w
        val h = gray.h
        // Quads arrive ordered TL,TR,BR,BL in image coordinates, i.e. clockwise
        // on screen (y grows downward), so (dy, -dx) points outwards on every
        // edge.  Sampling "outside" therefore needs no winding analysis.
        val depth = 6
        var inSum = 0.0
        var outSum = 0.0
        var inN = 0
        var outN = 0
        for (edge in 0 until 4) {
            val a = edge
            val b = (edge + 1) % 4
            val dx = (q.x[b] - q.x[a]).toDouble()
            val dy = (q.y[b] - q.y[a]).toDouble()
            val len = kotlin.math.hypot(dx, dy).coerceAtLeast(1e-6)
            val nx = (dy / len).toFloat()
            val ny = (-dx / len).toFloat()
            for (k in 0..48) {
                val t = k / 48f
                val x = q.x[a] + (q.x[b] - q.x[a]) * t
                val y = q.y[a] + (q.y[b] - q.y[a]) * t
                for (d in 1..depth) {
                    val ox = (x + nx * d).toInt()
                    val oy = (y + ny * d).toInt()
                    if (ox in 0 until w && oy in 0 until h) {
                        outSum += gray[ox, oy].toInt() and 0xFF
                        outN++
                    }
                    val ix = (x - nx * d).toInt()
                    val iy = (y - ny * d).toInt()
                    if (ix in 0 until w && iy in 0 until h) {
                        inSum += gray[ix, iy].toInt() and 0xFF
                        inN++
                    }
                }
            }
        }
        // A quad hanging off the frame has fewer samples on the outside; with
        // too few of them the comparison is noise, and a picture whose page
        // fills the frame is exactly where that happens.  No verdict means no
        // rectification, which is the safe answer.
        if (inN < 200 || outN < 200) return false
        val inner = inSum / inN
        if (inner < 1.0) return false
        val outer = outSum / outN
        val step = (inner - outer) / inner
        lastStep = step
        return step >= MIN_BRIGHTNESS_STEP
    }

    /** Last measured brightness step, for the diagnostics line. */
    @Volatile
    var lastStep: Double = 0.0
        private set

    /**
     * Mask of strong step edges, closed into loops.
     *
     * A gradient rather than a brightness threshold, because the failure this
     * exists for is a page whose *edges* are visible while its *brightness* is
     * not distinguishable from the desk under it (dim light, grey paper, a
     * shadow across both).  Both Sobel passes, then Otsu on the magnitude,
     * then a close wide enough to join a dashed edge where the pen crossed it
     * and narrow enough not to merge the table's own lines.
     */
    private fun edgeMask(g: Gray): Gray? {
        val w = g.w
        val h = g.h
        val sm = ImageOps.boxBlur(g, 1)
        val mag = DoubleArray(w * h)
        var maxMagnitude = 0.0
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val gx = (sm[x + 1, y - 1].toInt() + 2 * sm[x + 1, y].toInt() + sm[x + 1, y + 1].toInt()) -
                    (sm[x - 1, y - 1].toInt() + 2 * sm[x - 1, y].toInt() + sm[x - 1, y + 1].toInt())
                val gy = (sm[x - 1, y + 1].toInt() + 2 * sm[x, y + 1].toInt() + sm[x + 1, y + 1].toInt()) -
                    (sm[x - 1, y - 1].toInt() + 2 * sm[x, y - 1].toInt() + sm[x + 1, y - 1].toInt())
                val m = kotlin.math.hypot(gx.toDouble(), gy.toDouble())
                mag[y * w + x] = m
                if (m > maxMagnitude) maxMagnitude = m
            }
        }
        if (maxMagnitude < 30.0) return null

        // Otsu on the gradient magnitude, but never below a fixed share of the
        // peak: a nearly empty frame has a flat histogram and Otsu then splits
        // noise, producing a mask over the whole picture.
        val hist = IntArray(256)
        for (i in 0 until w * h) {
            val v = mag[i].toInt().coerceIn(0, 255)
            hist[v]++
        }
        val otsuT = ImageOps.otsuHistogram(hist, w * h)
        val threshold = max(otsuT.toDouble(), 0.12 * maxMagnitude)
        val bin = Gray.of(w, h, 0)
        for (i in 0 until w * h) {
            bin.data[i] = if (mag[i] > threshold) 255.toByte() else 0
        }
        return ImageOps.openSquare(ImageOps.close(bin, 9), 3)
    }

    /**
     * Every plausible quad in [mask], biggest first.
     *
     * Stage 1 wants only the best one; stage 2 wants them all, because the
     * largest closed edge loop in a photograph is often the table (a strong
     * inner rectangle) rather than the page, and the page is the next one down.
     * The brightness-step test is what tells them apart, so it has to be given
     * something to choose between.
     */
    /** Support measured for the last [lineQuad] result, for the log line. */
    private var lastLineSupport: String = ""

    /**
     * A quadrilateral built from four fitted edge *lines*, with no contour.
     *
     * Each side is located independently: for every scan line perpendicular to
     * it, the outermost gradient pixel on that side.  Those points are filtered
     * around their median (a hand or a shadow produces a short run of wild
     * values), fitted by least squares, and the four fits intersected.
     *
     * Why this survives what the contour stage does not:
     *
     *  * a broken border removes *some* points from a fit, while it removes the
     *    entire closed contour;
     *  * a white sheet on white paint still has gradient at its seam, but no
     *    brightness class for Otsu to split, so stage 1 cannot see it and stage 2
     *    needs a closed loop;
     *  * a shadow across one side darkens the paper without erasing the edge,
     *    and the median filter ignores the part it swallows.
     *
     * It is not used on its own authority: the caller still applies
     * [edgeSupport], so a fit through the internal table lines cannot pass as
     * the sheet unless those lines also carry gradient along the whole outline.
     * Returns null rather than guessing when any side cannot be fitted: a missing
     * side is not a licence to invent one, and the caller still has the extent
     * crop as its last resort.
     */
    private fun lineQuad(g: Gray): Quad? {
        val mask = edgeMask(g) ?: return null
        val w = g.w
        val h = g.h
        if (w < 120 || h < 120) return null
        lastLineSupport = ""

        fun on(x: Int, y: Int): Boolean =
            x in 0 until w && y in 0 until h && (mask.data[y * w + x].toInt() and 0xFF) != 0

        val leftPoints = ArrayList<FloatArray>()
        val rightPoints = ArrayList<FloatArray>()
        val topPoints = ArrayList<FloatArray>()
        val bottomPoints = ArrayList<FloatArray>()

        val yFrom = (h * 0.12f).toInt()
        val yTo = (h * 0.88f).toInt()
        val xFrom = (w * 0.12f).toInt()
        val xTo = (w * 0.88f).toInt()
        val halfW = w / 2
        for (y in yFrom until yTo) {
            var xl = -1
            var x = 0
            while (x < halfW) {
                if (on(x, y)) { xl = x; break }
                x++
            }
            if (xl >= 0) leftPoints.add(floatArrayOf(xl.toFloat(), y.toFloat()))
            var xr = -1
            x = w - 1
            while (x >= halfW) {
                if (on(x, y)) { xr = x; break }
                x--
            }
            if (xr >= 0) rightPoints.add(floatArrayOf(xr.toFloat(), y.toFloat()))
        }
        val halfH = h / 2
        for (x in xFrom until xTo) {
            var yt = -1
            var y = 0
            while (y < halfH) {
                if (on(x, y)) { yt = y; break }
                y++
            }
            if (yt >= 0) topPoints.add(floatArrayOf(x.toFloat(), yt.toFloat()))
            var yb = -1
            y = h - 1
            while (y >= halfH) {
                if (on(x, y)) { yb = y; break }
                y--
            }
            if (yb >= 0) bottomPoints.add(floatArrayOf(x.toFloat(), yb.toFloat()))
        }

        val minPoints = 24
        val lf = fitVertical(leftPoints, minPoints, w) ?: return null
        val rf = fitVertical(rightPoints, minPoints, w) ?: return null
        val tf = fitHorizontal(topPoints, minPoints, h) ?: return null
        val bf = fitHorizontal(bottomPoints, minPoints, h) ?: return null

        fun intersect(xOfY: FloatArray, yOfX: FloatArray): FloatArray? {
            // x = a·y + b   with   y = c·x + d
            val a = xOfY[0]
            val b = xOfY[1]
            val c = yOfX[0]
            val d = yOfX[1]
            val det = 1f - a * c
            if (kotlin.math.abs(det) < 0.25f) return null
            val x = (a * d + b) / det
            return floatArrayOf(x, c * x + d)
        }

        val tl = intersect(lf, tf) ?: return null
        val tr = intersect(rf, tf) ?: return null
        val br = intersect(rf, bf) ?: return null
        val bl = intersect(lf, bf) ?: return null

        val qx = floatArrayOf(tl[0], tr[0], br[0], bl[0])
        val qy = floatArrayOf(tl[1], tr[1], br[1], bl[1])
        val margin = 0.06f
        for (i in 0 until 4) {
            if (qx[i] < -margin * w || qx[i] > (1 + margin) * w) return null
            if (qy[i] < -margin * h || qy[i] > (1 + margin) * h) return null
        }
        if (!ImageOps.isConvexQuad(qx, qy, minEdge = min(w, h) * 0.15)) return null
        val share = ImageOps.quadArea(qx, qy) / (w.toDouble() * h)
        if (share < 0.18 || share > 0.999) return null
        val qw = kotlin.math.abs(qx[1] - qx[0]) + kotlin.math.abs(qx[2] - qx[3])
        val qh = kotlin.math.abs(qy[3] - qy[0]) + kotlin.math.abs(qy[2] - qy[1])
        if (qw < w * 0.25f || qh < h * 0.25f) return null

        lastLineSupport = "پهنا=${"%.0f".format(share * 100)}٪"
        return Quad(qx, qy)
    }

    /** The line-based quad, accepted only when its outline is really an edge. */
    private fun acceptLineQuad(g: Gray): Quad? {
        val q = lineQuad(g) ?: return null
        if (!edgeSupport(g, q, g.w, g.h, MIN_LINE_SUPPORT)) return null
        // A page has nothing printed *outside* it; a form's inner box has the
        // ends of the very rules that were just fitted.  That is the difference
        // between "the sheet's outline" and "the first closed-looking rectangle
        // inside the sheet", and it is what keeps a gallery scan -- paper all
        // round, rules inset -- from being cropped to its own table.
        //
        // Only asked where there is no brightness step across the outline: on a
        // photographed sheet the step decides, and a dark desk would otherwise
        // read as ink on every side.
        if (!hasBrightnessStep(g, q) && inkReachesOutside(q, g)) return null
        return q
    }

    /**
     * True when the printed ink of the frame is not contained by [q].
     *
     * "Ink" is local contrast -- a pixel at least 22 levels darker than its own
     * blurred neighbourhood -- not a global threshold.  A global one cannot
     * work: measured on a 245-paper scan with 150 rules, Otsu lands at 204 in
     * the empty middle of the histogram, and the *resized* rules that the
     * detector actually sees are only about 40 levels darker than the paper,
     * which no frame-wide cut separates from a grey desk.  Local contrast does
     * separate them, and it is the same measure the eye uses.
     *
     * The test is generous: the ink has to protrude past the fitted lines by 3 %
     * of the frame before the quad is refused, because a page's own border sits
     * exactly on those lines and a stray mark beside a real page must not veto
     * it.
     */
    private fun inkReachesOutside(q: Quad, g: Gray): Boolean {
        val bg = ImageOps.boxBlur(g, 3)
        var minX = Int.MAX_VALUE
        var minY = Int.MAX_VALUE
        var maxX = Int.MIN_VALUE
        var maxY = Int.MIN_VALUE
        var count = 0
        val w = g.w
        val h = g.h
        for (yy in 0 until h) {
            val row = yy * w
            for (xx in 0 until w) {
                val local = bg.data[row + xx].toInt() and 0xFF
                if (local - (g.data[row + xx].toInt() and 0xFF) < INK_CONTRAST) continue
                if (xx < minX) minX = xx
                if (xx > maxX) maxX = xx
                if (yy < minY) minY = yy
                if (yy > maxY) maxY = yy
                count++
            }
        }
        if (count < 30) return false
        val qMinX = q.x.minOrNull() ?: 0f
        val qMaxX = q.x.maxOrNull() ?: 0f
        val qMinY = q.y.minOrNull() ?: 0f
        val qMaxY = q.y.maxOrNull() ?: 0f
        val slack = 0.03f * max(w, h)
        val protrudes = maxOf(
            qMinX - minX, maxX - qMaxX, qMinY - minY, maxY - qMaxY
        )
        return protrudes > slack
    }

    /**
     * Least-squares fit of `x = a·y + b` (or `y = c·x + d`), robust to outliers.
     *
     * The median filter is what makes a corner covered by a finger harmless: the
     * points it produces are not noisy, they lie on a *different* line, and a
     * plain fit would be dragged onto it.  Points more than 6 % of the frame away
     * from the median are dropped first, then the residual is checked so a fit
     * that is not actually a line is refused.
     */
    private fun fitVertical(points: List<FloatArray>, minPoints: Int, w: Int): FloatArray? {
        if (points.size < minPoints) return null
        val median = medianOf(points.map { it[0] })
        val tol = max(3f, w * 0.06f)
        val kept = points.filter { kotlin.math.abs(it[0] - median) <= tol }
        if (kept.size < minPoints) return null
        val fit = leastSquares(kept, vertical = true) ?: return null
        var sum = 0.0
        for (p in kept) {
            val d = p[0] - (fit[0] * p[1] + fit[1])
            sum += d * d
        }
        val rms = kotlin.math.sqrt(sum / kept.size)
        return if (rms <= max(3.0, w * 0.02)) fit else null
    }

    private fun fitHorizontal(points: List<FloatArray>, minPoints: Int, h: Int): FloatArray? {
        if (points.size < minPoints) return null
        val median = medianOf(points.map { it[1] })
        val tol = max(3f, h * 0.06f)
        val kept = points.filter { kotlin.math.abs(it[1] - median) <= tol }
        if (kept.size < minPoints) return null
        val fit = leastSquares(kept, vertical = false) ?: return null
        var sum = 0.0
        for (p in kept) {
            val e = p[1] - (fit[0] * p[0] + fit[1])
            sum += e * e
        }
        val rms = kotlin.math.sqrt(sum / kept.size)
        return if (rms <= max(3.0, h * 0.02)) fit else null
    }

    /** Returns (slope, intercept) for the requested orientation, or null. */
    private fun leastSquares(points: List<FloatArray>, vertical: Boolean): FloatArray? {
        val n = points.size
        if (n < 2) return null
        var sx = 0.0
        var sy = 0.0
        for (p in points) {
            sx += p[0]
            sy += p[1]
        }
        val mx = sx / n
        val my = sy / n
        var num = 0.0
        var den = 0.0
        for (p in points) {
            if (vertical) {
                val dy = p[1] - my
                num += dy * (p[0] - mx)
                den += dy * dy
            } else {
                val dx = p[0] - mx
                num += dx * (p[1] - my)
                den += dx * dx
            }
        }
        if (den < 1e-6) return null
        val slope = (num / den).toFloat()
        return if (vertical) {
            floatArrayOf(slope, (mx - slope * my).toFloat())
        } else {
            floatArrayOf(slope, (my - slope * mx).toFloat())
        }
    }

    private fun medianOf(values: List<Float>): Float {
        if (values.isEmpty()) return 0f
        val sorted = values.sorted()
        return sorted[sorted.size / 2]
    }

    private fun quadsOf(mask: Gray, w: Int, h: Int, minArea: Float, maxArea: Float): List<Quad> {
        val regions = Components.labelled(mask, minArea = (w * h * minArea).toInt())
        if (regions.isEmpty()) return emptyList()
        val found = ArrayList<Pair<Int, Quad>>()
        for (r in regions.sortedByDescending { it.area }.take(6)) {
            val q = approximateQuad(r, w, h, maxArea) ?: continue
            val a = ImageOps.quadArea(q.x, q.y)
            // Three corners on the frame means the outline *is* the frame: a
            // page that bleeds off the picture on every side has no
            // background to cut against, so there is nothing to rectify.
            var cornersOnBorder = 0
            for (i in 0 until 4) {
                if (q.x[i] < 3f || q.y[i] < 3f ||
                    q.x[i] > (w - 4).toFloat() || q.y[i] > (h - 4).toFloat()
                ) cornersOnBorder++
            }
            if (cornersOnBorder >= 3) continue
            // Corner angles: a photographed sheet has four near-right angles.
            val angles = ImageOps.quadCornerAngles(q.x, q.y)
            if (angles.min() < 45.0 || angles.max() > 135.0) continue
            found.add(a.toInt() to q)
        }
        return found.sortedByDescending { it.first }.map { it.second }
    }

    /**
     * Is the quad's outline actually supported by gradient?
     *
     * A quad forced onto a thresholded blob has corners that sit on nothing; a
     * real page edge has strong gradient along its whole length.  Sampling the
     * magnitude along the four edges and counting how much of it is well above
     * the local noise is cheap and rejects the speculative quads.
     */
    private fun edgeSupport(
        g: Gray, q: Quad, w: Int, h: Int, minSupport: Double = MIN_EDGE_SUPPORT
    ): Boolean {
        val sm = ImageOps.boxBlur(g, 1)
        var sum = 0.0
        var strong = 0
        var n = 0
        var peak = 0.0
        val samples = 48
        for (edge in 0 until 4) {
            val a = edge
            val b = (edge + 1) % 4
            for (k in 0..samples) {
                val t = k / samples.toFloat()
                val x = (q.x[a] + (q.x[b] - q.x[a]) * t).toInt()
                val y = (q.y[a] + (q.y[b] - q.y[a]) * t).toInt()
                if (x !in 1 until w - 1 || y !in 1 until h - 1) continue
                val gx = sm[x + 1, y].toInt() - sm[x - 1, y].toInt()
                val gy = sm[x, y + 1].toInt() - sm[x, y - 1].toInt()
                val m = kotlin.math.hypot(gx.toDouble(), gy.toDouble())
                sum += m
                n++
                if (m > peak) peak = m
            }
        }
        if (n < 100 || peak <= 1e-6) return false
        // Re-count against the peak *of this outline*, not the frame: a faint
        // pencil edge on a pale page is still an edge.
        val mean = sum / n
        for (edge in 0 until 4) {
            val a = edge
            val b = (edge + 1) % 4
            for (k in 0..samples) {
                val t = k / samples.toFloat()
                val x = (q.x[a] + (q.x[b] - q.x[a]) * t).toInt()
                val y = (q.y[a] + (q.y[b] - q.y[a]) * t).toInt()
                if (x !in 1 until w - 1 || y !in 1 until h - 1) continue
                val gx = sm[x + 1, y].toInt() - sm[x - 1, y].toInt()
                val gy = sm[x, y + 1].toInt() - sm[x, y - 1].toInt()
                if (kotlin.math.hypot(gx.toDouble(), gy.toDouble()) > max(mean, 0.25 * peak)) strong++
            }
        }
        return strong.toDouble() / n >= minSupport
    }

    /**
     * Binary mask of "the bright class of the frame".
     *
     * A *global* Otsu split, closed with a small kernel.  The previous version
     * subtracted a local baseline, which made the paper hollow: the interior of
     * a uniformly lit sheet is locally flat, so it fell to zero and the mask
     * kept only the rim noise -- after which a real page could never validate.
     *
     * Global Otsu is only meaningful when the frame is actually bimodal (bright
     * sheet on a darker surface).  When it is not, the split is arbitrary and
     * the candidates are rejected downstream either by the quad geometry tests
     * or by the brightness-step test, and the already-cropped whole-image path
     * is the answer.  Returns null when the bright class is empty.
     */
    private fun brightMask(g: Gray): Gray? {
        val t = ImageOps.otsu(g)
        // A frame that is uniformly bright has an Otsu threshold in the noise;
        // without a floor there is no "paper class" to find.
        if (t < 90) return null
        val bin = Gray.of(g.w, g.h, 0)
        for (i in 0 until g.w * g.h) {
            bin.data[i] = if ((g.data[i].toInt() and 0xFF) > t) 255.toByte() else 0
        }
        // Close gaps left by print and handwriting, then remove specks.  Both
        // kernels are small: a large close would bridge the gap between the
        // paper and a bright object behind it.
        val closed = ImageOps.close(bin, 7)
        return ImageOps.openSquare(closed, 5)
    }

    /**
     * Simplify one region's outline to four corners.
     *
     * A hand-rolled Douglas-Peucker rather than a Hough transform: corners are
     * what a perspective warp needs, and Peucker is a dozen lines with no tuning
     * parameters beyond the tolerance, which is swept here over a few values so
     * a form with one rounded corner still resolves to four points.
     */
    private fun approximateQuad(
        r: Components.Region,
        w: Int,
        h: Int,
        maxAreaFraction: Float = MAX_AREA_FRACTION
    ): Quad? {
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
            if (quadArea > maxAreaFraction * (w.toFloat() * h.toFloat())) continue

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
