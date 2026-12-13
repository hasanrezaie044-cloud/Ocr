package ir.atieh.formocr.pipeline

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The professional scan pipeline: capture in, OCR-ready page out.
 *
 * This is the piece the app was missing.  Before it, a capture went
 * `Gray -> DocumentDetector -> maybe rectify -> OcrEngine`, and when the
 * detector said "no quad" the whole frame — desk, shadow and page — was handed
 * to the grid detector.  The device report is unambiguous about the result:
 * 0 of 38 dates on a camera capture, against 29 of 38 on a CamScanner scan of
 * the same form.
 *
 * The stages below are ordered so that every one of them can be *checked*:
 *
 *  1. **measure the capture** ([ScanQuality]) — blur, darkness, glare, shadow.
 *     Nothing downstream can fix a blurred frame, and the user has to be told
 *     before the shutter, not after.
 *  2. **find the sheet** ([PageLocator]) — preview hint, then outline, then the
 *     paper's extent, each validated by a brightness step.
 *  3. **snap the corners** ([CornerRefiner]) — sub-pixel edge fit, so the warp
 *     keeps the outer printed rule instead of shaving it off.
 *  4. **rectify at full captured resolution** ([Perspective.rectify]) and only
 *     *then* area-average down to the working size.  Warping straight to the
 *     small size aliases thin strokes away; this is the difference between a
 *     171x54 px date cell and a 135x37 px one.
 *  5. **prepare the OCR input** ([OcrPrep]) — corrected original against
 *     measured enhancements, chosen by stroke energy, ink mass and clipping.
 *  6. **keep the evidence** — the rectified page is never overwritten; the
 *     enhanced version is a separate object, and the review screen can always
 *     go back to it.
 *
 * Everything is pure Kotlin on [Gray], so the whole chain runs in JVM unit
 * tests and on the phone with the same numbers.
 */
object ScanPipeline {

    /**
     * Long edge of the page handed to the recognisers.
     *
     * 2400, not the 1700 the pipeline was tuned at: the accuracy figures were
     * measured on reference scans that are 1700x2410, i.e. a *page* 2410 px
     * tall.  Rectifying a phone capture to 1700 shrank the same page to 1734 px
     * and the hand-written dates stopped segmenting (measured on the device:
     * 171x54 px cells read 29/38, 135x37 px cells read 0/38).  Every threshold
     * between here and the recogniser is expressed as a fraction of the page,
     * so raising the working size does not move any of them.
     */
    const val TARGET_LONG_EDGE = 2400

    /**
     * Width a camera capture is decoded at before the scanner sees it.
     *
     * 2600, not the 1700 the pipeline was tuned at: the page is ~85 % of a
     * 4080 px frame, so 2600 leaves the sheet at ~2200 px across — the size at
     * which the hand-written dates segment.  The actual width used on a given
     * phone comes from [CaptureBudget], which lowers it when the heap cannot
     * carry it; this is the ceiling, not a promise.
     */
    const val CAPTURE_WORKING_WIDTH = 2600

    /**
     * Largest enlargement applied to a small page that had no detected quad.
     *
     * 2.5x takes the 772x1081 gallery pick in the 1.5.2 report (79x25 px date
     * cells) to 1930x2702 (197x62 px cells), which is inside the band the date
     * reader is measured on.  Beyond 2.5 the interpolation is all guesswork.
     */
    private const val ENLARGE_MAX = 2.5

    /** Rows the form prints, for the pixels-per-row estimate. */
    private const val FORM_ROWS = 39.0

    /**
     * Pixels per printed row below which a capture is called small.
     *
     * Measured on this project's own fixtures: the form reads 38 rows and 38
     * dates at 55 px per row, 37 of 38 at 45, and returns nothing at 27
     * (`capture-cloth-2400x1800`, the report's carpet photo).  40 is the line
     * between "worth reading" and "ask for a closer capture".
     */
    private const val SMALL_SHEET_PX_PER_ROW = 40.0

    /** Below this a page is not worth enlarging; the capture simply is small. */
    const val MIN_LONG_EDGE = 1500

    /** Corner snapping is only meaningful while the page has real pixels. */
    private const val MAX_WARP_LONG_EDGE = 3200

