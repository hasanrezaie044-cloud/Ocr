package ir.atieh.formocr.pipeline

import ir.atieh.formocr.pipeline.training.TrialTextReader

import android.content.Context
import java.io.File
import kotlin.math.abs
import ir.atieh.formocr.pipeline.layout.LayoutScorer

/**
 * End-to-end pipeline: photograph -> [FormDocument].
 *
 * Stages, in the order they run:
 *
 *  1. decode and EXIF-normalise the picture (done by the caller, which hands in
 *     an already-upright [Gray]);
 *  2. deskew the page by the printed table's own rotation;
 *  3. detect the table grid ([FormGridDetector]);
 *  4. cut every cell through the printed rules ([CellExtractor]);
 *  5. read numeric cells with the digit network and text cells with Tesseract;
 *  6. normalise and type each value ([FieldParser]);
 *  7. attach confidences and flag anything uncertain for human review.
 *
 * Stage 7 is the point of the whole design: the document that comes out is
 * *auditable*.  Every field keeps its raw text, its normalised value, and a
 * confidence, so the review screen can show exactly what the machine read and
 * the user can correct it without the correction being confused with OCR.
 */
class OcrEngine(context: Context) {

    private val recognizer = DigitRecognizer(context)
    private val numericReader = NumericReader(recognizer)
    private val tessdataDir: String? = installTraineddata(context)
    private val textEngine: TextEngine? = tessdataDir?.let { TextEngine.open(it, "fas") }
    private val singleCharEngine: TextEngine? = tessdataDir?.let { TextEngine.openSingleChar(it, "fas") }
    /**
     * A text model the user trained and promoted, or null.
     *
     * When one exists it *replaces* PaddleOCR rather than running beside it: two
     * recognition graphs resident at once is ~10 MB of weights and twice the
     * pressure on a mid-range phone, for no gain — the user model was promoted
     * precisely because it measured better on this form.
     */
    private val appContext: Context = context.applicationContext

    /** Readers replaced by [reloadTextReader]; closed when the engine is. */
    private val retired = ArrayList<AutoCloseable>()

    @Volatile
    private var userText: TrialTextReader? =
        runCatching { TrialTextReader.open(appContext) }.getOrNull()

    @Volatile
    private var paddleText: PaddleTextRecognizer? =
        if (userText == null) PaddleTextRecognizer(appContext) else null

    @Volatile
    private var lineReader: LineReader? = userText ?: paddleText

    @Volatile
    private var textReader = TextReader(textEngine, lineReader)

    /** `yyyy/mm/dd` as the exporters write it. */
    private val DATE_SHAPE = Regex("""\d{4}/\d{2}/\d{2}""")
    private val dateReader = DateReader(textEngine, recognizer, singleCharEngine)

    init {
        // Recorded once, at construction: these are the two failures that make
        // the app look "broken" with no message at all, so the diagnostics
        // screen must be able to show the real reason instead of a blank.
        if (recognizer.available) {
            AppLog.add("مدل ارقام بارگذاری شد")
        } else {
            AppLog.add("مدل ارقام بارگذاری نشد: ${recognizer.error ?: "?"}")
        }
        val readerLabel = activeTextLabel()
        if (readerLabel != null) {
            AppLog.add("مدل متن آماده شد: $readerLabel")
        } else {
            AppLog.add("مدل متن آماده نشد: ${paddleText?.error ?: userText?.error ?: "?"}")
        }
        if (textEngine != null) {
            AppLog.add("موتور کمکی Tesseract آماده شد")
        } else {
            AppLog.add("موتور متن آماده نشد: ${TextEngine.error ?: "?"}")
        }
        if (singleCharEngine != null) {
            AppLog.add("موتور تکی‌ارقام برای تاریخ‌ها آماده شد")
        } else {
            AppLog.add("موتور تکی‌ارقام آماده نشد: ${TextEngine.singleCharError ?: "?"}")
        }
    }

    /**
     * Reads one arbitrary region, for the training centre.
     *
     * The training centre shows the user a crop, asks the engine what it thinks,
     * and lets them correct it.  That "engine reading" must be the *same* engine
     * the pipeline uses, or the samples would be collected against a different
     * reader than the one being trained — which is exactly how a dataset ends up
     * measuring nothing.
     *
     * Returns the reading and which reader produced it, so the sample can record
     * its provenance.
     */
    fun readRegion(
        region: Gray,
        category: ir.atieh.formocr.pipeline.training.SampleCategory
    ): RegionReading {
        val t0 = System.currentTimeMillis()
        return try {
            when (category) {
                ir.atieh.formocr.pipeline.training.SampleCategory.DATE -> {
                    val r = dateReader.read(region, TableColumn.of(Column.DATE), 0)
                    RegionReading(r.value?.normalized, "date-skeleton")
                }
                ir.atieh.formocr.pipeline.training.SampleCategory.DIGITS,
                ir.atieh.formocr.pipeline.training.SampleCategory.AMOUNT,
                ir.atieh.formocr.pipeline.training.SampleCategory.CODE -> {
                    val r = numericReader.read(region, TableColumn.of(Column.SERIAL), 0)
                    RegionReading(r.value?.normalized, "digit-crnn")
                }
                else -> {
                    val r = textReader.read(region, TableColumn.of(Column.ORIGIN), 0, placeVocabulary)
                    RegionReading(
                        r.value?.normalized,
                        activeTextLabel() ?: "tesseract"
                    )
                }
            }
        } catch (t: Throwable) {
            AppLog.add("آزمایشگاه: خواندن ناحیه ناموفق (${category.key})", t)
            RegionReading(null, "none")
        }.also {
            AppLog.add(
                "آزمایشگاه: ${category.labelFa} در ${System.currentTimeMillis() - t0}ms " +
                    "با ${it.engine} → «${it.text ?: "خالی"}»"
            )
        }
    }

    /** One reading of one region, with the reader that produced it. */
    data class RegionReading(val text: String?, val engine: String)

    /**
     * Route/origin names that occur on this form: *domain* vocabulary, not
     * values extracted from any one scan.
     *
     * A closed set is what turns «مفهان» and «فواد» into the words they are,
     * and it is only allowed to do so through [TextReader]'s edit-distance
     * snap, which is capped at two edits, refuses generic columns, and marks
     * every snapped cell for review.  Two entries were misspelt («بهرستان»,
     * «گل فردوس»); a vocabulary that contains the error it is meant to correct
     * can *introduce* that error, so the spellings here are the ones printed on
     * the form.
     */
    private val placeVocabulary = PersianLexicon.places

    data class Diagnostics(
        val digitModel: Boolean,
        val digitError: String?,
        val textEngine: Boolean,
        val textError: String?,
        val gridConfidence: Float,
        val ruleHits: Int,
        val columnsSeen: Int,
        val rowsSeen: Int,
        val millis: Long,
        /** False when no page outline/crop was found and the whole frame was used. */
        val sheetFound: Boolean = true,
        /**
         * False when the columns are measured strokes of an unmodelled table
         * rather than the printed form's own rules.  The review screen says so;
         * a generic table is a reading, not a claim about which column is the
         * date.
         */
        val templateMatched: Boolean = true
    )

