package ir.atieh.formocr.pipeline


/**
 * Reads one numeric cell with the trained digit network and decides how much to
 * trust the result.
 *
 * The guiding rule from the specification: never silently replace an uncertain
 * character with a guess.  Every reading therefore carries a confidence and can
 * be marked [FieldValue.uncertain]; nothing is ever "fixed up" by arithmetic or
 * by the neighbouring cells.
 */
class NumericReader(private val recognizer: DigitRecognizer) {

    /** Below this average per-character probability the cell is flagged. */
    private val uncertainBelow = 0.72f

    /** Below this the reading is discarded entirely. */
    private val rejectBelow = 0.40f

    data class Result(
        val value: FieldValue?,
        val blank: Boolean,
        val note: String? = null
    )

    /**
     * Read a synthetic cell and return whatever the network produced.
     *
     * Used only by the diagnostics self-test.  Returns null when the network is
     * unavailable or produced nothing, which is the condition the test exists to
     * distinguish from "read something wrong".
     */
    fun selfTestRead(cell: Gray): String? {
        if (!recognizer.available) return null
        val input = CellPreparer.toModelInput(cell) ?: return null
        val reading = recognizer.recognize(input) ?: return null
        return reading.text
    }

    fun read(cell: Gray, column: TableColumn, row: Int): Result {
        if (!CellPreparer.hasMeaningfulInk(cell)) {
            return Result(value = null, blank = true, note = "empty cell")
        }
        if (!recognizer.available) {
            return Result(
                value = FieldValue(
                    column = column,
                    row = row,
                    raw = "",
                    normalized = "",
                    confidence = Confidence.LOW.threshold,
                    uncertain = true,
                    corrected = false,
                    note = "digit model unavailable: " + (recognizer.error ?: "not installed")
                ),
                blank = false
            )
        }
        val input = CellPreparer.toModelInput(cell)
            ?: return Result(value = null, blank = false, note = "no readable ink")
        val reading = recognizer.recognize(input)
            ?: return Result(value = null, blank = false, note = "no digits decoded")

        val latin = PersianText.digitsToLatin(reading.text)
        val asInt = latin.toLongOrNull()
        // `level` feeds FieldValue.confidence, which is a Float posterior, not
        // the Confidence enum: the enum's threshold is what it is *compared*
        // against, so passing the enum itself was a type error waiting for a
        // compiler.  The banding is kept because the UI colours by it.
        val level = when {
            reading.confidence >= Confidence.HIGH.threshold -> Confidence.HIGH
            reading.confidence >= Confidence.MEDIUM.threshold -> Confidence.MEDIUM
            else -> Confidence.LOW
        }.threshold
        val uncertain = reading.confidence < uncertainBelow
        if (reading.confidence < rejectBelow) {
            return Result(
                value = FieldValue(
                    column = column,
                    row = row,
                    raw = reading.text,
                    normalized = "",
                    confidence = Confidence.LOW.threshold,
                    uncertain = true,
                    corrected = false,
                    note = "low-confidence reading \"%s\" (p=%.2f); verify against the image"
                        .format(reading.text, reading.confidence)
                ),
                blank = false
            )
        }
        return Result(
            value = FieldValue(
                column = column,
                row = row,
                raw = reading.text,
                normalized = asInt?.toString() ?: latin,
                confidence = level,
                uncertain = uncertain,
                corrected = false,
                note = when {
                    asInt == null -> "decoded \"%s\" is not a plain integer".format(reading.text)
                    uncertain -> "uncertain reading (p=%.2f)".format(reading.confidence)
                    else -> null
                }
            ),
            blank = false
        )
    }
}

/**
 * Reads a Persian *text* cell (مبداء / مقصد) and, when a closed vocabulary is
 * configured, snaps the reading to the nearest allowed word -- but only when the
 * raw reading is close enough, so a confidently-wrong or empty reading is
 * surfaced for review rather than forced onto a vocabulary entry.
 */
