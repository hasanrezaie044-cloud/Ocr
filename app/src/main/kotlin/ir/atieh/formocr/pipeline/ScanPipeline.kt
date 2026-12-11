package ir.atieh.formocr.pipeline

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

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

    /**
     * Rows at which a warp is accepted without comparing it to the alternative.
     *
     * The form has 38 rows and a sideways page reports its twelve column
     * boundaries as rows, so anything in the twenties and up is the table as it
     * should be and needs no second opinion.
     */
    private const val UNAMBIGUOUS_ROWS = 20

    /** Long edge of the copy the orientation probe reads. */
    private const val PROBE_LONG_EDGE = 900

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
        requestedLongEdge: Int = TARGET_LONG_EDGE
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
            // Which way is upright is decided on the *content*, by measuring
            // both warps with the cheap table probe and keeping the readable
            // one.  `rectify` no longer guesses from the shape of the page box:
            // on a foreshortened capture the box of an upright page is wider
            // than tall, and the old "landscape means sideways" rule turned an
            // upright form on its side (measured: 14 rows of column boundaries,
            // 0 dates).
            //
            // The extra pass is only paid when the natural warp does not read
            // as a form: a scan that works today scores first time and is never
            // warped twice.
            val warped = try {
                // No orientation is applied to the warp itself.  A page the
                // locator only found after turning the frame (see
                // `Page.turn`) is cropped in the frame's coordinates, and the
                // rotation that leaves the crop upright is *not* the rotation
                // that made it findable: measured on `cloth-rot90`, turning by
                // `page.turn` produced a 1924x1397 page -- the form on its
                // side.  Which right angle is upright is a question about the
                // page's content, and `OcrEngine` already answers it for every
                // scan by scoring all four with the template; the page it
                // stores is its chosen one (`deskewed`), so the reviewer and
                // the PDF still see the form upright.
                val natural = Perspective.rectify(source, quad, warpTarget)
                val score = natural?.let { tableRows(it) } ?: 0
                if (score >= UNAMBIGUOUS_ROWS) {
                    natural
                } else {
                    val turned = Perspective.rectify(source, quad, warpTarget, quarterTurn = true)
                    val turnedScore = turned?.let { tableRows(it) } ?: 0
                    AppLog.add(
                        "اسکن: جهت با محتوا سنجیده شد — طبیعی=$score ردیف، " +
                            "یک‌چهارم‌دور=$turnedScore ردیف"
                    )
                    if (turned != null && turnedScore > score) turned else natural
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
        val corrected = runCatching { Enhancer.present(rectified, ScanMode.SMART) }
            .getOrElse { rectified }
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
     * How many table rows the cheap probe sees in [page], 0 when it sees none.
     *
     * The same first stage the live preview runs, on a downscaled copy: it
     * answers "do the rules here run across, or down?" without the cost of a
     * full grid fit.  Used only to choose between two warps of the same capture,
     * so a consistent, cheap signal is all it has to be.
     */
    private fun tableRows(page: Gray): Int = try {
        val small = if (max(page.w, page.h) > PROBE_LONG_EDGE) {
            ImageOps.downscale(page, PROBE_LONG_EDGE)
        } else {
            page
        }
        FormGridDetector().hint(small)?.rows ?: 0
    } catch (t: Throwable) {
        0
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