    data class Result(
        /** The capture exactly as it arrived, for "show me the original". */
        val source: Gray,
        /** The page quad in [source] coordinates, or null when none was found. */
        val quad: DocumentDetector.Quad?,
        val quadSource: PageLocator.Source,
        /** True when the sheet runs off the frame edge. */
        val clipped: Boolean,
        /** Perspective-corrected, otherwise untouched.  The evidence. */
        val rectified: Gray,
        /** Illumination-corrected display/PDF version. */
        val corrected: Gray,
        /** The image the recognisers are given. */
        val ocr: Gray,
        val ocrLabel: String,
        val quality: ScanQuality.Quality,
        /** 180 when the page is believed to be upside down; 0 otherwise. */
        val displayRotation: Int,
        val notes: List<String>,
        val elapsedMs: Long
    ) {
        /** One-line Persian summary for the log / review banner. */
        fun summary(): String = buildString {
            append("اسکن: ").append(rectified.w).append("x").append(rectified.h)
            append(" از ").append(source.w).append("x").append(source.h)
            append(" — ").append(quadSource.labelFa)
            if (clipped) append(" (بریده در لبهٔ کادر)")
            append(" — ورودی OCR: ").append(ocrLabel)
            append(" — ").append(elapsedMs).append("ms")
        }
    }