class TextReader(
    private val engine: TextEngine?,
    /** Line-level reader: a user-trained model when installed, else PaddleOCR. */
    private val paddle: ir.atieh.formocr.pipeline.LineReader? = null
) {

    /** Maximum edit distance that may still be snapped to a vocabulary entry. */
    private val maxSnapDistance = 2

    /** The engine's own confidence has to clear this before snapping. */
    private val minSnapLength = 3

    /**
     * Below this posterior a reading is thrown away instead of exported.
     *
     * The number is the one the specification asks for (0.60).  What it is for:
     * a recogniser asked to read a 14 px Persian date out of a 35 px cell does
     * not return nothing, it returns a *plausible shape* — "S md", "صل ا فا
     * امرد" — and every such reading that reaches the CSV costs a human a lookup
     * against the paper.  An empty cell costs nothing; it is visibly empty.
     *
     * Readings whose engine reports no confidence are kept: "not reported" is
     * not the same claim as "unsure", and deleting unscored text would silently
     * empty every user-trained model that does not score yet.
     */
    private val minConfidence = 0.60f

    data class Result(val value: FieldValue?, val blank: Boolean, val note: String? = null)

    fun read(cell: Gray, column: TableColumn, row: Int, vocabulary: List<String>): Result {
        if (!CellPreparer.hasMeaningfulInk(cell)) return Result(null, blank = true)
        val eng = engine
        // Small crops are enlarged *before* the recogniser: Paddle resizes
        // everything to 48 px of height anyway, and a 35 px row blown up inside
        // that resize makes the rules and margins most of what the net sees.
        val paddleReading = paddle?.readScored(CellUpscaler.forText(cell))
        val paddleRaw = paddleReading?.text
        val raw: String? = paddleRaw ?: if (eng != null) {
            // upscale small cells: Tesseract wants roughly 30 px cap height;
            // and binarise first — Tesseract's LSTM engine reads a clean
            // two-level image far better than a grey one with a shadow.
            val factor = (40.0 / maxOf(8, cell.h)).coerceIn(1.0, 4.0)
            val bin = ImageOps.binariseCell(cell)
            val big = ImageOps.resizeIfNeeded(bin, factor)
            val padded = ImageOps.padWhite(big, 24)
            eng.readLine(padded)
        } else null

        // The gate.  Checked before anything is normalised or snapped, so a
        // discarded reading cannot become a vocabulary match either.
        val confidence = paddleReading?.confidence
        if (raw != null && confidence != null && confidence < minConfidence) {
            AppLog.add(
                "متن خانه دور ریخته شد (اطمینان ${"%.2f".format(confidence)} < " +
                    "${"%.2f".format(minConfidence)}): «$raw»"
            )
            return Result(
                value = null,
                blank = true,
                note = "low-confidence text \"%s\" (p=%.2f) discarded".format(raw, confidence)
            )
        }

        if (raw.isNullOrBlank()) {
            return Result(
                FieldValue(
                    column = column, row = row, raw = "", normalized = "",
                    confidence = Confidence.LOW.threshold, uncertain = true, corrected = false,
                    note = if (eng == null && paddle?.available != true)
                        "text engine unavailable: " + (TextEngine.error ?: "libtesseract not found")
                    else "no text recognised; verify against the image"
                ),
                blank = false
            )
        }
        val norm = PersianText.normalize(raw)
        // Generic column labels carry no semantic type. Matching their text
        // to a place name can silently rewrite a date or unrelated value, so
        // the vocabulary snap is only allowed for typed columns. PaddleOCR
        // readings are eligible too (experiment: snap lifted exact matches
        // 132/284 → 234/284); snapping is capped at [maxSnapDistance] and
        // every snapped cell is flagged in the note for review.
        val best = (if (column.isGeneric) emptyList() else vocabulary)
            .map { it to PersianText.levenshtein(norm, PersianText.normalize(it)) }
            .filter { it.second <= maxSnapDistance }
            .minByOrNull { it.second }

        // Only snap when the reading carries enough evidence to be snapped.
        val snapped = best != null && norm.length >= minSnapLength
        val value = if (snapped) best!!.first else norm
        // This model has not yet been calibrated against the user's handwriting.
        // Keep its readings visible but explicitly require human verification
        // unless the reading snapped onto a known word at edit distance ≤ 1.
        val confident = snapped && best!!.second <= 1
        return Result(
            FieldValue(
                column = column,
                row = row,
                raw = raw,
                normalized = PersianText.normalize(value),
                confidence = if (confident) Confidence.MEDIUM.threshold else Confidence.LOW.threshold,
                uncertain = !confident,
                corrected = false,
                note = when {
                    column.isGeneric -> "generic column; verify value and column against the image"
                    paddleRaw != null && !snapped -> "PaddleOCR reading; verify against the image"
                    !snapped -> "unrecognised text; not matched to a known place"
                    best!!.second > 0 -> "matched to a known place (edit distance ${best!!.second})"
                    else -> null
                }
            ),
            blank = false
        )
    }
}

