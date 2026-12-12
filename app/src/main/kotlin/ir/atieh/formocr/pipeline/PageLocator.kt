package ir.atieh.formocr.pipeline

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Finds the sheet in a camera frame, with a fallback ladder that is honest
 * about what it could and could not measure.
 *
 * [DocumentDetector] answers "is there a quadrilateral outline of a sheet?"
 * That is the right question for a gallery scan and for a well-framed photo.
 * It is not the only question: the device report shows the exact frame where
 * the answer was "لبه پیدا شد ولی چهارگوشهٔ معتبر نبود" (8 consecutive live
 * frames, then the capture), and the pipeline then fed the desk, the shadow
 * and the page to the grid detector as one image.  The grid detector cannot
 * recover from that: measured in the same log, the ink region spans 100 % of
 * the frame width and only two horizontal rules survive.
 *
 * So this locator tries, in order:
 *
 *  1. **a hint** — the quad the live preview was already tracking when the
 *     shutter was pressed.  It was measured on a frame of the same scene a
 *     fraction of a second earlier, so it is the best starting point there is;
 *     it is still validated (brightness step + convexity) before use.
 *  2. **the outline detector** — unchanged, so gallery behaviour cannot move.
 *  3. **the paper's extent** — the largest bright blob's bounding box, accepted
 *     with looser limits than [DocumentDetector]'s internal fallback, but
 *     *only* when a real brightness step separates it from what surrounds it.
 *     A bbox crop loses the keystone correction; it keeps the printed rules,
 *     which is what the grid needs.
 *
 * Every result carries its [Source] and, for the extent path, whether the page
 * ran off the frame ([clipped]).  The review screen shows both, so a page that
 * was cut by the frame edge is never presented as a complete scan.
 */
object PageLocator {

    /** Where the returned quad came from.  Ordered by how much it is trusted. */
    /**
     * How far the sheet's printed margin is from the table's border, as a
     * fraction of the lattice's own size.
     */
    private const val LATTICE_MARGIN = 0.05f

    /** A quad grown outward, and whether the frame stopped it growing. */
    class Expanded(val quad: DocumentDetector.Quad, val clamped: Boolean)

    /**
     * Grow [q] outward by [fraction] of its own width and height.
     *
     * Each vertex moves diagonally outward from the quad's centre, which keeps
     * the shape rectangular under perspective instead of shearing it.  The
     * result is clamped to the frame and reported as clamped, because "the
     * margin did not fit" is the case that loses the header band.
     */
    fun expandQuad(
        q: DocumentDetector.Quad,
        fraction: Float,
        frameW: Int,
        frameH: Int
    ): Expanded {
        val cx = (q.x[0] + q.x[1] + q.x[2] + q.x[3]) / 4f
        val cy = (q.y[0] + q.y[1] + q.y[2] + q.y[3]) / 4f
        val fx = 1f + fraction * 2f
        var clamped = false
        val xs = FloatArray(4)
        val ys = FloatArray(4)
        for (i in 0 until 4) {
            val nx = cx + (q.x[i] - cx) * fx
            val ny = cy + (q.y[i] - cy) * fx
            val bx = nx.coerceIn(0f, frameW.toFloat())
            val by = ny.coerceIn(0f, frameH.toFloat())
            if (bx != nx || by != ny) clamped = true
            xs[i] = bx
            ys[i] = by
        }
        return Expanded(DocumentDetector.Quad(xs, ys), clamped)
    }

    enum class Source(val labelFa: String) {
        HINT("از پیش‌نمایش دوربین"),
        OUTLINE("از لبهٔ برگه"),
        EXTENT("از ناحیهٔ روشن برگه"),

        /**
         * Found by the form's own printed lattice ([LatticeLocator]).
         *
         * Ranked below the outline paths because a lattice is a *proxy* for the
         * sheet: it is the table's printed border, which sits inside the paper
         * by a margin that varies with the printer.  It is ranked above nothing,
         * which is what both real photographs otherwise produce.
         */
        LATTICE("از شبکهٔ جدول فرم"),
        NONE("برگه پیدا نشد")
    }