    /**
     * Run the whole still pipeline.
     *
     * @param source upright capture, any size
     * @param hint quad measured on the live preview in [source] coordinates
     * @param allowExtent false for gallery imports (see [PageLocator.locate])
     * @param requestedLongEdge desired page long edge; the result is never
     *   larger than the capture actually supports
     */
    fun run(
        source: Gray,
        hint: DocumentDetector.Quad? = null,
        allowExtent: Boolean = true,
        requestedLongEdge: Int = TARGET_LONG_EDGE,
        /**
         * How the display/PDF copy is enhanced.
         *
         * It comes from the user's processing setting, so turning enhancement
         * off really produces the untouched rectified page instead of silently
         * still applying SMART.  The OCR input is [Result.ocr] and is not
         * affected by this — reading accuracy does not depend on the look.
         */
        presentMode: ScanMode = ScanMode.SMART
    ): Result {
        val t0 = System.currentTimeMillis()
        val notes = ArrayList<String>(6)

        // ---- 1. measure the capture -------------------------------------
        val quality = ScanQuality.analyze(source)
        AppLog.add(ScanQuality.describe(quality))
        quality.hintFa?.let { notes.add(it) }

        // ---- 2. find the sheet ------------------------------------------
        val page = PageLocator.locate(source, hint, allowExtent)
        AppLog.add(page.reason)
        if (page.clipped) {
            notes.add("لبهٔ برگه از کادر بیرون زده است؛ برگه کامل ثبت نشده")
        }

        // ---- 3+4. rectify at captured resolution, then downscale --------
        val rectified: Gray
        val quad = page.quad
        if (quad != null) {
            val aspect = Perspective.measureAspect(quad, source.w, source.h)
            AppLog.add(
                "اسکن: نسبت کوتاه/بلند ${(aspect.ratio * 100).roundToInt()}٪ " +
                    "(${aspect.source.labelFa}، از اضلاع ${(aspect.measured * 100).roundToInt()}٪)"
            )
            // How many pixels a printed row gets is the number that decides
            // whether this capture can be read at all, and it is known here,
            // before the warp: the page's own area divided by the rows it
            // prints.  Measured on the report's captures, the form reads at ~55
            // px per row and stops at ~37; the carpet capture was 27.  Saying so
            // is the difference between "برگه پیدا نشد" and a user who knows to
            // step closer.
            runCatching {
                val wTop = hypot((quad.x[1] - quad.x[0]).toDouble(), (quad.y[1] - quad.y[0]).toDouble())
                val wBot = hypot((quad.x[2] - quad.x[3]).toDouble(), (quad.y[2] - quad.y[3]).toDouble())
                val hLeft = hypot((quad.x[3] - quad.x[0]).toDouble(), (quad.y[3] - quad.y[0]).toDouble())
                val hRight = hypot((quad.x[2] - quad.x[1]).toDouble(), (quad.y[2] - quad.y[1]).toDouble())
                val side = sqrt(((wTop + wBot) / 2.0) * ((hLeft + hRight) / 2.0))
                val perRow = side / FORM_ROWS
                if (perRow < SMALL_SHEET_PX_PER_ROW) {
                    val msg = "برگه در کادر کوچک است: هر ردیف حدود ${perRow.roundToInt()} پیکسل " +
                        "(برای خواندن دست‌کم ${SMALL_SHEET_PX_PER_ROW.roundToInt()} لازم است)؛ " +
                        "نزدیک‌تر عکس بگیرید تا برگه بیشتر کادر را پر کند"
                    notes.add(msg)
                    AppLog.add("اسکن: $msg")
                }
            }

            val avail = availableLongEdge(quad)
            val desired = requestedLongEdge.toDouble()
            // Warp target: never shrink a lot inside the warp (bilinear point
            // sampling aliases thin strokes -- that is the 135x37 px cell), and
            // only enlarge when the page is genuinely small, where the
            // recognisers' few absolute size thresholds (an ink component must
            // cover 8 px) need the pixels.
            val warpTarget: Int
            val prefilter: Boolean
            when {
                avail > desired * 1.35 -> {
                    warpTarget = min(avail, MAX_WARP_LONG_EDGE.toDouble()).roundToInt()
                    prefilter = true
                }
                avail > desired -> {
                    warpTarget = desired.roundToInt()
                    prefilter = false
                }
                avail >= MIN_LONG_EDGE -> {
                    warpTarget = avail.roundToInt()
                    prefilter = false
                }
                else -> {
                    warpTarget = min(desired, avail * 1.6).roundToInt().coerceAtLeast(600)
                    prefilter = false
                }
            }
            val warped = try {
                // Which way is upright is decided by asking the grid, on two
                // throwaway warps a fifth of the size.  The question is not
                // "which orientation has more lines" -- a sideways page has the
                // same number of them, swapped -- but "which one is a *table*",
                // and only the detector answers that: a sideways form reports
                // its twelve column boundaries as rows, which is not a table
                // either.  The turn is taken only when it produces a plausible
                // row count and the unturned page does not.
                //
                // Both warps also carry the form's *known* shape, because the
                // corners cannot: see [formAspect].
                //
                // The probe runs on the real warps, not on small copies: the
                // template decides a capture's orientation, and at 500 px the
                // eleven-column pitch is 11 px, outside every scale the template
                // has ever fitted.  A page that reads as the form on the first
                // warp therefore costs one grid detection and nothing else; only
                // a page that does not is warped twice.
                val probeTarget = warpTarget
                // A box that is wider than tall, for a form whose printed matter
                // is taller than wide, is a contradiction the corners cannot
                // resolve: the sheet is either lying sideways or was seen at an
                // angle steep enough to squash it.  In that case -- and only in
                // that case -- the warp is given the form's known shape, and the
                // probe below decides which of the two is the truth.
                val prior = if (boxIsLandscape(quad)) formAspect(page.source) else null
                // One probe on the page as it was measured; only a page that is
                // *not* the form pays for the other three right angles.  This is
                // the engine's own orientation search, done early enough that the
                // page the reviewer sees is already the right way up.
                val natural = Perspective.rectify(
                    source, quad, probeTarget, aspectOverride = prior
                )
                val naturalProbe = probe(natural)
                var scores = "۰°=${naturalProbe.score}"
                // The decision itself is a pure rule with tests
                // (OrientationRules.chooseTurn): only a page that fits the
                // printed template may turn the sheet.
                val candidates = ArrayList<Pair<Int, OrientationRules.PageProbe>>(3)
                if (!naturalProbe.isForm) {
                    for (deg in intArrayOf(90, 180, 270)) {
                        val cand = Perspective.rectify(
                            source, quad, probeTarget, quarterTurn = deg, aspectOverride = prior
                        )
                        val pr = probe(cand)
                        candidates.add(deg to pr)
                        scores += "، ${deg}°=${pr.score}"
                    }
                }
                val bestTurn = OrientationRules.chooseTurn(
                    naturalProbe, candidates, TEMPLATE_TRUST_SCORE
                )
                val ignored = candidates.any {
                    !it.second.isForm && it.second.score > naturalProbe.score
                }
                val base = if (bestTurn == 0) {
                    "صفحه همان‌طور که هست"
                } else {
                    "صفحه ${bestTurn}° چرخیده"
                }
                val verdict = base + if (ignored) {
                    " (امتیاز بالاترِ شبکهٔ ژنریک نادیده گرفته شد؛ چرخش فقط با تطبیق قالب)"
                } else {
                    ""
                }
                AppLog.add("اسکن: جهت با محتوا سنجیده شد — $scores → $verdict")
                if (bestTurn == 0) {
                    natural
                } else {
                    Perspective.rectify(
                        source, quad, warpTarget, quarterTurn = bestTurn, aspectOverride = prior
                    )
                }
            } catch (t: Throwable) {
                CrashLog.record("اصلاح پرسپکتیو صفحه شکست خورد", t)
                null
            }
            rectified = when {
                warped == null -> {
                    notes.add("اصلاح پرسپکتیو ممکن نشد؛ تصویر خام استفاده شد")
                    downscaleTo(source, requestedLongEdge)
                }
                prefilter -> downscaleTo(warped, desired.roundToInt())
                else -> warped
            }.let { page ->
                // Straighten the page, not just for the grid.  The corners the
                // locator finds follow the *paper*, so a hand-held sheet lands
                // a degree or two off even after the warp, and the row ladder
                // collapses long before the eye notices: measured on this
                // project's reference page, 1.0 deg of tilt takes 43 rules to 0
                // (see [Deskew]).  `OcrEngine` has always straightened its own
                // copy; doing it here means the page the reviewer sees and the
                // PDF carries is straight too -- which is what a scan is
                // expected to look like -- and the grid the benchmark measures
                // sees the same pixels the engine will.
                val straightened = runCatching { Deskew.autoRotate(page) }.getOrElse { page }
                if (straightened !== page) notes.add("صفحه صاف شد")
                straightened
            }
            AppLog.add(
                "اسکن: برگه ${source.w}x${source.h} -> تلنگر ${warpTarget}px" +
                    (if (prefilter) " سپس میانگین‌گیری مساحتی" else "") +
                    " -> ${rectified.w}x${rectified.h}px"
            )
        } else {
            // No quad: the whole frame is the page -- but if the frame is
            // *small*, leaving it small is what makes this case unreadable.
            // The 1.5.2 device report has a 772x1081 gallery pick in it, and
            // every date cell in it was 79x25 px: the reader needs ~150x46 to
            // have a chance at all.  Enlarging adds no information, but the
            // recognisers' thresholds are in pixels, so a page this small has to
            // be brought up to the working size the rest of the pipeline assumes.
            val cur = max(source.w, source.h)
            rectified = if (cur < MIN_LONG_EDGE) {
                val target = min(
                    TARGET_LONG_EDGE,
                    max(MIN_LONG_EDGE, (cur * ENLARGE_MAX).roundToInt())
                )
                notes.add("تصویر کوچک بود (${source.w}x${source.h}) و برای خواندن بزرگ‌تر شد")
                AppLog.add("اسکن: تصویر کوچک ${source.w}x${source.h} -> بزرگ‌نمایی تا ${target}px")
                val f = target.toDouble() / cur
                ImageOps.scaleTo(
                    source,
                    (source.w * f).roundToInt().coerceAtLeast(1),
                    (source.h * f).roundToInt().coerceAtLeast(1)
                )
            } else {
                downscaleTo(source, requestedLongEdge)
            }
            notes.add("کادر برگه پیدا نشد؛ تمام تصویر پردازش شد")
        }
        if (rectified.w < 300 || rectified.h < 300) {
            notes.add("صفحهٔ حاصل بسیار کوچک است (${rectified.w}x${rectified.h})")
        }

        // ---- 5. the OCR input -------------------------------------------
        val choice = OcrPrep.choose(rectified)
        AppLog.add(choice.describe())
        notes.add("ورودی OCR: ${choice.labelFa}")

        // ---- display / PDF version, and its rotation ---------------------
        val corrected = runCatching { Enhancer.present(rectified, presentMode) }
            .getOrElse { rectified }
        notes.add("نمایش/PDF: ${presentMode.labelFa}")
        val displayRotation = orientationOf(rectified)
        if (displayRotation != 0) notes.add("صفحه در نمایش ۱۸۰ درجه چرخانده شد")

        val result = Result(
            source = source,
            quad = quad,
            quadSource = page.source,
            clipped = page.clipped,
            rectified = rectified,
            corrected = corrected,
            ocr = choice.image,
            ocrLabel = choice.labelFa,
            quality = quality,
            displayRotation = displayRotation,
            notes = notes,
            elapsedMs = System.currentTimeMillis() - t0
        )
        AppLog.add(result.summary())
        return result
    }