    /**
     * @param page the deskewed, rectified page the cells were cut from.  This
     *   is what the record stores as its photograph, so the review overlay's
     *   coordinates and the PDF's embedded image are in the same frame as the
     *   cell rectangles — no mapping back to the raw capture needed.
     */
    data class Outcome(
        val document: FormDocument, val diagnostics: Diagnostics, val page: Gray,
        val preparation: PreparationProvenance = PreparationProvenance.UNVERIFIED_INPUT,
        val geometrySnapshot: GeometryResultSnapshot = GeometryResultSnapshot.capture(
            document.geometry, GeometryFrame.of(page), preparation
        )
    )

    /**
     * Decide whether the page's text reads as given (0°) or upside down
     * (180°) by OCR-ing the top and bottom bands.
     *
     * The rule lattice is 180-invariant, so the grid cannot separate the two;
     * the header/footer ink ratio is the cheap prior, but it is measurably
     * wrong on forms whose bottom rows are denser than their header (this
     * 38-row form is one of them — both 2026-12-08 imports were flipped by it).
     * Persian text only reads in one direction, so the text decides whenever
     * both candidates are lattice-plausible.
     *
     * @return 0, 180, or null when no confident signal exists (engine missing,
     *   too little text on the page, or an exact tie).
     */
    private fun textOrientationVerdict(page: Gray): Int? {
        val dir = tessdataDir ?: run {
            AppLog.add("داوری جهت با متن: tessdata در دسترس نیست")
            return null
        }
        val engine = TextEngine.openSparse(dir, "fas") ?: run {
            AppLog.add("داوری جهت با متن: موتور پراکنده در دسترس نیست (${TextEngine.sparseError ?: "?"})")
            return null
        }
        val band = (page.h * 0.22f).toInt().coerceAtLeast(80)
        // cropResize at 1:1 is a copy, not a resample.
        val top = ImageOps.cropResize(page, 0, 0, page.w, band, page.w, band)
        val bottom = ImageOps.cropResize(page, 0, page.h - band, page.w, page.h, page.w, band)
        fun chars(g: Gray): Int = engine.readLine(g)?.count { it.isLetterOrDigit() } ?: 0
        val t = chars(top)
        val b = chars(bottom)
        AppLog.add("داوری جهت با متن: بالای صفحه=$t نویسه، پایین صفحه=$b نویسه")
        if (t + b < 16) return null
        if (t == b) return null
        return if (t > b) 0 else 180
    }

