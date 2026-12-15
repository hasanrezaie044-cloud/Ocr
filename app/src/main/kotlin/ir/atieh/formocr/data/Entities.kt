package ir.atieh.formocr.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One scanned form.
 *
 * The OCR output is immutable once written.  Human corrections live in a
 * *separate* column ([corrections]) so that the evaluation never accidentally
 * measures corrected data, and so that "what the machine read" can always be
 * recovered for diagnostics.  This is the single most important schema
 * decision in the app.
 */
@Entity(
    tableName = "records",
    indices = [Index("capturedAt"), Index("monthKey")]
)
data class Record(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,

    /** When the page was scanned (device clock, millis). */
    val capturedAt: Long,

    /** Jalali month of the *form*, e.g. "1405/05", used for grouping/search. */
    val monthKey: String? = null,

    /** Sheet/page number printed on the form, kept verbatim. */
    val pageLabel: String? = null,

    /**
     * User-given name for this scan ("بیمهٔ درمان — آذر").
     *
     * Separate from [pageLabel] on purpose: the printed label is OCR output and
     * must stay reproducible, while the title is the user's own word and is
     * what the list shows first.
     */
    val title: String? = null,

    /** Driver name as printed, if read. */
    val account: String? = null,

    /** Number of table rows the engine found. */
    val rowCount: Int = 0,

    /** Path (relative to filesDir) of the stored page photograph. */
    val imagePath: String? = null,

    /** Grid confidence 0..1 from the detector. */
    val gridConfidence: Float = 0f,

    /** Free-form engine notes (missing models, low confidence warnings). */
    val engineNotes: String? = null,

    /** Which digit model produced this record, for reproducibility. */
    val modelTag: String? = null,

    /** Human-authored corrections, JSON {rowKey: {col: value}}. */
    @ColumnInfo(name = "corrections")
    val corrections: String = "{}"
)

/**
 * One recognised cell.
 *
 * [rawText] is exactly what the engine emitted and is never overwritten.
 * [correctedText] is only written by the reviewer UI.
 * A single row of a form is grouped by [rowIndex]; [columnKey] matches
 * `TableColumn.key` (work-form columns and generic `cN` keys).
 */
@Entity(
    tableName = "cells",
    foreignKeys = [
        ForeignKey(
            entity = Record::class,
            parentColumns = ["id"],
            childColumns = ["recordId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("recordId"), Index(value = ["recordId", "rowIndex", "columnKey"], unique = true)]
)
data class Cell(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val recordId: Long,
    val rowIndex: Int,
    val columnKey: String,

    /** Exactly what the OCR produced. */
    val rawText: String,
    /** Persian-normalised OCR output, for display and comparison. */
    val normalizedText: String,
    /** 0..1 posterior or heuristic score. */
    val confidence: Float,
    /** True when the engine wants a human to look at this cell. */
    val uncertain: Boolean,
    /** Optional reviewer-facing explanation. */
    val note: String? = null,

    /** Human correction; null means "no correction was made". */
    val correctedText: String? = null,
    /** Wall clock of the correction, for auditing. */
    val correctedAt: Long? = null,

    /**
     * Where the cell sits on the stored page image, in image pixels, or null
     * when the record predates geometry being stored.  Lets the review UI draw
     * an honest locator box instead of inventing one.
     */
    val cellLeft: Int? = null,
    val cellTop: Int? = null,
    val cellRight: Int? = null,
    val cellBottom: Int? = null,
    /** Full row's grid intersection, not the OCR text or merged-cell bounds. */
    val rowLeft: Int? = null,
    val rowTop: Int? = null,
    val rowRight: Int? = null,
    val rowBottom: Int? = null,
    val rawYear: Int? = null,
    val correctedYear: Int? = null,
    val suggestedDate: String? = null,
    val ocrConfidence: Float? = null,
    /** Original measured grid data-row identity, independent of UI sorting. */
    val gridRowIndex: Int? = null
) {
    /** The value that should be displayed and exported. */
    val effectiveText: String get() = correctedText ?: if(columnKey == "date" &&
        normalizedText.isNotBlank() && rawText.isNotBlank() && (ocrConfidence ?: confidence) < .7f) rawText else normalizedText
    val needsReview: Boolean get() = uncertain && !wasCorrected
    val wasCorrected: Boolean get() = correctedText != null
}
