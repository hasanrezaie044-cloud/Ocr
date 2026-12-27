package ir.atieh.formocr.pipeline

// The branches of a nested sealed class are not brought into scope by a
// typealias, so import them explicitly; the `when` matches below are then
// exhaustive and need no else.
import ir.atieh.formocr.pipeline.PersianText.ParseResult
import ir.atieh.formocr.pipeline.PersianText.ParseResult.Ambiguous
import ir.atieh.formocr.pipeline.PersianText.ParseResult.Failed
import ir.atieh.formocr.pipeline.PersianText.ParseResult.Ok

/**
 * Turns raw per-cell readings into typed field values.
 *
 * The rules encoded here come from the printed form itself:
 *
 *  * the date column is a Jalali date `YYYY/MM/DD` written in Persian digits;
 *  * the money columns (سری/عوارض/هتل/غذا) hold toman amounts, large integers;
 *  * کیلومتر and ساعات hold small integers;
 *  * مبداء and مقصد hold a place name from a closed set.
 *
 * Nothing is inferred.  If a value does not satisfy its column's rule it is
 * kept as raw text with LOW confidence and flagged, never "repaired".
 */
object FieldParser {

    /** Plausible Jalali years for a modern printed form. */
    private val YEAR_RANGE = 1300..1450

    fun parse(column: TableColumn, row: Int, raw: String): FieldValue {
        val norm = PersianText.normalize(raw)
        return when (column.kind) {
            ColumnKind.DATE -> parseDate(column, row, raw, norm)
            ColumnKind.INTEGER -> parseInt(column, row, raw, norm)
            ColumnKind.AMOUNT -> parseAmount(column, row, raw, norm)
            ColumnKind.IDENTIFIER -> parseIdentifier(column, row, raw, norm)
            ColumnKind.TEXT -> FieldValue(
                column = column, row = row, raw = raw, normalized = norm,
                confidence = Confidence.MEDIUM.threshold, uncertain = false, corrected = false
            )
        }
    }

    private fun parseIdentifier(column: TableColumn, row: Int, raw: String, norm: String): FieldValue {
        val digits = PersianText.digitsToLatin(norm)
        if (digits.isEmpty() || digits.any { it !in '0'..'9' }) {
            return FieldValue(
                column, row, raw, norm, Confidence.LOW.threshold, uncertain = true, corrected = false,
                note = "identifier must contain digits only"
            )
        }
        return FieldValue(
            column, row, raw, PersianText.toPersianDigits(digits),
            Confidence.MEDIUM.threshold, uncertain = false, corrected = false
        )
    }

    private fun parseDate(column: TableColumn, row: Int, raw: String, norm: String): FieldValue {
        val digits = PersianText.digitsToLatin(norm)
        val m = Regex("""(\d{4})\s*[/\-.]\s*(\d{1,2})\s*[/\-.]\s*(\d{1,2})""").find(digits)
        if (m == null) {
            return FieldValue(
                column, row, raw, norm, Confidence.LOW.threshold, uncertain = true, corrected = false,
                note = "not a YYYY/MM/DD date"
            )
        }
        val y = m.groupValues[1].toIntOrNull() ?: return invalid(column, row, raw, norm)
        val mo = m.groupValues[2].toIntOrNull() ?: return invalid(column, row, raw, norm)
        val d = m.groupValues[3].toIntOrNull() ?: return invalid(column, row, raw, norm)
        if (y !in YEAR_RANGE || mo !in 1..12 || d !in 1..31) {
            return FieldValue(
                column, row, raw, norm, Confidence.LOW.threshold, uncertain = true, corrected = false,
                note = "date out of range: $y/$mo/$d"
            )
        }
        val canonical = "%04d/%02d/%02d".format(y, mo, d)
        return FieldValue(
            column, row, raw, canonical, Confidence.MEDIUM.threshold, uncertain = false, corrected = false
        )
    }

    private fun parseInt(column: TableColumn, row: Int, raw: String, norm: String): FieldValue {
        val p = PersianText.parseInt(norm)
        return when (p) {
            is ParseResult.Ok -> FieldValue(
                column, row, raw, p.value.toString(), Confidence.MEDIUM.threshold,
                uncertain = false, corrected = false
            )
            is ParseResult.Ambiguous -> FieldValue(
                column, row, raw, p.value.toString(), Confidence.LOW.threshold,
                uncertain = true, corrected = false,
                note = p.reason
            )
            is ParseResult.Failed -> FieldValue(
                column, row, raw, norm, Confidence.LOW.threshold, uncertain = true, corrected = false,
                note = p.reason
            )
        }
    }

    private fun parseAmount(column: TableColumn, row: Int, raw: String, norm: String): FieldValue {
        val cleaned = norm.replace("٬", "").replace(",", "").replace("٫", ".").trim()
        val p = PersianText.parseInt(cleaned)
        val v = when (p) {
            is ParseResult.Ok -> p.value
            is ParseResult.Ambiguous -> p.value
            is ParseResult.Failed -> null
        }
        if (v == null) {
            return FieldValue(
                column, row, raw, norm, Confidence.LOW.threshold, uncertain = true, corrected = false,
                note = "not a plain amount"
            )
        }
        val uncertain = p is ParseResult.Ambiguous
        return FieldValue(
            column, row, raw,
            PersianText.groupThousands(v),
            if (uncertain) Confidence.LOW.threshold else Confidence.MEDIUM.threshold,
            uncertain = uncertain, corrected = false,
            note = (p as? ParseResult.Ambiguous)?.reason
        )
    }

    private fun invalid(column: TableColumn, row: Int, raw: String, norm: String) = FieldValue(
        column, row, raw, norm, Confidence.LOW.threshold, uncertain = true, corrected = false,
        note = "unparseable date"
    )
}