    /** Runs the full pipeline. */
    @Synchronized
    /**
     * @param confirmed a geometry a human confirmed in the Table Structure
     *   screen.  When present it is used **verbatim** -- no second detection, no
     *   silent replacement -- so the lattice the user saw is the lattice the
     *   cells are cut from.  This is the fix for "the structure screen shows one
     *   table and the OCR uses another".
     */
    fun process(
        page: Gray,
        alreadyRectified: Boolean = false,
        confirmed: TableGeometry? = null,
        geometrySnapshot: GeometryRunSnapshot? = null
    ): Outcome? {
        // A legacy geometry argument is a candidate only, never proof of frame identity.
        val boundConfirmed = geometrySnapshot?.geometryFor(GeometryFrame.of(page))?.takeIf { it.confirmed }
        if (confirmed != null && boundConfirmed == null) AppLog.add("هندسه: نامزد بدون هویت دقیق فریم؛ تشخیص عادی")
        val t0 = System.currentTimeMillis()
        AppLog.add("دریافت صفحه: ${page.w}x${page.h}")

        // ---- stage 0: find the sheet and flatten it ----------------------
        //
        // There was no such stage.  The raw camera frame -- desk, shadows, the
        // page occupying some unknown fraction of the picture and keystoned by
        // whatever angle the phone was held at -- went straight into the grid
        // detector, which fits a template whose pitch is measured in pixels of
        // a rectified reference scan.  A gallery file is nearly always already
        // cropped to the paper by the app that produced it, which is exactly why
        // gallery imports succeeded while every camera photo failed.  The
        // difference was never the image quality; it was that one path was
        // rectified and the other was not.
        //
        // A null means "no distinct sheet in view", which is the normal answer
        // for an already-cropped scan: the page fills the frame and there is no
        // background to find an edge against.  In that case the whole image is
        // the document and nothing is warped.
        val sheetResult = if (alreadyRectified || boundConfirmed != null)
            // Truthful wording matters here: this branch runs on the review
            // path, on whatever the earlier scan decided was the page.  It used
            // to say "صفحه قبلاً با گوشه‌های تأییدشده برش خورده است", which read
            // as "a quad was confirmed" even in the device report of
            // 2026-12-10 where the locator had found no quad at all and the
            // whole photograph had been passed on uncropped.  No corners were
            // confirmed there; the caller simply said "this is already the page".
            DocumentDetector.Result(null, "صفحه از پیش آماده شده است؛ این مرحله دنبال برگه نمی‌گردد")
        else DocumentDetector.locate(page)
        val sheet = sheetResult.quad
        if (sheet != null && (sheet.x.any { !it.isFinite() } || sheet.y.any { !it.isFinite() })) {
            AppLog.add("هندسه: چهارگوشه دارای مختصات نامتناهی/نامعتبر است")
            return null
        }
        // The *reason* is logged, not just the outcome.  "No quad" has three
        // very different causes -- no paper in view, a paper that fills the
        // frame, and a paper whose outline failed the geometric tests -- and
        // they need different fixes from the user.  Without this line the log
        // could only ever say "not found".
        AppLog.add("برگه: ${sheetResult.reason}")
        if (sheet != null) {
            AppLog.add(
                "برگه: گوشه‌ها= " +
                    "TL(${sheet.x[0].toInt()},${sheet.y[0].toInt()}) " +
                    "TR(${sheet.x[1].toInt()},${sheet.y[1].toInt()}) " +
                    "BR(${sheet.x[2].toInt()},${sheet.y[2].toInt()}) " +
                    "BL(${sheet.x[3].toInt()},${sheet.y[3].toInt()})"
            )
        }
        var rectificationSucceeded = false
        val upright: Gray = if (sheet != null) {
            val rectified = Perspective.rectify(page, sheet)
            if (rectified != null && rectified.w >= 200 && rectified.h >= 200) {
                rectificationSucceeded = true
                AppLog.add(
                    "برگه: چهارگوشه پیدا شد، اصلاح پرسپکتیو ${page.w}x${page.h} -> " +
                        "${rectified.w}x${rectified.h}"
                )
                // Rectification rescales the page, so the lighting is re-flattened
                // at the new size; doing it before the warp would leave the
                // correction sampled at the wrong radius.
                Perspective.flattenLighting(rectified)
            } else {
                AppLog.add("برگه: چهارگوشه پیدا شد ولی اصلاح پرسپکتیو ممکن نشد")
                page
            }
        } else {
            // Not a failure.  Logged because "no quad" versus "quad but bad
            // warp" are different problems and only the log distinguishes them.
            if (!alreadyRectified) AppLog.add("برگه: کادر برگه تشخیص داده نشد؛ کل تصویر به‌عنوان برگه")
            page
        }

        // Frame statistics, recorded *before* the grid search so that a failure
        // can be told apart from a bad image.  Darkness and contrast separate
        // "the camera saw nothing" from "the pipeline lost it", which is the
        // question the log has to answer.
        var dark = 0
        var sum = 0.0
        var sum2 = 0.0
        for (b in upright.data) {
            val v = b.toInt() and 0xFF
            sum += v; sum2 += (v * v).toDouble()
            if (v < 100) dark++
        }
        val n = upright.data.size.toDouble().coerceAtLeast(1.0)
        val mean = sum / n
        val sd = kotlin.math.sqrt(kotlin.math.max(0.0, sum2 / n - mean * mean))
        AppLog.add(
            "کیفیت تصویر: روشنایی=${"%.0f".format(mean)} انحراف=${"%.0f".format(sd)} " +
                "تیره=${"%.1f".format(100.0 * dark / n)}٪"
        )

        // ---- orientation: right angles -----------------------------------
        //
        // A form lying rotated on the floor, or a phone held sideways relative
        // to the page, lands in the frame with its printed rules running
        // *vertical*.  The deskew search below only spans ±12° and is blind to
        // that: on such a page it reports no structure and the grid detector
        // then finds "4 rows" / "6 rows" made of columns of rules, and the
        // export is a six-row garbage table.  The orientation is settled by
        // trying each right angle and keeping the result whose grid is most
        // plausible — a 38-row form cannot plausibly be six rows tall in any
        // orientation that actually contains its rules.
        //
        // Cost is zero in the happy path: a plausible 0° grid is accepted and
        // the three extra orientations are never produced.
        fun scoreOf(grid: FormGridDetector.Grid?, ratio: Float): Float =
            OrientationRules.score(grid?.rows, grid?.confidence ?: 0f, grid?.ruleHits ?: 0, ratio)

        data class Attempt(val page: Gray, val grid: FormGridDetector.Grid?, val topRatio: Float)

        /*
         * The layout scorer, when the model registry has one in production.
         *
         * Opened once per document and closed after the orientation search —
         * one ONNX session is ~8 KB of graph but a session object holds threads
         * and arenas, and this pipeline runs on every scan.  When it is absent,
         * the call is a null check and the geometry is exactly what it was
         * before this feature existed; that fallback is the reason the scorer
         * may only *propose* rows.
         */
        val layout = runCatching { LayoutScorer.open(appContext) }.getOrElse { null }
        fun attempt(rotated: Gray): Attempt {
            val straight = if (boundConfirmed != null) rotated else OpenCvDeskew.apply(rotated)
            // Detector gets a real 20px search margin; store and crop this same
            // padded frame so no inverse-offset guesses enter the review UI.
            // A confirmed lattice bypasses detection and keeps its own frame.
            val des = if (boundConfirmed != null) straight else GridSearchFrame.expand(straight)
            val proposal = layout?.let { scorer ->
                runCatching { scorer.propose(des) }
                    .onFailure { AppLog.add("پیشنهاد ساختار جدول ناموفق", it) }
                    .getOrNull()
            }
            val grid = runCatching { FormGridDetector().detectForRecognition(des, proposal) }
                .getOrElse { t ->
                    AppLog.add("تشخیص جدول ناموفق", t)
                    null
                }
            return Attempt(des, grid, OrientationRules.headerFooterInkRatio(des))
        }

        val zero = attempt(upright)
        val zeroScore = scoreOf(zero.grid, zero.topRatio)
        AppLog.add(
            "جهت ۰°: امتیاز=${"%.2f".format(zeroScore)} " +
                "(نسبت جوهر بالا/پایین=${"%.2f".format(zero.topRatio)})"
        )
        var best = zero
        var bestDeg = 0
        var bestScore = zeroScore
        if (boundConfirmed == null && bestScore < OrientationRules.PLAUSIBLE_BONUS) {
            var flipped180: Attempt? = null
            for (deg in intArrayOf(90, 180, 270)) {
                val cand = attempt(ImageOps.rotateRightAngle(upright, deg))
                val s = scoreOf(cand.grid, cand.topRatio)
                AppLog.add(
                    "جهت ${deg}°: امتیاز=${"%.2f".format(s)} " +
                        "(نسبت جوهر بالا/پایین=${"%.2f".format(cand.topRatio)})"
                )
                if (deg == 180) flipped180 = cand
                if (s > bestScore && OrientationRules.mayRotate(cand.grid)) {
                    best = cand
                    bestDeg = deg
                    bestScore = s
                } else if (s > bestScore) {
                    // The candidate beat "no grid" but may not turn the page.
                    // Logged with its own numbers: without this line the run
                    // looks like the rotation search never considered the
                    // angle, and the 32x15 export that follows looks like the
                    // upright grid detector's fault.
                    val g = cand.grid
                    val evidence = if (g == null) {
                        "شبکه‌ای پیدا نشد"
                    } else {
                        "قالب تطبیق نکرد (${g.rows} ردیف، ${g.columns.size} ستون، " +
                            "خطوط=${g.ruleHits}، اعتماد=${"%.2f".format(g.confidence)})"
                    }
                    AppLog.add(
                        "چرخش ${deg}° رد شد: امتیاز=${"%.2f".format(s)} از امتیاز فعلی بیشتر " +
                            "بود ولی $evidence — شبکهٔ ژنریک نمی‌تواند جهت برگه را تعیین کند"
                    )
                }
            }
            // The header/footer ink prior assumes the header is bolder than the
            // footer.  This 38-row form breaks that assumption: its bottom rows
            // (dense zeros) outweigh the airy title block, and BOTH real imports
            // were measurably flipped 180° by the prior.  The Persian text, on
            // the other hand, only reads in one direction, so when both the 0°
            // and the 180° candidate are lattice-plausible the text decides.
            val flipWinner = flipped180
            val zeroPlausible = zero.grid != null && OrientationRules.isPlausible(zero.grid.rows)
            val flipPlausible = flipWinner?.grid != null && OrientationRules.isPlausible(flipWinner.grid.rows)
            if (bestDeg == 180 && flipWinner != null && zeroPlausible && flipPlausible) {
                val verdict = textOrientationVerdict(upright)
                AppLog.add(
                    "داوری جهت با متن: ${verdict?.let { "$it°" } ?: "نامعلوم"} — " +
                        "۰° نسبت جوهر ${"%.2f".format(zero.topRatio)} در برابر " +
                        "۱۸۰° نسبت جوهر ${"%.2f".format(flipWinner.topRatio)}"
                )
                if (verdict == 0) {
                    best = zero
                    bestDeg = 0
                    bestScore = zeroScore
                    AppLog.add("چرخش صفحه: انتخاب ۱۸۰° لغو شد — متن بالای صفحه تایید می‌کند جهت اصلی درست است")
                }
            }
        }
        if (bestDeg != 0) {
            AppLog.add("چرخش صفحه: ${bestDeg}° — قوانین جدول افقی شدند")
        }
        // The page is chosen; nothing below needs the scorer.
        runCatching { layout?.close() }
        val deskewed = best.page
        var grid = best.grid

        // ---- a confirmed lattice wins over anything detected here ---------
        //
        // This is the single source of truth: if a human confirmed the rows and
        // columns for this page, the pipeline does not look for a table at all.
        // It rebuilds the same Grid from the confirmed lines, so cell cutting,
        // row assembly, the overlay rectangles and the export all run on exactly
        // the lattice that was confirmed -- which is what makes the two workflows
        // agree instead of producing 40x13 in one screen and 38x11 in the other.
        val confirmedHere = boundConfirmed
        if (confirmedHere != null) {
            val cols = if (grid != null && grid.columns.size == confirmedHere.cols) {
                grid.columns
            } else {
                List(confirmedHere.cols) { TableColumn.generic(it) }
            }
            grid = confirmedHere.toGrid(cols)
            AppLog.add(
                "هندسهٔ تأییدشده استفاده شد (بدون تشخیص دوباره): ${confirmedHere.summaryFa()}" +
                    if (best.grid != null && best.grid.columns.size != confirmedHere.cols) {
                        " — ستون‌ها از هندسه (" + confirmedHere.cols + ")، نه از تشخیص (" +
                            best.grid.columns.size + ")"
                    } else {
                        ""
                    }
            )
        }
        if (grid == null || grid.rows < 20) {
            val why = if (grid == null) {
                "خطوط افقی/عمودی کافی تشخیص داده نشد (۰/۹۰/۱۸۰/۲۷۰ آزموده شد؛ " +
                    "چرخشی که قالب را تطبیق نمی‌داد پذیرفته نشد — جزئیات در خطوط بالا)"
            } else {
                "${grid.rows} ردیف؛ حداقل ۲۰ ردیف برای خواندن جدول لازم است"
            }
            AppLog.add(
                "جدول رد شد (${deskewed.w}x${deskewed.h}): $why — " + TABLE_NOT_FOUND_FA
            )
            return null
        }
        if (grid.rowSlopes.any { !it.isFinite() } || !grid.centreX.isFinite() ||
            !grid.scale.isFinite() || !grid.pitch.isFinite() || !grid.confidence.isFinite()) {
            AppLog.add("هندسه: شبکه دارای مختصات نامتناهی/نامعتبر است")
            return null
        }
        if (confirmedHere == null && !grid.templateMatched) {
            val repaired = RuledColumnEvidence.refine(grid.columnBounds, grid.rowTops, deskewed)
            if (!repaired.contentEquals(grid.columnBounds)) {
                grid = grid.copy(columnBounds = repaired,
                    columns = List(repaired.size-1) { TableColumn.generic(it) },
                    tableLeft = repaired.first(), tableRight = repaired.last())
                AppLog.add("جدول: مرزهای نزدیک فقط با شاهد خط چاپی واحد بازسنجی شدند؛ ${repaired.size-1} ستون")
            }
        }
        grid = FormGridDetector.strictColumns(grid, deskewed.w) ?: run {
            AppLog.add("جدول: هر ۱۱ ستون داخل تصویر نیست؛ برش ناقص پذیرفته نشد")
            return null
        }
        if (confirmedHere == null) grid = FormGridDetector.refinePrintedColumns(grid, deskewed)
        // Read the printed labels ABOVE the data, never dates in the first row.
        // Keep each cell and engine separate; do not assign a ten-column template
        // merely because ten intervals were measured.
        if (confirmedHere == null && !grid.templateMatched && grid.rowTops.first() > grid.pitch) {
            val labelGrid = grid
            val top = (labelGrid.rowTops.first() - labelGrid.pitch * 1.25).toInt().coerceAtLeast(0)
            val bottom = (labelGrid.rowTops.first()-3).coerceAtLeast(top+1)
            val labels = labelGrid.columns.indices.map { ci ->
                runCatching {
                    val crop = ImageOps.crop(deskewed, labelGrid.columnBounds[ci]+2, top,
                        labelGrid.columnBounds[ci+1]-2, bottom)
                    listOf(lineReader?.takeIf { it.available }?.readLine(crop).orEmpty(),
                        textEngine?.readLine(crop).orEmpty())
                }.getOrElse { emptyList() }
            }
            val roles = PrintedHeaderRoles.resolve(labels)
            if (roles != null) {
                grid = grid.copy(columns = roles)
                AppLog.add("سرستون‌های چاپی مستقل تأیید شد: ${roles.size} ستون؛ بدون تحمیل قالب هندسی")
            } else AppLog.add("سرستون‌های چاپی کامل و بی‌تناقض نبود؛ ستون‌ها ژنریک باقی ماندند")
        }
        val labelConfirmedForm = confirmedHere == null && !grid.templateMatched && grid.columns.all { !it.isGeneric }
        val strictForm = (grid.templateMatched && grid.columns.size == 11) || labelConfirmedForm
        // Only explicit printed header words can remove a leading band.
        // Neither template matching nor a missing date is header evidence.
        val headerGrid = grid
        val firstBandWords = headerGrid.columns.indices.mapNotNull { ci ->
            runCatching {
                val crop = ImageOps.crop(
                    deskewed, headerGrid.columnBounds[ci], headerGrid.rowTops[0],
                    headerGrid.columnBounds[ci + 1], headerGrid.rowTops[1]
                )
                val primary = lineReader?.takeIf { it.available }?.readLine(crop).orEmpty()
                if (HeaderKeywords.isHeader(primary)) primary else
                    primary + " " + textEngine?.readLine(crop).orEmpty()
            }.getOrNull()
        }.joinToString(" ")
        val headerRows = if (HeaderKeywords.isHeader(firstBandWords)) 1 else 0
        if (headerRows > 0) AppLog.add("سرردیف: واژهٔ صریح سرستون تشخیص داده شد")
        if (confirmedHere == null && grid.templateMatched) {
            grid = FormGridDetector.recoverLastDataRow(grid, headerRows, deskewed)

        }
        if (!RowRecovery.accepted(grid.rows - headerRows)) {
            AppLog.add("جدول: فقط ${grid.rows - headerRows} ردیف داده؛ حداقل ۲۰ ردیف لازم است")
            return null
        }
        val templateKey = "columns:" + grid.columns.map { it.key }.sorted().joinToString(",")
        val learnedRows = appContext.getSharedPreferences("learned_row_templates", android.content.Context.MODE_PRIVATE)
            .getInt(templateKey, -1).takeIf { it >= 20 }
        // A measured generic form is not a damaged 40-row template by definition.
        if (grid.templateMatched || learnedRows != null) {
            RowRecovery.warning(grid.rows - headerRows, learnedRows)?.let { AppLog.add(it) }
        }
        val recoveredLastBoundary = if (grid.rows > headerGrid.rows) grid.rows - 1 else null
        if (grid.layoutAssisted) {
            AppLog.add(
                "جدول: ${grid.rows} ردیف — بخشی از مرزهای ردیف از مدل ساختار جدول " +
                    "پیشنهاد شده و خطوط اندازه‌گیری‌شده دست‌نخورده‌اند"
            )
        }
        AppLog.add(
            "جدول: ${grid.rows} ردیف x ${grid.columns.size} ستون، " +
                "خطوط=${grid.ruleHits}، اعتماد=${"%.2f".format(grid.confidence)}" +
                (if (grid.templateMatched) "، قالب=تطبیق" else "، قالب=تطبیق نکرد (ستون‌ها اندازه‌گیری‌شده)")
        )
        /*
         * ---- table structure: which rules are actually printed -------------
         *
         * The grid detector answers "how many rows and columns"; this answers
         * "is the rule between these two cells printed".  Both questions have to
         * be asked, because the second one is where merged cells and faint lines
         * live, and because a merge misread as two cells is a *layout* error that
         * presents as two correct-looking numbers in the wrong fields.
         *
         * It is measured here, on the rectified page, and reported in the log
         * with its own numbers, and it now *drives* cell extraction: a merged
         * cell is cut once over the union of its slots, so one value is read
         * once instead of two halves being read twice.
         */
        val structure = if (strictForm) {
            // Fixed RTL form: every slot is independent, including empty slots.
            null
        } else if (confirmedHere != null) {
            // The confirmed lattice already carries its own cells and merges; a
            // fresh measurement could only contradict it.
            confirmedHere.structure()
        } else {
            runCatching {
                TableStructureBuilder.build(
                    deskewed, grid.rowTops, grid.columnBounds,
                    unmergeableColumns = grid.columns.indices.filter { grid.columns[it].key == "rownum" }.toSet(),
                    unmergeableRowBoundaries = grid.inferredRowBoundaries + setOfNotNull(recoveredLastBoundary)
                )
            }.onFailure { AppLog.add("ساختار جدول: اندازه‌گیری ناموفق", it) }.getOrNull()
        }
        if (structure != null && structure.cells.isNotEmpty()) {
            AppLog.add(TableStructureBuilder.describe(structure))
        }

        /*
         * A measured-but-unmodelled table on a frame whose page was never cut
         * out is not a table: it is the desk's edges and the page's border, and
         * the app has already produced 14 invented columns and 287 cells from
         * exactly that.  Refusing here is recoverable in one tap — the corner
         * editor re-runs the pipeline with the page marked as cut — and it is
         * the difference between "the app read a table" and "the app showed me
         * what it thinks a table is".
         */
        val tableSpansFrame = grid.tableLeft <= deskewed.w / 20 &&
            grid.tableRight >= deskewed.w - deskewed.w / 20
        if (!grid.templateMatched && !alreadyRectified && sheet == null && tableSpansFrame) {
            AppLog.add(
                "جدول رد شد: ستون‌های اندازه‌گیری‌شده که تمام عرض فریمِ بدون برگه را " +
                    "می‌گیرند (${grid.columns.size} ستون، ${grid.rows} ردیف) — خروجی صادر نشد"
            )
            return null
        }
        // Geometry on its own line: when the grid is wrong, the *shape* of the
        // wrongness (pitch too small, table too narrow, first column wrong)
        // says immediately which stage failed.  Without it a bad result is
        // indistinguishable from a bad model.
        AppLog.add(
            "هندسه: x=[${grid.tableLeft}..${grid.tableRight}] " +
                "y=[${grid.tableTop}..${grid.tableBottom}] " +
                "scale=${"%.3f".format(grid.scale)} pitch=${"%.1f".format(grid.pitch)} " +
                "اولین‌ستون=${grid.firstVisibleColumn} " +
                "مرزها=${grid.columnBounds.joinToString(",")}"
        )

        if (grid.rows !in OrientationRules.FORM_ROWS_BAND) {
            AppLog.add(
                "هشدار: تعداد ردیف ${grid.rows} بیرون از محدودهٔ فرم " +
                    "(${OrientationRules.FORM_ROWS_BAND.first}..${OrientationRules.FORM_ROWS_BAND.last})"
            )
        }

        // Rectangles are in the *deskewed, rectified* frame.  The stored page
        // image for this record is the raw capture, so geometry is also kept
        // relative to this frame and the review UI maps it back through the
        // same frame when it draws.  (The app stores the rectified page as the
        // record photograph — see AppState.process.)
        // Geometry and the saved evidence stay on the original. Recognizers
        // receive the separate OpenCV Gaussian adaptive-threshold version.
        val ocrChoice = OcrPrep.choose(deskewed, OpenCvMagicColor::apply)
        AppLog.add(ocrChoice.describe())
        AppLog.add("ورودی OCR: عدد و تاریخ از پیکسل اصلی؛ متن از نسخهٔ گوسی؛ هندسه یکسان است")
        val cells = CellExtractor.extract(
            grid, deskewed, structure,
            headerRows = headerRows,
            dropEmptyBands = false,
            strictCells = strictForm,
            textPage = ocrChoice.image
        )
        if (CellExtractor.lastEmptyBands > 0) {
            // The band indices are printed because "one row is missing" is
            // otherwise unanswerable from a device log: which row went, and was
            // it a blank band or a row whose ink was too faint to see, are two
            // different bugs and the index is what separates them.
            AppLog.add(
                "باند خالی: ${CellExtractor.lastEmptyBands} ردیف بی‌جوهر پایین جدول حذف شد " +
                    "(باندهای ${CellExtractor.lastEmptyBandIndices.joinToString(",")})"
            )
        }
        if (structure != null && CellExtractor.lastMergedRead > 0) {
            AppLog.add(
                "خانه‌های ادغام‌شده: ${CellExtractor.lastMergedRead} خانه یک‌جا خوانده شد " +
                    "(هر ادغام به‌جای دو نیمه، یک مقدار)"
            )
        }
        // A table the template did not match has untyped columns, and one of
        // them may be the date column.  The cells decide it, not the header:
        // see ColumnTyper for the measurement this is based on.
        val promotion = ColumnTyper.promoteDateColumn(cells)
        if (promotion != null) AppLog.add("ستون‌بندی: ${promotion.describeFa()}")
        val byRow = cells.groupBy { it.row }

        val rowsOut = ArrayList<FormRow>()
        val geometryCells = LinkedHashMap<String, CellRect>()

        val rowBands = LinkedHashMap<Int, CellRect>()
        for (rowIndex in 1..(grid.rows - headerRows)) {
            val ri = rowIndex - 1 + headerRows
            val top = grid.rowTops[ri].toFloat()
            val bottom = grid.rowTops[ri + 1].toFloat()
            val left = grid.columnBounds.first().toFloat()
            val right = grid.columnBounds.last().toFloat()
            rowBands[rowIndex] = CellRect(left, top + minOf(2f, (bottom - top - 1f) / 2f),
                right, bottom - minOf(2f, (bottom - top - 1f) / 2f))
            val rowCells = byRow[rowIndex].orEmpty()
            val values = LinkedHashMap<TableColumn, FieldValue>()
            for (cell in rowCells) {
                // The re-typed view of a generic table's date column; the
                // column's key is unchanged, so geometry and export ordering
                // are untouched.
                val col = if (promotion != null && cell.column == promotion.from) {
                    promotion.to
                } else {
                    cell.column
                }
                values[col] = when {
                    // The «ردیف» column is the row's position in the table by
                    // definition: the printed form numbers its rows 1..N.  The
                    // digit recogniser read those ~2 px printed Persian digits
                    // at ~64 % exact while reading handwritten km at 98 %, and
                    // the column carries no information the layout does not
                    // already have.  Deriving it is not a repair of a misread;
                    // the number is known with certainty from row position.
                    col.key == "rownum" -> FieldValue(
                        column = col, row = rowIndex,
                        raw = rowIndex.toString(), normalized = rowIndex.toString(),
                        confidence = Confidence.HIGH.threshold,
                        uncertain = false, corrected = false,
                        note = "derived from layout order"
                    )
                    col.kind == ColumnKind.TEXT -> {
                        // A generic table's columns are untyped, and one of
                        // them is the date.  Read it as text first (that is
                        // what it is until proven otherwise); if the text
                        // reader comes back empty and the cell has the exact
                        // ten-slot 4-2-2 geometry of a date, let the date
                        // reader have it instead of exporting a blank.
                        val asText = textReader.read(cell.image, col, rowIndex, placeVocabulary).value
                        val empty = asText == null || asText.normalized.isBlank()
                        if (empty && col.isGeneric && dateReader.looksLikeDate(cell.image)) {
                            AppLog.add(
                                "ستون ${col.labelFa} ردیف $rowIndex: سلول متنی خالی بود ولی ساختار تاریخ دارد " +
                                    "— با خوانندهٔ تاریخ دوباره خوانده شد"
                            )
                            val dated = dateReader.read(cell.image, col, rowIndex)
                            dated.value ?: asText ?: blank(col, rowIndex)
                        } else {
                            asText ?: blank(col, rowIndex)
                        }
                    }
                    // A date is "1405/07/01" -- digits *and* separators.  The
                    // digit CRNN emits only ۰-۹, so it can never produce a
                    // slash, and parseDate then rejects every reading.  That is
                    // exactly what happened: no date in the whole document was
                    // ever filled in.  Dates go to Tesseract, which can read the
                    // printed separators, and are canonicalised afterwards.
                    col.kind == ColumnKind.DATE ->
                        dateReader.read(cell.image, col, rowIndex).value
                            ?: blank(col, rowIndex)
                    else -> {
                        val r = numericReader.read(cell.image, col, rowIndex)
                        r.value ?: blank(col, rowIndex, r.blank)
                    }
                }
                geometryCells["$rowIndex:${col.key}"] = cell.rect
            }
            // Empty OCR and covered merged slots must not delete a grid row.
            for ((ci, column) in grid.columns.withIndex()) {
                val col = if (promotion != null && column == promotion.from) promotion.to else column
                if (col !in values) values[col] = blank(col, rowIndex, knownBlank = false)
                geometryCells.putIfAbsent("$rowIndex:${col.key}", CellRect(
                    grid.columnBounds[ci].toFloat(), top,
                    grid.columnBounds[ci + 1].toFloat(), bottom
                ))
            }
            rowsOut.add(FormRow(index = rowIndex, fields = values))
        }

        // Read only above the table, not dates in the data rows themselves.
        val headerContext = if (grid.rowTops.first() > 16) {
            val stop = grid.rowTops.first()
            (0 until 6).mapNotNull { band ->
                runCatching {
                    val crop = ImageOps.crop(deskewed, 0, (stop * band / 6 - 12).coerceAtLeast(0), deskewed.w, (stop * (band + 1) / 6 + 12).coerceAtMost(stop))
                    lineReader?.takeIf { it.available }?.readLine(crop).orEmpty() + " " + textEngine?.readLine(crop).orEmpty()
                }.getOrNull()
            }.joinToString(" ")
        } else ""
        // Reconcile normalized year/month BEFORE persistence/export; raw OCR and
        // days remain untouched. Header context wins, otherwise a strict majority.
        val reconciliation = runCatching { DateReconciler.run(rowsOut, headerContext) }.getOrElse { t ->
            AppLog.add("هم‌سنجی تاریخ شکست خورد", t)
            null
        }
        reconciliation?.let { AppLog.add(it.lineFa()) }

        val textCellsRead = rowsOut.sumOf { r ->
            r.values.values.count { it.column.kind == ColumnKind.TEXT && it.normalized.isNotBlank() }
        }
        // Count any cell that holds a date, whatever column type it came from:
        // a generic table's date column is untyped, and reporting "۰ تاریخ"
        // while the export shows 38 dates would be a lie in the log.
        val datesRead = rowsOut.sumOf { r ->
            r.values.values.count {
                it.normalized.length >= 8 && DATE_SHAPE.matches(it.normalized)
            }
        }
        AppLog.add(
            "خوانده شد: ${rowsOut.size} ردیف، " +
                "$textCellsRead سلول متنی، $datesRead تاریخ، " +
                "موتور متن=${lineReader?.label ?: if (textEngine != null) "Tesseract" else "خاموش"}"
        )

        val uncertainCount = rowsOut.sumOf { r -> r.values.values.count { it.uncertain } }
        val totalFields = rowsOut.sumOf { it.values.size }

        val doc = FormDocument(
            imageWidth = upright.w,
            imageHeight = upright.h,
            header = FormHeader(),   // header band is read by the review screen's manual crop
            rows = rowsOut,
            totals = FormTotals(),
            geometry = FormGeometry(
                tableLeft = grid.tableLeft,
                tableRight = grid.tableRight,
                tableTop = grid.tableTop,
                tableBottom = grid.tableBottom,
                columnBounds = grid.columnBounds.toList(),
                columns = grid.columns,
                rowTops = grid.rowTops.toList(),
                cells = geometryCells,
                rowBands = rowBands
            ),
            meta = OcrMeta(
                engine = "atieh-formocr/1.0",
                digitModel = if (recognizer.available) recognizer.modelLabel else "unavailable",
                textModel = run {
                    val user = userText
                    when {
                        user != null -> "user-onnx:" + user.description
                        paddleText?.available == true -> "paddleocr-v5-arabic-onnx"
                        textEngine != null -> "tesseract5-fas"
                        else -> "unavailable"
                    }
                },
                gridConfidence = grid.confidence,
                uncertainFields = uncertainCount,
                totalFields = totalFields,
                durationMillis = System.currentTimeMillis() - t0
            )
        )
        return Outcome(
            doc,
            Diagnostics(
                digitModel = recognizer.available,
                digitError = recognizer.error,
                textEngine = lineReader?.available == true || textEngine != null,
                textError = if (lineReader?.available == true) null
                    else paddleText?.error ?: userText?.error ?: TextEngine.error,
                gridConfidence = grid.confidence,
                ruleHits = grid.ruleHits,
                columnsSeen = grid.columns.size,
                rowsSeen = grid.rows,
                millis = doc.meta.durationMillis,
                sheetFound = alreadyRectified || sheet != null,
                templateMatched = grid.templateMatched
            ),
            page = deskewed,
            preparation = when {
                boundConfirmed != null -> PreparationProvenance.EXACT_CONFIRMED_FRAME
                rectificationSucceeded -> PreparationProvenance.ENGINE_PREPARED
                sheet != null -> PreparationProvenance.ENGINE_RECTIFICATION_FAILED
                alreadyRectified -> PreparationProvenance.CALLER_PREPARED
                else -> PreparationProvenance.UNVERIFIED_INPUT
            }
        )
    }

