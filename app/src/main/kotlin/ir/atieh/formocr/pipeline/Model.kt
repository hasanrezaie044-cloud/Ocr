package ir.atieh.formocr.pipeline

/**
 * Logical columns of the Atieh Ta'avon Sepahan work-hour / vehicle-operation
 * form, in page order from the left edge of the sheet to the right edge.
 *
 * The real form prints the columns right-to-left (Persian reading order):
 *
 *   ردیف | تاریخ | مبداء | مقصد | کیلومتر | ساعات در اختیار |
 *   عوارض بزرگراه | هتل | غذا | عوارض | سری
 *
 * i.e. `ردیف` is the right-most column and `سری` the left-most.  Keeping the
 * enum in *page* order (left -> right) matches the geometry produced by the
 * grid detector.
 */
enum class Column(val key: String, val labelFa: String, val kind: ColumnKind) {
    SERIAL("serial", "سری", ColumnKind.AMOUNT),
    TOLL("toll", "عوارض", ColumnKind.AMOUNT),
    FOOD("food", "غذا", ColumnKind.AMOUNT),
    HOTEL("hotel", "هتل", ColumnKind.AMOUNT),
    HIGHWAY("highway", "عوارض بزرگراه", ColumnKind.AMOUNT),
    HOURS("hours", "ساعات در اختیار", ColumnKind.INTEGER),
    KM("km", "کیلومتر", ColumnKind.INTEGER),
    DEST("dest", "مقصد", ColumnKind.TEXT),
    ORIGIN("origin", "مبداء", ColumnKind.TEXT),
    DATE("date", "تاریخ", ColumnKind.DATE),
    ROWNUM("rownum", "ردیف", ColumnKind.INTEGER);

    companion object {
        /** All columns, page order left -> right. */
        val LTR: List<Column> = entries.toList()

        /** All columns, reading order (the way a Persian reviewer expects). */
        val RTL: List<Column> = entries.toList().reversed()

        fun fromKey(k: String): Column? = entries.firstOrNull { it.key == k }

        /** Columns whose values are numbers (get digit-only recognition). */
        val NUMERIC: Set<Column> = entries.filter {
            it.kind == ColumnKind.INTEGER || it.kind == ColumnKind.AMOUNT
        }.toSet()
    }
}

enum class ColumnKind { INTEGER, AMOUNT, TEXT, DATE }

/** Confidence bands the UI uses to decide how to colour a cell. */
enum class Confidence(val threshold: Float, val labelFa: String) {
    HIGH(0.80f, "مطمئن"),
    MEDIUM(0.55f, "احتمالی"),
    LOW(0.0f, "نامطمئن");

    /** Alias kept for the UI layer, which reads more naturally as `min`. */
    val min: Float get() = threshold

    companion object {
        fun of(score: Float): Confidence = when {
            score >= HIGH.threshold -> HIGH
            score >= MEDIUM.threshold -> MEDIUM
            else -> LOW
        }
    }
}

/**
 * One recognised table cell.
 *
 * [raw] is exactly what the engine produced (never rewritten).
 * [normalized] is the Persian-normalised reading used for display/compare.
 * [confidence] is the engine posterior when available; otherwise a heuristic
 * score derived from the pre-processing diagnostics.
 */
data class FieldValue(
    val column: Column,
    val row: Int,
    val raw: String,
    val normalized: String,
    val confidence: Float,
    val uncertain: Boolean = false,
    /** Set when a human corrected the value; [raw] keeps the OCR original. */
    val corrected: Boolean = false,
    /** Optional per-character note for the reviewer UI. */
    val note: String? = null
) {
    val band: Confidence get() = Confidence.of(confidence)

    /** Numeric reading of the value, when the column is numeric and it parses. */
    fun asLong(): Long? = when (val r = PersianText.parseInt(normalized)) {
        is PersianText.ParseResult.Ok -> r.value
        is PersianText.ParseResult.Ambiguous -> r.value
        is PersianText.ParseResult.Failed -> null
    }

    fun asDate(): String? = PersianText.parseJalaliDate(normalized)
}

/** A fully extracted row of the form. */
data class FormRow(
    val index: Int,
    val fields: Map<Column, FieldValue>
) {
    operator fun get(c: Column): FieldValue? = fields[c]
    val uncertainCount: Int get() = fields.values.count { it.uncertain }

    /** Alias used by the pipeline when building rows. */
    val values: Map<Column, FieldValue> get() = fields
}

/** The header block (company, driver, car, month, page numbers). */
data class FormHeader(
    val company: String = "شرکت آتیه تعاون سپاهان",
    val reportDate: String? = null,
    val account: String? = null,
    val driverCode: String? = null,
    val carPlate: String? = null,
    val month: String? = null,
    val page: String? = null
)

/** The summary / footer block (totals that the form itself prints). */
data class FormTotals(
    val km: Long? = null,
    val hours: Long? = null,
    /** Extra footer labels that were read, kept verbatim for the reviewer. */
    val footer: Map<String, String> = emptyMap()
)

/**
 * Result of one OCR run over one page.
 *
 * [geometry] carries the detected grid so the UI can draw the cell boxes over
 * the original image while the reviewer compares values.
 */
data class FormDocument(
    val imageWidth: Int,
    val imageHeight: Int,
    val header: FormHeader,
    val rows: List<FormRow>,
    val totals: FormTotals,
    val geometry: FormGeometry,
    val meta: OcrMeta
)

/** Grid geometry: outer polygon plus the detected rule positions. */
data class FormGeometry(
    val tableLeft: Int,
    val tableRight: Int,
    val tableTop: Int,
    val tableBottom: Int,
    val columnBounds: List<Int>,      // size = columns + 1
    val columns: List<Column>,
    val rowTops: List<Int>,           // size = rows + 1
    /** Per-cell rectangles for the reviewer overlay, in extraction order. */
    val cells: List<CellRect> = emptyList()
) {
    fun columnAt(x: Int): Int =
        columnBounds.indexOfLast { it <= x }.coerceIn(0, columns.size - 1)
}

data class CellRect(val left: Float, val top: Float, val right: Float, val bottom: Float)

/** Everything the pipeline knows about how the image was produced. */
data class OcrMeta(
    val engine: String,
    val digitModel: String,
    val textModel: String,
    val gridConfidence: Float,
    val uncertainFields: Int,
    val totalFields: Int,
    val durationMillis: Long,
    /** Free-form warnings, e.g. a missing model file, surfaced in the UI. */
    val notes: List<String> = emptyList()
)