    data class Page(
        val quad: DocumentDetector.Quad?,
        val source: Source,
        val reason: String,
        /** True when the sheet runs off at least one edge of the frame. */
        val clipped: Boolean = false,
        /**
         * Degrees clockwise the page must be turned to be upright, or 0.
         *
         * The quad is always in the frame the caller passed in, with the same
         * corner correspondence the detector measured -- a consumer that turns
         * the page must turn it, not re-order the quad.  When nothing
         * is found there, the ladder is retried on the frame turned by 90 and
         * 270 degrees -- a form lying sideways produces vertical printed rules,
         * and every rung of this ladder looks for horizontal ones.  [turn] is
         * the rotation that made the page findable, which is also the rotation
         * that makes the rectified page upright.
         */
        val turn: Int = 0
    )

    /**
     * Locate the sheet.
     *
     * @param gray the upright capture
     * @param hint a quad measured on the preview, in [gray]'s coordinates
     * @param allowExtent whether the extent fallback may run.  Both entries
     *   pass true: a photo of a sheet on a desk picked from the gallery is the
     *   same photograph the camera would have taken, and refusing to crop it
     *   sent the desk, the shadow and the page to the grid detector as one
     *   image — the reported "14 columns, 0 matched rules, 287 cells" import.
     *   The fallback is still allowed to *refuse* (it does when the bright blob
     *   is the whole frame, fills less than 45 % of its own box, or has no
     *   brightness step), so a flat scan is still not cropped to itself.
     * @param allowLattice whether the [LatticeLocator] stage may run.  It is the
     *   expensive one (a 700 px pass with two morphological openings and a
     *   block-density map), and it is the only stage that can produce a crop
     *   from either of the two real photographs this project has — so the
     *   capture and gallery paths leave it on and only a per-frame caller would
     *   switch it off.
     */
    fun locate(
        gray: Gray,
        hint: DocumentDetector.Quad? = null,
        allowExtent: Boolean = true,
        allowLattice: Boolean = true
    ): Page {
        val erect = locateErect(gray, hint, allowExtent, allowLattice)
        if (erect.quad != null) return erect
        // Nothing on the frame as it was handed over.  A quarter turn is the
        // one transformation this project has measured to matter: the capture
        // that «برگه پیدا نشد» on 2026-12-11 was located by this ladder at
        // table coverage 0.999 until it was turned 90 degrees, and then every
        // rung failed on it (`eval/corners.json`: `capture-cloth-2400x1800`
        // LATTICE, `cloth-rot90` NONE, same pixels).  The cost is two extra
        // ladder runs and it is only paid by a frame that already failed.
        for (deg in intArrayOf(90, 270)) {
            val turned = ImageOps.rotateRightAngle(gray, deg)
            val p = locateErect(turned, null, allowExtent, allowLattice)
            if (p.quad != null) {
                AppLog.add(
                    "برگه: در فریم داده‌شده پیدا نشد؛ با چرخش ${deg}° پیدا شد " +
                        "(${p.source.labelFa}) — صفحه باید ${deg}° چرخانده شود"
                )
                return Page(
                    unRotateQuad(p.quad, gray.w, gray.h, deg),
                    p.source,
                    p.reason + " — با چرخش ${deg}°",
                    p.clipped,
                    turn = deg
                )
            }
            AppLog.add("برگه: چرخش ${deg}° هم پیدا نشد — ${p.reason}")
        }
        return erect
    }

    /**
     * Map a quad found in the frame rotated [deg] clockwise back to the frame
     * the caller handed over.
     *
     * `ImageOps.rotateRightAngle`'s forward maps are (x, y) → (h-1-y, x) at 90°
     * and (x, y) → (y, w-1-x) at 270°, with `w`, `h` the *source* dimensions;
     * these are their inverses, so the returned quad is always in the caller's
     * coordinates and no consumer has to know a rotation happened.
     */
    private fun unRotateQuad(
        q: DocumentDetector.Quad?,
        srcW: Int,
        srcH: Int,
        deg: Int
    ): DocumentDetector.Quad? {
        if (q == null) return null
        val x = FloatArray(4)
        val y = FloatArray(4)
        for (i in 0 until 4) {
            if (deg == 90) {
                x[i] = q.y[i]
                y[i] = (srcH - 1) - q.x[i]
            } else {
                x[i] = (srcW - 1) - q.y[i]
                y[i] = q.x[i]
            }
        }
        // The vertex correspondence is left exactly as the rotation left it:
        // `Perspective.rectify` maps quad[0] to the page's origin, so shifting
        // the starting vertex here would silently rotate the rectified page by
        // another right angle on top of [Page.turn].  The cyclic order of the
        // four corners is unchanged by the mapping, so the crop is the same
        // quad the detector measured.
        return DocumentDetector.Quad(x, y)
    }