    /**
     * Recognise a synthetic digit and return whatever came back.
     *
     * Returns null when the network is unavailable.  The returned string is not
     * asserted against an expected value: the model was trained on real cells
     * from this form and a drawn glyph is out of distribution, so a wrong digit
     * here is not a fault.  An *empty* result is, because it means the graph
     * produced no output at all.
     */
    fun selfTestDigit(): String? {
        if (!recognizer.available) return null
        val cell = Synthetic.glyph('۳', 64, 96)
        val r = numericReader.selfTestRead(cell)
        return r
    }

    /**
     * Read Persian text from a synthetic image.
     *
     * The picture is "۱۴۰۵" drawn by the same generator as the digit test, so
     * this exercises the native library, the traineddata, and the image handover
     * to Tesseract -- the three things whose absence produced an empty date
     * column on every device.
     */
    fun selfTestText(): String? {
        val img = Synthetic.text("۱۴۰۵/۰۷/۰۱", 60, 460)
        return try {
            val reader = lineReader
            if (reader?.available == true) reader.readLine(img) else textEngine?.readLine(img)
        } catch (t: Throwable) {
            AppLog.add("آزمون متن شکست خورد", t)
            throw t
        }
    }

    /** Human-readable engine state, for the diagnostics screen. */
    fun diagnostics(): List<Pair<String, String>> = listOf(
        "مدل ارقام" to if (recognizer.available) "آماده" else "بارگذاری نشد",
        "خطای مدل ارقام" to (recognizer.error ?: "—"),
        "هویت مدل عددی فعال" to recognizer.modelIdentity,
        "موتور متن فارسی" to run {
            val user = userText
            when {
                user != null -> "آماده (مدل آموزش‌دیدهٔ کاربر: ${user.description})"
                paddleText?.available == true -> "آماده (PaddleOCR v5 / ONNX، آزمایشی)"
                textEngine != null -> "آماده (Tesseract جایگزین)"
                else -> "بارگذاری نشد"
            }
        },
        "خطای PaddleOCR" to (paddleText?.error ?: if (userText == null) "—" else "مدل کاربر فعال است"),
        "خطای موتور متن کمکی" to (TextEngine.error ?: "—"),
        "نسخهٔ Tesseract" to (textEngine?.version() ?: "نامشخص"),
        "پوشهٔ دادهٔ آموزش" to (tessdataDir ?: "موجود نیست")
    )