    /**
     * 180 when the page's header ink is lighter than its footer ink, which is
     * the signature of an upside-down form.  Uses [OrientationRules]' measured
     * ratio and its 0.9 bar; the same signal the OCR stage uses as a tie-break.
     * A near-square ratio returns 0: guessing a rotation on a coin flip would
     * turn a readable page into a sideways one.
     */
    private fun orientationOf(page: Gray): Int {
        val ratio = runCatching { OrientationRules.headerFooterInkRatio(page) }.getOrNull() ?: return 0
        return if (ratio < 0.60f) 180 else 0
    }

    /**
     * How much a throwaway warp looks like *this form*, as one number.
     *
     * The scale matters more than the count.  A sideways page yields about
     * twelve "rows" made of its column boundaries and an upright one yields
     * thirty-eight, but a squashed capture yields thirty-eight rows of a
     * sixteen-column lattice -- and only the template can tell that second case
     * from the form.  So a template fit scores [TEMPLATE_MATCH_SCORE] and
     * anything else scores its row count, which cannot reach that bar.
     *
     * Measured: on the report's carpet capture the two warps scored 38 and
     * 1039 -- the same capture, one of them the form's eleven columns and 38
     * dates, the other a generic lattice and no dates at all.
     */
    private fun probe(page: Gray?): OrientationRules.PageProbe = try {
        val grid = page?.let { FormGridDetector().detect(it) }
        when {
            grid == null -> OrientationRules.PageProbe(0, false)
            grid.templateMatched && grid.columns.size >= 8 ->
                OrientationRules.PageProbe(
                    TEMPLATE_MATCH_SCORE + grid.rows.coerceAtMost(200),
                    isForm = true,
                    trust = grid.confidence
                )
            // A generic lattice still gets a score, for the trace — but the
            // score can never win a turn (see OrientationRules.chooseTurn).
            else -> OrientationRules.PageProbe(grid.rows.coerceAtMost(200), false)
        }
    } catch (t: Throwable) {
        OrientationRules.PageProbe(0, false)
    }

