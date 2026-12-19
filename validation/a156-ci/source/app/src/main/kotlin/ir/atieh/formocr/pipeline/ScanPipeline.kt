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
    const val MAX_WARP_LONG_EDGE = 3200

    /**
     * Floors for the warp's long edge.
     *
     * The form prints 38 rows; at 2600 px the long edge that is 68 px a row, and
     * at 1500 px (the previous shrink floor) it is 39 -- under the 40 px the
     * readers need.  These two numbers are the difference between "the rows are
     * there" and "the rows are too thin to segment".
     */
    const val MIN_WARP_LONG_EDGE = 2600

    data class Result(
        /** The capture exactly as it arrived, for "show me the original". */
        val source: Gray,
        /** The page quad in [source] coordinates, or null when none was found. */
        val quad: DocumentDetector.Quad?,
        val quadSource: PageLocator.Source,
        /** True when the sheet runs off the frame edge. */
        val clipped: Boolean,
        /** Perspective-corrected, otherwise untouched.  The evidence. */
        var rectified: Gray,
        /** Illumination-corrected display/PDF version. */
        val corrected: Gray,
        /** The image the recognisers are given. */
        val ocr: Gray,
        val ocrLabel: String,
        val quality: ScanQuality.Quality,
        /** 180 when the page is believed to be upside down; 0 otherwise. */
        val displayRotation: Int,
        val notes: List<String>,
        val elapsedMs: Long,
        /** Raw captures require a successful warp; a fallback full frame is not a scan. */
        val captureRequiresReview: Boolean = false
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
        presentMode: ScanMode = ScanMode.SMART,
        /** Android callers inject native Hough/warpAffine; JVM fixtures remain native-free. */
        deskew: ((Gray) -> Gray)? = null,
        /** Still-capture-only colour decision; gallery/manual callers retain their existing geometry. */
        capturePage: PageLocator.Page? = null,
        isoCapture: Boolean = false
    ): Result {
        val t0 = System.currentTimeMillis()
        val notes = ArrayList<String>(6)

        // ---- 1. measure the capture -------------------------------------
        val quality = ScanQuality.analyze(source)
        AppLog.add(ScanQuality.describe(quality))
        quality.hintFa?.let { notes.add(it) }

        // ---- 2. find the sheet ------------------------------------------
        val page = capturePage ?: PageLocator.locate(source, hint, allowExtent)
        AppLog.add(page.reason)
        if (page.clipped) {
            notes.add("لبهٔ برگه از کادر بیرون زده است؛ برگه کامل ثبت نشده")
        }

        // ---- 3+4. rectify at captured resolution, then downscale --------
        var rectified: Gray
        var warpSucceeded = false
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
                    val msg = if(isoCapture) CaptureGuidance.message(
                        CaptureQuadValidation.area(quad)/(source.w.toDouble()*source.h),CaptureQuadValidation.ratio(quad)
                    ) + " (وضوح واقعی هر ردیف حدود ${perRow.roundToInt()} پیکسل)" else "برگه در کادر کوچک است: هر ردیف حدود ${perRow.roundToInt()} پیکسل " +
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
            // ---- warp resolution: never below the working size --------------
            //
            // The 2026-12-13 report measured the cost of shrinking here: a
            // 1950x2600 capture whose sheet covered 1725 px came out of the warp
            // at 1418x1759, i.e. 45 px per printed row, and every cell reader
            // stumbled on it.  The warp is therefore sized to the paper's own
            // resolution when that is already large enough, and *lifted* to
            // [MIN_WARP_LONG_EDGE] when the sheet was small in frame -- upsampling
            // adds no information, but the recognisers' thresholds are in pixels
            // (a cell must be 48 px tall before it is read at all), so a small
            // sheet has to be brought up to them.  Nothing is downscaled after
            // the warp any more.
            val warpTarget = min(
                MAX_WARP_LONG_EDGE.toDouble(),
                max(avail, max(desired, MIN_WARP_LONG_EDGE.toDouble()))
            ).roundToInt()
            val warped = try {
                // ---- one warp, exactly as framed --------------------------
                //
                // No orientation search here any more.  The corners -- measured
                // on the preview or placed by the user -- are the user's
                // measurement of where the sheet is, and the page is warped in
                // exactly that orientation.  The previous version warped the
                // same corners at 0/90/180/270 and kept whichever scored best,
                // which is how a page came back a quarter turn sideways with a
                // generic 11x38 lattice in the report of 2026-12-13.
                //
                // Upright-ness is decided afterwards, on the warped image, by
                // [SidewaysPage]: a page is turned only when the *turned* page
                // fits the printed template.  One warp and at most two grid
                // detections, instead of four warps and four detections.
                //
                // The warp still carries the form's known shape when the box is
                // wider than tall, because the corners cannot express that the
                // sheet may be lying sideways: see [formAspect].
                val prior = if (boxIsLandscape(quad)) formAspect(page.source) else null
                val isoSize = if(isoCapture) CaptureWarpDimensions.compute(quad) else null
                if(isoSize != null) {
                    AppLog.add("Warp output: ${isoSize.width}x${isoSize.height} (computed from edges, not forced √2; skewed=${isoSize.skewed})")
                }
                val curved = if(isoSize != null) runCatching {
                    val boundary=CurveBorder.detect(source,quad)
                    val dewarped=CurveBorder.rectify(source,boundary,isoSize.width,isoSize.height)
                    if(dewarped != null) AppLog.add("Paper edge check: curved (deviation=%.1f%%), using 8-point warp".format(java.util.Locale.US,boundary.deviation*100))
                    else AppLog.add("Paper edge check: straight or unsupported curvature, using 4-point warp")
                    dewarped
                }.onFailure { AppLog.add("Curved-edge check failed; using 4-point warp",it) }.getOrNull() else null
                val natural = curved ?: Perspective.rectify(
                    source, quad, warpTarget, aspectOverride = prior,
                    exactSize = isoSize?.let { it.width to it.height }
                )
                if (natural == null) {
                    null
                } else {
                    val choice = SidewaysPage.choose(
                        natural,
                        probe = { probe(it) },
                        minTrust = TEMPLATE_TRUST_SCORE,
                        // The frame the user composed, before the warp: the
                        // last-resort rule below only fires when a portrait
                        // composition produced a landscape page.
                        sourcePortrait = source.h > source.w
                    )
                    AppLog.add("اسکن: جهت صفحه — ${choice.reason}")
                    if (choice.turn == 0) {
                        natural
                    } else {
                        ImageOps.rotateRightAngle(natural, choice.turn)
                    }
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
                else -> { warpSucceeded = true; warped }
            }
            AppLog.add(
                "اسکن: برگه ${source.w}x${source.h} -> تلنگر ${warpTarget}px" +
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
        // Perspective follows the paper; this residual pass follows the printed table.
        // Native implementation thresholds first, estimates horizontal Hough lines,
        // then rotates the evidence. All later images and geometry share this frame.
        val straightened = deskew?.invoke(rectified)
            ?: if (quad != null) Deskew.autoRotate(rectified) else rectified
        if (straightened !== rectified) notes.add("چرخش خطوط جدول اصلاح شد")
        rectified = straightened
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
            elapsedMs = System.currentTimeMillis() - t0,
            captureRequiresReview = CaptureAcceptance.needsReview(isoCapture, warpSucceeded, page.clipped)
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