    private fun blank(col: TableColumn, row: Int, knownBlank: Boolean = true) = FieldValue(
        column = col, row = row, raw = "", normalized = "",
        confidence = if (knownBlank) Confidence.HIGH.threshold else Confidence.LOW.threshold,
        uncertain = !knownBlank, corrected = false,
        note = if (knownBlank) "empty" else "not read"
    )

    /**
     * Copy the Persian traineddata out of the APK on first run.
     *
     * Tesseract resolves a language as `<datapath>/tessdata/<lang>.traineddata`,
     * so the path handed to [TextEngine.open] must be the *parent* of
     * `tessdata`, not `tessdata` itself.  Passing the inner directory is the
     * classic way to get an init that reports success on the wrong level and
     * then finds no language at all, so the parent is returned explicitly and
     * the file is placed one level down.
     *
     * Written once and reused: re-extracting 421 KB on every launch would be
     * wasteful, but the size is re-checked so a truncated copy from a process
     * that died mid-write is repaired rather than trusted forever.
     */
    private fun installTraineddata(context: Context): String? {
        return try {
            val parent = context.filesDir
            val dir = File(parent, "tessdata")
            if (!dir.exists()) dir.mkdirs()
            val dst = File(dir, "fas.traineddata")
            if (!dst.exists() || dst.length() < 100_000) {
                val tmp = File(dir, "fas.traineddata.tmp")
                context.assets.open("tessdata/fas.traineddata").use { input ->
                    tmp.outputStream().use { out -> input.copyTo(out, 64 * 1024) }
                }
                // Rename last: a half-written file must never be picked up as
                // the language data, because Tesseract's failure on it is
                // indistinguishable from a missing engine.
                if (!tmp.renameTo(dst)) {
                    tmp.copyTo(dst, overwrite = true)
                    tmp.delete()
                }
            }
            parent.absolutePath
        } catch (t: Throwable) {
            null
        }
    }