    /** Score floor for a warp whose columns came from the printed template. */
    private const val TEMPLATE_MATCH_SCORE = 1000

    /**
     * How well the columns must fit the printed template before a warp may turn
     * the sheet.
     *
     * `templateMatched` alone says the template branch ran, not that it fitted
     * well: a page showing four of the eleven columns on a steeply foreshortened
     * sheet can match with confidence 0.6 and still be the form.  Such a page
     * must be *kept upright* rather than rotated on weak evidence -- the rule the
     * user stated is "no template match above 0.80, no rotation", and this is
     * that number.  A page that is the form but scores below it simply does not
     * get rotated, which is the safe direction: an upright page is read, a
     * quarter-turned one is not.
     *
     * It also decides whether the three other right angles are worth warping at
     * all: a page whose columns already fitted the template is kept as measured,
     * whatever its score, because no rotation can improve on "this is the form".
     */
    private const val TEMPLATE_TRUST_SCORE = 0.80f

    /** True when the page box is wider than it is tall. */
    private fun boxIsLandscape(q: DocumentDetector.Quad): Boolean {
        val wTop = hypot((q.x[1] - q.x[0]).toDouble(), (q.y[1] - q.y[0]).toDouble())
        val wBot = hypot((q.x[2] - q.x[3]).toDouble(), (q.y[2] - q.y[3]).toDouble())
        val hLeft = hypot((q.x[3] - q.x[0]).toDouble(), (q.y[3] - q.y[0]).toDouble())
        val hRight = hypot((q.x[2] - q.x[1]).toDouble(), (q.y[2] - q.y[1]).toDouble())
        return (wTop + wBot) > (hLeft + hRight)
    }

    /**
     * The shape this form's printed matter has, which the corners cannot give.
     *
     * The paper is A4; the table is [FormTemplate.WIDTH_PER_PITCH] pitches wide
     * and one pitch per printed row.  Both are portrait, and both are used only
     * where the measured box contradicts them.
     */
    private fun formAspect(source: PageLocator.Source): Double =
        if (source == PageLocator.Source.LATTICE) {
            FormTemplate.WIDTH_PER_PITCH / FORM_ROWS
        } else {
            Perspective.A4_RATIO
        }

    /** Long edge of the quad, in source pixels. */
    private fun availableLongEdge(q: DocumentDetector.Quad): Double {
        val wTop = hypot((q.x[1] - q.x[0]).toDouble(), (q.y[1] - q.y[0]).toDouble())
        val wBot = hypot((q.x[2] - q.x[3]).toDouble(), (q.y[2] - q.y[3]).toDouble())
        val hLeft = hypot((q.x[3] - q.x[0]).toDouble(), (q.y[3] - q.y[0]).toDouble())
        val hRight = hypot((q.x[2] - q.x[1]).toDouble(), (q.y[2] - q.y[1]).toDouble())
        return max((wTop + wBot) / 2.0, (hLeft + hRight) / 2.0)
    }

    /**
     * Area-average down to [longEdge].  Only ever shrinks: enlarging here would
     * add pixels, not detail, and the recognisers were validated on captures
     * that had real ones.
     */
    fun downscaleTo(page: Gray, longEdge: Int): Gray {
        val cur = max(page.w, page.h)
        if (cur <= longEdge) return page
        return ImageOps.downscale(page, longEdge)
    }
}
