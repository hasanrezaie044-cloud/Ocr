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

    /**
     * A blank cell is a legitimate value on this form, but only when the cell
     * really is empty.  [CellPreparer.inkFraction] is measured against the
     * background so a shadow does not read as ink.
     */
    private val blankInkFraction = 0.004

    data class Result(
        val value: FieldValue?,
        val blank: Boolean,
        val note: String? = null
    )

    fun read(cell: Gray, column: Column, row: Int): Result {
        val ink = CellPreparer.inkFraction(cell)
        if (ink < blankInkFraction) {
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

    fun read(cell: Gray, column: Column, row: Int, vocabulary: List<String>): Result {
        val ink = CellPreparer.inkFraction(cell)
        if (ink < 0.004) return Result(null, blank = true)
        val eng = engine
        val raw: String? = if (eng != null) {
            // upscale small cells: Tesseract wants roughly 30 px cap height
            val factor = (40.0 / maxOf(8, cell.h)).coerceIn(1.0, 4.0)
            val big = ImageOps.resizeIfNeeded(cell, factor)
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