    /**
     * Makes a promotion or rollback take effect without restarting the app.
     *
     * The registry is re-read and the reader pointed at whatever is in
     * production *now*.  The reader it replaced is **not** closed here: a scan
     * that started a moment earlier may still be holding it, and closing an
     * ONNX session under a running cell read would crash the scan the user is
     * watching.  Retired readers are kept until [close], which bounds the waste
     * at one idle graph per promotion — an event a user performs a handful of
     * times, not one that happens per page.
     *
     * Must be called off the main thread: opening a model is disk + ONNX work.
     */
    /**
     * Name of the reader in use, or null when none loaded.
     *
     * A snapshot into a local: the readers are `@Volatile` so a promotion can
     * swap them while a scan runs, and Kotlin (rightly) refuses to smart-cast a
     * mutable property — reading it once is also what keeps a single scan from
     * seeing two different readers.
     */
    private fun activeTextLabel(): String? {
        val r = lineReader
        return if (r?.available == true) r.label else null
    }

    fun reloadDigitReader(): String {
        recognizer.reload(appContext)
        check(recognizer.error == null) { recognizer.error ?: "digit reload failed" }
        return "مدل ارقام بازخوانی شد"
    }

    fun reloadTextReader(): String {
        val fresh = runCatching { TrialTextReader.open(appContext) }.getOrNull()
        // Reverting to the bundled recogniser has to load it back if a user
        // model had replaced it at startup.
        val paddle = paddleText ?: if (fresh == null) PaddleTextRecognizer(appContext) else null
        val previous = listOfNotNull<AutoCloseable>(userText, paddleText)
        userText = fresh
        paddleText = paddle
        lineReader = fresh ?: paddle
        textReader = TextReader(textEngine, lineReader)
        retired += previous
        AppLog.add("مدل متن فعال بازخوانی شد: ${lineReader?.label ?: "Tesseract"}")
        return lineReader?.label ?: "Tesseract"
    }