/**
 * Reads a date cell such as `1405/07/01`.
 *
 * Two readers run, in order, and the failure of one never becomes a guess:
 *
 *  1. [DateSkeleton] -- a structural decode of the writer's 4-2-2 layout
 *     (dot-zeros by size, «۱»/«/» by stroke slant, everything else through the
 *     digit CRNN and a single-character Tesseract, fused by a trust table
 *     measured on the reference page).  This is the path that can read the
 *     hand-written dot-zero dates both engines used to miss.
 *  2. The legacy path below -- Tesseract single line + 8-digit regroup.
 *     Kept as the fallback for date cells that do not segment into the
 *     skeleton (unusual handwriting, partial cells, machine print).
 *
 * Nothing here is ever silently accepted: a decode whose skeleton needed help
 * from an engine is flagged for review, and a cell neither reader can handle
 * is returned as a low-confidence placeholder for the reviewer, never as a
 * guessed value.
 */
class DateReader(
    private val engine: TextEngine?,
    private val recognizer: DigitRecognizer? = null,
    private val singleChar: TextEngine? = null
) {

    /**
     * Does this cell *look* like a date, for a table whose columns have no
     * known type?
     *
     * A generic ruled table gives every column [ColumnKind.TEXT], so a date
     * column in such a scan was read as text and exported blank.  Rather than
     * re-typing columns from their header (unreliable -- the header is hand
     * written here too), the evidence is the cell's own geometry: a date is
     * the only cell on this form that segments into ten slots of 4-2-2 and
     * yields a plausible `YYYY/MM/DD` from its digits alone.
     *
     * The bar is deliberately the same one [DateSkeleton] applies, so a text
     * cell ("فولاد", "کارتکس") cannot pass: it has no ten-component skeleton.
     */
    fun looksLikeDate(cell: Gray): Boolean =
        DateSkeleton.outline(cell)?.let { it.length == 10 && it[4] == '/' && it[7] == '/' } == true

    data class Result(val value: FieldValue?, val note: String? = null)

    fun read(cell: Gray, column: TableColumn, row: Int): Result {
        if (!CellPreparer.hasMeaningfulInk(cell)) {
            return Result(null, "empty cell")
        }
        // ---- structural decode first ------------------------------------
        val decoded = DateSkeleton.decode(cell, recognizer, singleChar)
        if (decoded == null) {
            // Keep the reason in the log: a cell that refuses the skeleton is
            // the one a bug report needs to name, and "no date" on its own does
            // not say whether the crop, the segmentation or the engines failed.
            AppLog.add(
                "تاریخ ردیف $row: ساختار ۴-۲-۲ تشخیص نشد — خوانش خطی قدیمی آزموده شد؛ " +
                    DateSkeleton.diagnose(cell)
            )
        }
        if (decoded != null) {
            AppLog.add("تاریخ ردیف $row: ${decoded.canonical} | ${decoded.trace}")
            return Result(
                FieldValue(
                    column = column, row = row,
                    raw = decoded.canonical,
                    normalized = decoded.canonical,
                    confidence = if (decoded.needsReview) Confidence.LOW.threshold
                    else Confidence.MEDIUM.threshold,
                    uncertain = decoded.needsReview,
                    corrected = false,
                    note = if (decoded.needsReview)
                        "mixed-evidence date; ${decoded.detail}; verify against the image"
                    else "structure decode"
                ),
                null
            )
        }
        val eng = engine ?: return Result(
            FieldValue(
                column = column, row = row, raw = "", normalized = "",
                confidence = Confidence.LOW.threshold, uncertain = true, corrected = false,
                note = "text engine unavailable: " + (TextEngine.error ?: "libtesseract not found")
            ),
            "no text engine"
        )

        // Same upscale and binarise as the text reader: Tesseract wants
        // roughly 30 px cap height, and reads a clean two-level image better
        // than a grey one with a shadow.
        val factor = (40.0 / maxOf(8, cell.h)).coerceIn(1.0, 4.0)
        val bin = ImageOps.binariseCell(cell)
        val big = ImageOps.resizeIfNeeded(bin, factor)
        val padded = ImageOps.padWhite(big, 24)
        val raw = eng.readLine(padded)?.trim().orEmpty()
        if (raw.isEmpty()) {
            return Result(
                FieldValue(
                    column = column, row = row, raw = "", normalized = "",
                    confidence = Confidence.LOW.threshold, uncertain = true, corrected = false,
                    note = "no text recognised in the date cell"
                ),
                "empty reading"
            )
        }

        // Digits only, in one script.  Persian/Arabic digits are folded to Latin
        // so the arithmetic below is over 0-9 regardless of what Tesseract chose.
        val latin = PersianText.digitsToLatin(PersianText.normalize(raw))
        val digits = latin.filter { it in '0'..'9' }
        if (digits.length != 8) {
            return Result(
                FieldValue(
                    column = column, row = row, raw = raw, normalized = "",
                    confidence = Confidence.LOW.threshold, uncertain = true, corrected = false,
                    note = "date reading \"%s\" did not yield 8 digits".format(raw)
                ),
                "wrong digit count ${digits.length}"
            )
        }
        val y = digits.substring(0, 4).toInt()
        val mo = digits.substring(4, 6).toInt()
        val d = digits.substring(6, 8).toInt()
        // A Jalali year is 13xx–14xx on any form printed this century; the
        // check is deliberately wide enough to survive a misread decade but
        // narrow enough to reject a total misread (e.g. a kilometre value
        // landing in this column).
        if (y !in 1300..1450 || mo !in 1..12 || d !in 1..31) {
            return Result(
                FieldValue(
                    column = column, row = row, raw = raw, normalized = "",
                    confidence = Confidence.LOW.threshold, uncertain = true, corrected = false,
                    note = "date out of range: %d/%02d/%02d".format(y, mo, d)
                ),
                "out of range"
            )
        }
        val canonical = "%04d/%02d/%02d".format(y, mo, d)
        // The separators were discarded, so confidence describes the digits
        // only.  A reading is flagged for review when the raw text held anything
        // that is not a digit or a common date separator: that is the signature
        // of Tesseract misreading a stroke, and the reviewer should see it even
        // though the eight digits happened to come out right.
        val messy = raw.any { ch ->
            ch !in '\u06F0'..'\u06F9' && ch !in '0'..'9' &&
                ch != '/' && ch != '-' && ch != '.' && ch != ' '
        }
        return Result(
            FieldValue(
                column = column, row = row, raw = raw, normalized = canonical,
                confidence = if (messy) Confidence.MEDIUM.threshold else Confidence.HIGH.threshold,
                uncertain = messy, corrected = false,
                note = if (messy) "separators were dropped from \"%s\"".format(raw) else null
            ),
            null
        )
    }
}

