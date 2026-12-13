package ir.atieh.formocr.pipeline

/**
 * Anything that can read one line of text out of a prepared cell.
 *
 * The pipeline had exactly one implementation ([PaddleTextRecognizer]) and its
 * type was hard-coded everywhere.  A model trained on this form's handwriting is
 * a second implementation of the *same* contract, so the contract is now a type:
 * a user-trained ONNX line reader can be swapped in without touching a single
 * call site, and the fallback chain (user model -> Paddle -> Tesseract) stays
 * readable.
 */
interface LineReader {

    /** False when the model failed to load; callers then try the next reader. */
    val available: Boolean

    /** Human-readable name for the diagnostics screen. */
    val label: String

    /** One reading of one cell, or null when this reader has no opinion. */
    fun readLine(cell: Gray): String?

    /**
     * The same reading, with the engine's own confidence.
     *
     * A recogniser that hallucinates is not lying on purpose: at 14 px of print
     * and 29 % contrast it has nothing to go on, and its output is a plausible
     * shape rather than a reading.  The posterior is the only thing that tells
     * the two apart, so it travels with the text.
     *
     * [confidence] is null when the engine does not report one — that is a
     * different claim from 0.0, and the caller keeps the text in that case
     * rather than deleting readings it cannot score.
     */
    fun readScored(cell: Gray): Scored? = readLine(cell)?.let { Scored(it, null) }

    /** Text plus the posterior behind it, in 0..1, or null for "not reported". */
    data class Scored(val text: String, val confidence: Float?)
}