    fun close() {
        recognizer.close()
        paddleText?.close()
        userText?.close()
        for (r in retired) runCatching { r.close() }
        retired.clear()
        textEngine?.close()
    }
}

/**
 * Rotation normalisation for pages that are upside-down or rotated.
 *
 * `autoRotate` used to be `fun autoRotate(g: Gray): Gray = g` -- a no-op with a
 * doc comment describing work it did not do.  The reference detector always
 * deskews before it looks for rules (`ocrlib.prepare`), so every accuracy figure
 * was measured on straightened pages while the shipped app fed the detector
 * whatever the camera produced.  A handheld photo is tilted by a degree or two;
 * the reference scans happen to be almost perfectly straight, which is why the
 * tests never caught it.
 *
 * The skew search below is the same one `evaluate.py` uses, applied here rather
 * than skipped, and it is bounded to a couple of degrees because anything
 * larger is a page photographed at an angle, which a rotation cannot fix.
 */
object Deskew {

    /**
     * Smallest correction that is applied.
     *
     * This was 0.30 on the reasoning that resampling costs accuracy for
     * nothing, which is true in isolation and wrong in context.  Measured on a
     * reference scan, the horizontal-rule coverage that the grid detector needs
     * collapses far faster than that:
     *
     *     tilt 0.0 deg -> coverage 0.91 -> 43 rules -> 38 rows
     *     tilt 0.3 deg -> coverage 0.91 -> 38
     *     tilt 0.5 deg -> coverage 0.66 -> 30 rules
     *     tilt 1.0 deg -> coverage 0.30 ->  0 rules -> 0 rows
     *
     * So a page left uncorrected at 0.25-0.30 deg is landing on the cliff
     * edge.  The threshold is now 0.10: at that magnitude a quarter-degree
     * resample is a genuine trade of a little sharpness for a lattice that
     * survives, and with the correction applied the same sweep gives 38 rows at
     * every tilt from 0 to 2 degrees.
     */
    private const val MIN_CORRECTION = 0.10

