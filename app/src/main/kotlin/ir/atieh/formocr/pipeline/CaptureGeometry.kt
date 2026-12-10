package ir.atieh.formocr.pipeline

import kotlin.math.abs

/**
 * Maps geometry measured on the live analysis frame onto the still capture.
 *
 * This is the piece that was missing, and the device log says exactly how it
 * failed: analysis frames arrive at **1088×1088** while the still is
 * **4080×3060**.  Those two images do not cover the same field of view, so the
 * old code simply refused the mapping (`if (|arFrame - arCapture| > 0.02)
 * return null`) and every capture was detected again from scratch — the preview
 * promised a lock, the still ignored it, and a capture whose own detection then
 * failed fell back to a crop of the bright blob.
 *
 * Two relationships are possible, and which one holds is a property of the
 * device, not of the app:
 *
 *  * **same field, different shape** — the analysis stream was resampled to its
 *    own aspect ratio and covers the whole sensor frame.  Then a plain scale
 *    applies (`sameField`).
 *  * **centre crop** — the analysis stream shows the middle of the sensor frame.
 *    Then the capture is wider (or taller) than the analysis by a known amount
 *    that follows from the two aspect ratios (`centreCrop`).
 *
 * The app cannot ask CameraX which happened, so it does not pretend to know:
 * it maps with the centre-crop model (the one CameraX uses when a requested
 * resolution cannot be matched) and hands the result to [PageLocator], which
 * validates it with a brightness step and corner refinement.  A wrong guess is
 * therefore *rejected*, not used — and the log records which model produced a
 * mapping that survived.
 */
object CaptureGeometry {

    enum class Model { SAME_FIELD, CENTRE_CROP, CENTRE_CROP_HEIGHT }

    data class Mapping(val model: Model, val noteFa: String)

    /**
     * Map a quad from analysis-frame coordinates to capture coordinates.
     *
     * Returns null only for degenerate input (zero-sized frame or capture).
     * Validation of the resulting quad is the caller's job.
     */
    fun mapFrameQuad(
        qx: FloatArray,
        qy: FloatArray,
        frameW: Int,
        frameH: Int,
        captureW: Int,
        captureH: Int
    ): Pair<DocumentDetector.Quad, Mapping>? {
        if (frameW <= 0 || frameH <= 0 || captureW <= 0 || captureH <= 0) return null
        if (qx.size != 4 || qy.size != 4) return null
        val arFrame = frameW.toDouble() / frameH
        val arCapture = captureW.toDouble() / captureH

        if (abs(arFrame - arCapture) <= 0.02) {
            val sx = captureW.toFloat() / frameW
            val sy = captureH.toFloat() / frameH
            return DocumentDetector.Quad(
                FloatArray(4) { (qx[it] * sx).coerceIn(0f, captureW - 1f) },
                FloatArray(4) { (qy[it] * sy).coerceIn(0f, captureH - 1f) }
            ) to Mapping(Model.SAME_FIELD, "نگاشت ساده (نسبت یکسان)")
        }

        if (arFrame < arCapture) {
            // The analysis frame is narrower than the capture: it is the middle
            // vertical band of it.  Its full-width equivalent at the capture's
            // height is `captureH * arFrame`; the rest is cropped away.
            val fullW = captureH.toDouble() * arFrame
            val x0 = (captureW - fullW) / 2.0
            val kx = fullW / frameW
            val ky = captureH.toDouble() / frameH
            return DocumentDetector.Quad(
                FloatArray(4) { (x0 + qx[it] * kx).toFloat().coerceIn(0f, captureW - 1f) },
                FloatArray(4) { (qy[it] * ky).toFloat().coerceIn(0f, captureH - 1f) }
            ) to Mapping(Model.CENTRE_CROP, "نگاشت برش مرکزی افقی")
        }

        // Analysis is wider than the capture: the middle horizontal band.
        val fullH = captureW.toDouble() / arFrame
        val y0 = (captureH - fullH) / 2.0
        val kx = captureW.toDouble() / frameW
        val ky = fullH / frameH
        return DocumentDetector.Quad(
            FloatArray(4) { (qx[it] * kx).toFloat().coerceIn(0f, captureW - 1f) },
            FloatArray(4) { (y0 + qy[it] * ky).toFloat().coerceIn(0f, captureH - 1f) }
        ) to Mapping(Model.CENTRE_CROP_HEIGHT, "نگاشت برش مرکزی عمودی")
    }

    /** Human-readable line for the event log: the numbers that decide the model. */
    fun describe(frameW: Int, frameH: Int, captureW: Int, captureH: Int): String =
        "نگاشت کادر: تحلیل=${frameW}x$frameH عکس=${captureW}x$captureH " +
            "(نسبت ${"%.3f".format(frameW.toDouble() / frameH)} در برابر " +
            "${"%.3f".format(captureW.toDouble() / captureH)})"
}
