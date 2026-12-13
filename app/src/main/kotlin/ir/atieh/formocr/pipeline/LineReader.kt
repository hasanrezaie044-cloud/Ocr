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
}