    fun autoRotate(g: Gray): Gray {
        val deg = estimateSkew(g)
        if (deg.isNaN()) {
            AppLog.add("صاف‌کردن صفحه: رد شد (ساختار کافی نبود)")
            return g
        }
        if (abs(deg) < MIN_CORRECTION) return g
        AppLog.add("صاف‌کردن صفحه: %.2f°".format(deg))
        return ImageOps.rotate(g, deg)
    }

    /**
     * Estimate residual skew from the printed horizontal rules.
     *
     * The score is the **sum of the squared horizontal projection**, not its
     * variance.  When the printed rules are level each rule collapses into one
     * very tall bin, so squaring the profile rewards that concentration.  A
     * variance score cannot work here: a rotation is not area preserving at the
     * image border, so variance grows with any rotation at all and the search
     * always returns the last angle it tried.  That is the bug this replaces --
     * the previous implementation used variance and `autoRotate` ignored the
     * result entirely, so the page was never straightened.
     *
     * The search runs on the ink mask at 900 px wide: enough to resolve a
     * quarter degree, cheap enough to try ~50 angles on a phone.
     */
    /**
     * Widest rotation the search considers.
     *
     * Six degrees was too tight.  A hand-held photo of a form routinely lands
     * four to eight degrees off: measured with a Hough transform on the printed
     * rules of one real capture, 120 near-horizontal lines had a median tilt of
     * 4.01 degrees, and a page at 7 degrees is entirely normal for someone
     * holding a phone over a desk.  With a 6-degree limit those pages hit the
     * end of the search, and the previous code then applied that end value as a
     * *correction* -- rotating a 7-degree page by 6 degrees the wrong way.
     *
     * Twelve degrees covers any photo a person would actually take while still
     * leaving the search cheap: 97 angles at a quarter degree.
     */
    private const val MAX_SKEW_DEG = 12.0

    /**
     * If the best angle is this close to the limit, the search is not finding a
     * real peak -- it is running downhill off the edge of its range, which means
     * the frame has no usable horizontal structure.  Reported as NaN so the
     * caller can decline to rotate instead of applying a wrong correction.
     */
    private const val LIMIT_MARGIN_DEG = 0.5

    fun estimateSkew(g: Gray, maxDeg: Double = MAX_SKEW_DEG, step: Double = 0.25): Double {
        val small = ImageOps.downscale(g, 900)
        val ink = ImageOps.adaptiveInk(small, window = 41, k = 0.50)
        var best = 0.0
        var bestScore = -1.0
        var a = -maxDeg
        while (a <= maxDeg) {
            // rotateMask, not rotate: see ImageOps.rotateMask.  Rotating a
            // mask with the photograph's out-of-bounds value (255 = white =
            // paper for a photo, but INK for a mask) made the score grow
            // monotonically with the angle, so the search always returned the
            // end of its range and the true peak was never seen.
            val r = ImageOps.rotateMask(ink, a)
            // Project the mask onto the vertical axis and sum the squares.
            val prof = DoubleArray(r.h)
            for (y in 0 until r.h) {
                var c = 0.0
                for (x in 0 until r.w) if (r[x, y] != 0) c += 1.0
                prof[y] = c
            }
            var score = 0.0
            for (v in prof) score += v * v
            if (score > bestScore) {
                bestScore = score
                best = a
            }
            a += step
        }
        // A peak pinned to either end of the range is not a peak.
        if (abs(best) >= maxDeg - LIMIT_MARGIN_DEG) return Double.NaN
        return best
    }

    fun applySkew(g: Gray): Gray {
        val s = estimateSkew(g)
        return if (abs(s) < MIN_CORRECTION) g else ImageOps.rotate(g, s)
    }
}

/**
 * The sentence the user is shown when the table cannot be trusted.
 *
 * Every refusal path in this engine ends with it, so the three cases that are
 * indistinguishable from the outside -- no lattice at all, a lattice with the
 * wrong number of rows, a generic lattice that matched no printed rule -- ask the
 * user for the same thing: better light, or their own corners.  Holding it in one
 * constant is what stopped the paths drifting apart (the 1.16.12 report found a
 * warning at «۲۸..۴۲» and a refusal at «۲۲ تا ۴۶» in the same function).
 */
internal const val TABLE_NOT_FOUND_FA =
    "شبکه جدول تشخیص داده نشد. لطفاً در نور بهتر عکس بگیرید یا از تنظیم دستی گوشه‌ها استفاده کنید."