/**
 * Types the columns of a *generic* table — one the eleven-column template of
 * the work form did not match, because the page had columns cut off or the
 * rules were too small to resolve.
 *
 * A generic table's columns are all [ColumnKind.TEXT], and until now a date
 * column in such a scan was read as text and exported blank.  The evidence for
 * re-typing it is not the printed header (which is handwritten here too) but the
 * cells themselves: a date is the only cell on this form whose ink segments into
 * ten slots of 4-2-2 and yields a plausible `YYYY/MM/DD` from its digits alone
 * ([DateSkeleton.outline], which is exactly what [DateReader.looksLikeDate]
 * tests — `CellReaders` deliberately shares the one bar, so a text cell like
 * "فولاد" cannot pass).
 *
 * Measured on the cropped SnapScanner scan in `samples/`: the template does not
 * fit (5 columns instead of 11), and one generic column still has **32 of 32**
 * cells with date geometry.  Without this step those dates are exported blank;
 * with it they go through the date reader, which is the only reader that can
 * produce the slashes a date needs.
 *
 * The promotion is deliberately conservative and deliberately singular: one
 * column, at least [MIN_CELLS] cells, at least [MIN_SHARE] of them dated, and the
 * page must be a generic table (a typed table already knows where its dates are).
 */
object ColumnTyper {

    /** A column needs this many cells before a majority means anything. */
    const val MIN_CELLS = 5

    /** Share of a column's cells that must look like dates. */
    const val MIN_SHARE = 0.6

    /** The column that was re-typed, and the evidence for it. */
    data class Promotion(val from: TableColumn, val to: TableColumn, val dated: Int, val cells: Int) {
        val share: Double get() = if (cells == 0) 0.0 else dated.toDouble() / cells

        fun describeFa(): String =
            "ستون ${from.labelFa} به تاریخ ارتقا یافت — $dated از $cells سلول ساختار ۴-۲-۲ دارند " +
                "(${(share * 100).toInt()}٪)"
    }

    /**
     * @return the single column to re-type as a date, or null when nothing
     *   qualifies (the common case for a hand-ruled table with no dates in it)
     */
    fun promoteDateColumn(cells: List<CellExtractor.Cell>): Promotion? {
        if (cells.isEmpty()) return null
        if (cells.none { it.column.isGeneric }) return null
        var best: Promotion? = null
        for ((column, list) in cells.groupBy { it.column }) {
            if (!column.isGeneric) continue
            var dated = 0
            for (c in list) {
                if (DateSkeleton.outline(c.image)?.let { it.length == 10 && it[4] == '/' && it[7] == '/' } == true) {
                    dated++
                }
            }
            if (list.size < MIN_CELLS) continue
            val share = dated.toDouble() / list.size
            if (share < MIN_SHARE) continue
            val candidate = Promotion(
                from = column,
                to = TableColumn(column.key, column.labelFa + " (تاریخ)", ColumnKind.DATE),
                dated = dated,
                cells = list.size
            )
            if (best == null || candidate.share > best.share) best = candidate
        }
        return best
    }
}