    private fun locateErect(
        gray: Gray,
        hint: DocumentDetector.Quad?,
        allowExtent: Boolean,
        allowLattice: Boolean
    ): Page {
        // ---- 1. preview hint -------------------------------------------
        if (hint != null && isPlausible(gray, hint)) {
            val refined = runCatching { CornerRefiner.refine(gray, hint) }.getOrDefault(hint)
            if (ImageOps.isConvexQuad(refined.x, refined.y)) {
                return Page(
                    refined, Source.HINT,
                    "برگه: از پیش‌نمایش دوربین (جابه‌جایی اصلاح " +
                        "${"%.1f".format(CornerRefiner.maxDisplacement(hint, refined))}px)"
                )
            }
        }

        // ---- 2. the outline detector ------------------------------------
        val result = DocumentDetector.locate(gray)
        val quad = result.quad
        if (quad != null) {
            val refined = runCatching { CornerRefiner.refine(gray, quad) }.getOrDefault(quad)
            val out = if (ImageOps.isConvexQuad(refined.x, refined.y)) refined else quad
            return Page(
                out, Source.OUTLINE,
                result.reason + "؛ گوشه‌ها با گرادیان لبه تنظیم شدند " +
                    "(${"%.1f".format(CornerRefiner.maxDisplacement(quad, out))}px)"
            )
        }

        // ---- 3. the paper's extent ---------------------------------------
        val extent = if (allowExtent) extentQuad(gray) else null
        if (extent != null) {
            return Page(
                extent.quad, Source.EXTENT,
                "برگه: ناحیهٔ روشن (${result.reason})" +
                    (if (extent.clipped) " — لبهٔ برگه از کادر بیرون زده" else "")
            )
        }

        // ---- 4. the form's lattice ----------------------------------------
        //
        // The last resort, and the only one left on the two real photographs
        // this project has: a white sheet on a white sofa (brightness step
        // +0.027, across the sheet's own outline) and a sheet on a wooden floor
        // whose edge map has no region of 12 % of the frame.  Both do have the
        // form's printed lattice, so both can still be cropped.  It runs after
        // the extent path on purpose: the extent path is a measured brightness
        // crop with its own guards, and this one only ever *adds* a result where
        // there was none.
        if (allowLattice) {
            // A thrown exception here used to disappear into runCatching{}.getOrNull()
            // and look exactly like "this frame has no lattice", so a crash in the
            // density map was indistinguishable, in every log a user can send, from
            // a scene the stage was never designed for.  Behaviour is unchanged --
            // a failure still means "carry on down the ladder" -- but it is now a
            // line in the diagnostics.
            val lattice = try {
                LatticeLocator.locate(gray)
            } catch (t: Throwable) {
                AppLog.add("شبکهٔ جدول: استثنا در جست‌وجو", t)
                null
            }
            if (lattice == null) {
                // Say so.  "No crop" from this stage and "this stage never ran"
                // looked the same in the log, and the ladder's last rung is the
                // one a «برگه پیدا نشد» report is really asking about.
                AppLog.add("شبکهٔ جدول: پیدا نشد")
            }
            if (lattice != null) {
                // The lattice is the table's *printed border*, not the sheet.
                // Returning it unchanged makes the table the whole page, so the
                // sheet's margins, the header band above the table's top rule
                // and the outermost columns fall outside the crop.  Measured on
                // the user's own export of that path: **37 rows instead of 38,
                // 11 columns instead of 13, every date empty** — one header band
                // lost above and two columns clipped at the sides.
                //
                // The margin below is the sheet's printed margin, measured from
                // this form: the table's border sits about 5 % of the paper's
                // width and height inside the paper edge.  It is applied only
                // when the frame allows it; when the lattice already touches the
                // frame, the expansion is clamped and the log says so, because a
                // clamped crop is exactly the case that loses a band.
                val expanded = expandQuad(lattice.quad, LATTICE_MARGIN, gray.w, gray.h)
                val clamped = expanded.clamped
                AppLog.add(
                    "برگه: شبکهٔ جدول با حاشیهٔ ${(LATTICE_MARGIN * 100).toInt()}٪ گسترده شد" +
                        (if (clamped) " (به لبهٔ کادر محدود شد)" else "") +
                        " — بدون این حاشیه، باند سرستون و ستون‌های کناری از برش بیرون می‌افتند"
                )
                return Page(
                    expanded.quad, Source.LATTICE,
                    "برگه: شبکهٔ جدول (${lattice.rules} پیکسل خط، " +
                        "روشنایی کادر ${lattice.borderMedian.roundToInt()}) — " +
                        "کاغذ پیدا نشد، جدول لنگر شد" +
                        (if (clamped) " و به لبهٔ کادر چسبیده" else "")
                )
            }
        }
        return Page(null, Source.NONE, result.reason)
    }

