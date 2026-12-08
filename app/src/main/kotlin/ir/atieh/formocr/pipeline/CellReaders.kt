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
class TextReader(private val engine: TextEngine?) {

    /** Maximum edit distance that may still be snapped to a vocabulary entry. */
    private val maxSnapDistance = 2

    /** The engine's own confidence has to clear this before snapping. */
    private val minSnapLength = 3

    data class Result(val value: FieldValue?, val blank: Boolean, val note: String? = null)

    fun read(cell: Gray, column: TableColumn, row: Int, vocabulary: List<String>): Result {
        if (!CellPreparer.hasMeaningfulInk(cell)) return Result(null, blank = true)
        val eng = engine
        val raw: String? = if (eng != null) {
            // upscale small cells: Tesseract wants roughly 30 px cap height;
            // and binarise first — Tesseract's LSTM engine reads a clean
            // two-level image far better than a grey one with a shadow.
            val factor = (40.0 / maxOf(8, cell.h)).coerceIn(1.0, 4.0)
            val bin = ImageOps.binariseCell(cell)
            val big = ImageOps.resizeIfNeeded(bin, factor)
            val padded = ImageOps.padWhite(big, 24)
            eng.readLine(padded)
        } else null

        if (raw.isNullOrBlank()) {
            return Result(
                FieldValue(
                    column = column, row = row, raw = "", normalized = "",
                    confidence = Confidence.LOW.threshold, uncertain = true, corrected = false,
                    note = if (eng == null)
                        "text engine unavailable: " + (TextEngine.error ?: "libtesseract not found")
                    else "no text recognised; verify against the image"
                ),
                blank = false
            )
        }
        val norm = PersianText.normalize(raw)
        val best = vocabulary
            .map { it to PersianText.levenshtein(norm, PersianText.normalize(it)) }
            .filter { it.second <= maxSnapDistance }
            .minByOrNull { it.second }

        // Only snap when the reading carries enough evidence to be snapped.
        val snapped = best != null && norm.length >= minSnapLength
        val value = if (snapped) best!!.first else norm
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
 * Reads a printed date cell such as `1405/07/01`.
 *
 * The digit network cannot do this job: it emits one of ten Persian digits and
 * has no way to produce a separator, so an all-digit reading can never satisfy
 * the `YYYY/MM/DD` shape the rest of the pipeline expects.  Every date on every
 * page was therefore empty.
 *
 * Tesseract reads the printed slashes, but it is not reliable about them on a
 * small cell -- it drops them, reads them as `1`, or as `/` vs `|` depending on
 * the render.  Rather than trust the separators, the eight digits are extracted
 * and regrouped: a Persian date on this form is always 4-2-2, so the digits are
 * what matter and the punctuation is discarded.
 *
 * The reading is only accepted when it has exactly the eight digits and forms a
 * plausible date; anything else is left uncertain for the reviewer instead of
 * being guessed at.
 */
class DateReader(private val engine: TextEngine?) {

    data class Result(val value: FieldValue?, val note: String? = null)

    fun read(cell: Gray, column: TableColumn, row: Int): Result {
        if (!CellPreparer.hasMeaningfulInk(cell)) {
            return Result(null, "empty cell")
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
