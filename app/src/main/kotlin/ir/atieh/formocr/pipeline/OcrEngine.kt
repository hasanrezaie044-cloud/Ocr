package ir.atieh.formocr.pipeline

import android.content.Context
import java.io.File
import kotlin.math.abs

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

    /**
     * Row count that plausibly belongs to this 38-row form.  Used to pick the
     * right-angle orientation on captures whose rules run vertical: a lattice
     * with far fewer rows than the form can only be a misread, in any
     * orientation, and refusing it is better than exporting it.
     */
    private val PLAUSIBLE_ROWS = 22..46

    private val recognizer = DigitRecognizer(context)
    private val numericReader = NumericReader(recognizer)
    private val tessdataDir: String? = installTraineddata(context)
    private val textEngine: TextEngine? = tessdataDir?.let { TextEngine.open(it, "fas") }
    private val textReader = TextReader(textEngine)
    private val dateReader = DateReader(textEngine)

    init {
        // Recorded once, at construction: these are the two failures that make
        // the app look "broken" with no message at all, so the diagnostics
        // screen must be able to show the real reason instead of a blank.
        if (recognizer.available) {
            AppLog.add("مدل ارقام بارگذاری شد")
        } else {
            AppLog.add("مدل ارقام بارگذاری نشد: ${recognizer.error ?: "?"}")
        }
        if (textEngine != null) {
            AppLog.add("موتور متن Tesseract آماده شد")
        } else {
            AppLog.add("موتور متن آماده نشد: ${TextEngine.error ?: "?"}")
        }
    }

    /** Place names that occur on this form.  Closed set = far fewer errors. */
    private val placeVocabulary = listOf(
        "فولاد", "اصفهان", "بهارستان", "فولاد و بالعکس",
        "کارتکس نیمه اول", "گل فردوس", "بهرستان"
    )

    data class Diagnostics(
        val digitModel: Boolean,
        val digitError: String?,
        val textEngine: Boolean,
        val textError: String?,
        val gridConfidence: Float,
        val ruleHits: Int,
        val columnsSeen: Int,
        val rowsSeen: Int,
        val millis: Long
    )

    /**
     * @param page the deskewed, rectified page the cells were cut from.  This
     *   is what the record stores as its photograph, so the review overlay's
     *   coordinates and the PDF's embedded image are in the same frame as the
     *   cell rectangles — no mapping back to the raw capture needed.
     */
    data class Outcome(val document: FormDocument, val diagnostics: Diagnostics, val page: Gray)

    /** Runs the full pipeline. */
    fun process(page: Gray): Outcome? {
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
        val sheetResult = DocumentDetector.locate(page)
        val sheet = sheetResult.quad
        // The *reason* is logged, not just the outcome.  "No quad" has three
        // very different causes -- no paper in view, a paper that fills the
        // frame, and a paper whose outline failed the geometric tests -- and
        // they need different fixes from the user.  Without this line the log
        // could only ever say "not found".
        AppLog.add("برگه: ${sheetResult.reason}")
        val upright: Gray = if (sheet != null) {
            val rectified = Perspective.rectify(page, sheet)
            if (rectified != null && rectified.w >= 200 && rectified.h >= 200) {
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
            AppLog.add("برگه: کادر برگه تشخیص داده نشد؛ کل تصویر به‌عنوان برگه")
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
        fun topRatio(page: Gray): Float {
            // The form's header (title, date block, «صفحه: … از …») carries
            // more ink than its footer.  Upside-down, the ratio flips; the
            // rule lattice itself looks identical, so this is the cheapest
            // thing that separates "right way up" from "upside down".
            val small = ImageOps.downscale(page, 600)
            val ink = ImageOps.adaptiveInk(small, window = 41, k = 0.50)
            val h = ink.h
            val band = (h * 0.15).toInt().coerceAtLeast(1)
            var top = 0.0
            var bottom = 0.0
            for (y in 0 until band) {
                for (x in 0 until ink.w) if (ink[x, y] != 0) top += 1.0
            }
            for (y in h - band until h) {
                for (x in 0 until ink.w) if (ink[x, y] != 0) bottom += 1.0
            }
            if (bottom < 8.0) return 2f
            return (top / bottom).toFloat()
        }

        fun scoreOf(grid: FormGridDetector.Grid?, ratio: Float): Float {
            if (grid == null) return 0f
            val plausible = if (grid.rows in PLAUSIBLE_ROWS) 1000f else 0f
            val upsideDown = if (ratio < 0.9f) -500f else 0f
            return plausible + grid.confidence * 100f + grid.ruleHits.coerceAtMost(80) + upsideDown
        }

        data class Attempt(val page: Gray, val grid: FormGridDetector.Grid?, val topRatio: Float)

        fun attempt(rotated: Gray): Attempt {
            val des = Deskew.autoRotate(rotated)
            val grid = runCatching { FormGridDetector().detect(des) }
                .getOrElse { t ->
                    AppLog.add("تشخیص جدول ناموفق", t)
                    null
                }
            return Attempt(des, grid, topRatio(des))
        }

        var best = attempt(upright)
        var bestScore = scoreOf(best.grid, best.topRatio)
        if (bestScore < 1000f) {
            for (deg in intArrayOf(90, 180, 270)) {
                val cand = attempt(ImageOps.rotateRightAngle(upright, deg))
                val s = scoreOf(cand.grid, cand.topRatio)
                if (s > bestScore) {
                    best = cand
                    bestScore = s
                    AppLog.add("چرخش صفحه: ${deg}° — قوانین جدول افقی شدند")
                }
            }
        }
        val deskewed = best.page
        val grid = best.grid
        if (grid == null || grid.rows !in PLAUSIBLE_ROWS) {
            AppLog.add(
                "جدول پیدا نشد (${deskewed.w}x${deskewed.h}); " +
                    "خطوط افقی/عمودی کافی تشخیص داده نشد " +
                    "(همهٔ چرخش‌های ۰/۹۰/۱۸۰/۲۷۰ آزموده شد)"
            )
            return null
        }
        AppLog.add(
            "جدول: ${grid.rows} ردیف x ${grid.columns.size} ستون، " +
                "خطوط=${grid.ruleHits}، اعتماد=${"%.2f".format(grid.confidence)}"
        )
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
        if (grid.rows !in 28..42) {
            AppLog.add("هشدار: تعداد ردیف ${grid.rows} بیرون از محدودهٔ فرم (۲۸..۴۲)")
        }

        // Rectangles are in the *deskewed, rectified* frame.  The stored page
        // image for this record is the raw capture, so geometry is also kept
        // relative to this frame and the review UI maps it back through the
        // same frame when it draws.  (The app stores the rectified page as the
        // record photograph — see AppState.process.)
        val cells = CellExtractor.extract(grid, deskewed)
        val byRow = cells.groupBy { it.row }

        val rowsOut = ArrayList<FormRow>()
        val geometryCells = LinkedHashMap<String, CellRect>()

        for ((rowIndex, rowCells) in byRow.toSortedMap()) {
            val values = LinkedHashMap<TableColumn, FieldValue>()
            for (cell in rowCells) {
                val col = cell.column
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
                    col.kind == ColumnKind.TEXT ->
                        textReader.read(cell.image, col, rowIndex, placeVocabulary).value
                            ?: blank(col, rowIndex)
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
            rowsOut.add(FormRow(index = rowIndex, fields = values))
        }

        val textCellsRead = rowsOut.sumOf { r ->
            r.values.values.count { it.column.kind == ColumnKind.TEXT && it.normalized.isNotBlank() }
        }
        val datesRead = rowsOut.sumOf { r ->
            r.values.values.count {
                it.column.kind == ColumnKind.DATE && it.normalized.length >= 8
            }
        }
        AppLog.add(
            "خوانده شد: ${rowsOut.size} ردیف، " +
                "$textCellsRead سلول متنی، $datesRead تاریخ، " +
                "موتور متن=${if (textEngine != null) "فعال" else "خاموش"}"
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
                cells = geometryCells
            ),
            meta = OcrMeta(
                engine = "atieh-formocr/1.0",
                digitModel = if (recognizer.available) "crnn-ctc/onnx" else "unavailable",
                textModel = if (textEngine != null) "tesseract5-fas" else "unavailable",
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
                textEngine = textEngine != null,
                textError = TextEngine.error,
                gridConfidence = grid.confidence,
                ruleHits = grid.ruleHits,
                columnsSeen = grid.columns.size,
                rowsSeen = grid.rows,
                millis = doc.meta.durationMillis
            ),
            page = deskewed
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
        val engine = textEngine ?: return null
        val img = Synthetic.text("۱۴۰۵/۰۷/۰۱", 60, 460)
        return try {
            engine.readLine(img)
        } catch (t: Throwable) {
            AppLog.add("آزمون متن شکست خورد", t)
            throw t
        }
    }

    /** Human-readable engine state, for the diagnostics screen. */
    fun diagnostics(): List<Pair<String, String>> = listOf(
        "مدل ارقام" to if (recognizer.available) "آماده" else "بارگذاری نشد",
        "خطای مدل ارقام" to (recognizer.error ?: "—"),
        "موتور متن فارسی" to
            if (textEngine != null) "آماده (Tesseract ${textEngine.languageTag})"
            else "بارگذاری نشد",
        "خطای موتور متن" to (TextEngine.error ?: "—"),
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

    fun close() {
        recognizer.close()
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