    /**
     * Sanity check for a hint or a detected outline: it must be a convex quad
     * of a plausible size whose outside really is darker than its inside.  The
     * brightness check is what stops a preview lock on the *table* (which the
     * analyser also outlines) from being used as the page.
     */
    fun isPlausible(gray: Gray, q: DocumentDetector.Quad): Boolean {
        val area = ImageOps.quadArea(q.x, q.y)
        val frame = gray.w.toDouble() * gray.h
        if (area < frame * 0.08 || area > frame * 1.02) return false
        if (!ImageOps.isConvexQuad(q.x, q.y, minEdge = max(24.0, gray.w * 0.10))) return false
        val step = brightnessStep(gray, q)
        // A hint that covers essentially the whole frame has no outside to
        // compare with; accept it, because it is then the frame itself.
        if (step == null) return area >= frame * 0.90
        return step >= 0.06
    }

    /**
     * Mean luminance inside the quad minus outside, relative to the inside
     * level.  Null when there is not enough of either to compare.
     */
    private fun brightnessStep(gray: Gray, q: DocumentDetector.Quad): Double? {
        var inSum = 0.0
        var inN = 0
        var outSum = 0.0
        var outN = 0
        for (e in 0 until 4) {
            val a = e
            val b = (e + 1) % 4
            val dx = (q.x[b] - q.x[a]).toDouble()
            val dy = (q.y[b] - q.y[a]).toDouble()
            val len = hypot(dx, dy).coerceAtLeast(1e-6)
            val nx = (dy / len).toFloat()
            val ny = (-dx / len).toFloat()
            var k = 0
            while (k <= 24) {
                val t = k / 24f
                val x = q.x[a] + (q.x[b] - q.x[a]) * t
                val y = q.y[a] + (q.y[b] - q.y[a]) * t
                for (d in 3..7) {
                    val ix = (x - nx * d).toInt()
                    val iy = (y - ny * d).toInt()
                    if (ix in 0 until gray.w && iy in 0 until gray.h) {
                        inSum += gray[ix, iy]
                        inN++
                    }
                    val ox = (x + nx * d).toInt()
                    val oy = (y + ny * d).toInt()
                    if (ox in 0 until gray.w && oy in 0 until gray.h) {
                        outSum += gray[ox, oy]
                        outN++
                    }
                }
                k++
            }
        }
        if (inN < 160 || outN < 160) return null
        val inner = inSum / inN
        if (inner < 1.0) return null
        return (inner - outSum / outN) / inner
    }

    private class Extent(val quad: DocumentDetector.Quad, val clipped: Boolean)

    /**
     * The largest bright blob's bounding box, with the checks that make it
     * safe.  Deliberately more permissive than [DocumentDetector]'s fallback
     * on size (that one refuses anything above 80 % of the frame, which is
     * precisely the close-up case that fails on device) and stricter on
     * evidence (a brightness step must exist).
     */
    private fun extentQuad(gray: Gray): Extent? {
        // Every early return below used to be silent, which made this the one
        // rung of the ladder whose failure a device log could not explain: "the
        // bright area had no 10 % region", "the blob was a thin L", "there was
        // no brightness step" and "this path never ran" all looked identical
        // from outside.  Each rejection now names the measured value that
        // caused it, so the next «برگه پیدا نشد» report says which rung fell and
        // how far from the threshold it was.  Behaviour is unchanged.
        fun no(why: String): Extent? {
            AppLog.add("ناحیهٔ روشن: $why")
            return null
        }
        if (gray.w < 120 || gray.h < 120) return no("فریم ${gray.w}x${gray.h} کوچک‌تر از ۱۲۰ پیکسل است")
        val small = ImageOps.resizeToWidth(gray, 600)
        val w = small.w
        val h = small.h
        val t = ImageOps.otsu(small)
        val bin = Gray.of(w, h, 0)
        for (i in bin.data.indices) {
            if ((small.data[i].toInt() and 0xFF) > t) bin.data[i] = 255.toByte()
        }
        // Join a page broken by print, a hand or a shadow line -- but with a
        // smaller kernel than the outline stage, so two pages side by side do
        // not fuse into one.
        val closed = ImageOps.close(bin, 7)
        val regions = Components.labelled(closed, minArea = (w * h * 0.10).toInt())
        if (regions.isEmpty()) return no("هیچ ناحیهٔ روشنی بزرگ‌تر از ۱۰٪ کادر نبود (آستانهٔ اوتسو=$t)")
        val r = regions.maxByOrNull { it.area } ?: return no("ناحیهٔ روشن یافت شد ولی اندازه‌گیری نشد")
        val bw = (r.maxX - r.minX + 1).toFloat()
        val bh = (r.maxY - r.minY + 1).toFloat()
        if (bw < w * 0.25f || bh < h * 0.25f) {
            return no("ناحیهٔ روشن ${bw.toInt()}x${bh.toInt()} کوچک‌تر از ۲۵٪ کادر است")
        }
        val bboxArea = bw * bh
        // A blob that is a thin L or a scatter of bright spots is not paper.
        if (r.area < bboxArea * 0.45f) {
            return no("پرشدگی ناحیهٔ روشن ${"%.2f".format(r.area / bboxArea)} کمتر از ۰٫۴۵ است")
        }
        val touchesL = r.minX <= 1
        val touchesR = r.maxX >= w - 2
        val touchesT = r.minY <= 1
        val touchesB = r.maxY >= h - 2
        val touches = listOf(touchesL, touchesR, touchesT, touchesB).count { it }
        if (touches >= 4) return no("ناحیهٔ روشن تمام کادر را گرفته — کادری برای برش نمانده")
        if (bboxArea >= w * h * 0.985f) return no("جعبهٔ ناحیهٔ روشن ۹۸٫۵٪ کادر یا بیشتر است — برشی نمی‌ماند")

        val k = gray.w.toFloat() / w
        val quad = DocumentDetector.Quad(
            floatArrayOf(r.minX * k, r.maxX * k, r.maxX * k, r.minX * k),
            floatArrayOf(r.minY * k, r.minY * k, r.maxY * k, r.maxY * k)
        )
        // Evidence: the strip inside the bbox must be brighter than the strip
        // outside it, otherwise this is a lighting gradient, not a sheet.
        val step = brightnessStep(gray, quad)
        if (step == null) return no("اختلاف روشنایی داخل و بیرون ناحیه اندازه‌گیری نشد")
        if (step < 0.10) {
            return no(
                "اختلاف روشنایی داخل/بیرون ناحیه ${"%.3f".format(step)} کمتر از ۰٫۱۰ است" +
                    " — سایه یا گرادیان است، نه لبهٔ کاغذ"
            )
        }
        return Extent(quad, clipped = touches >= 1)
    }

    /** Was a quad produced by a path that can carry corner geometry? */
    fun carriesCorners(source: Source): Boolean =
        source == Source.HINT || source == Source.OUTLINE || source == Source.LATTICE
}
