package ir.atieh.formocr.pipeline

/** A camera photograph is not an already-rectified scan merely because preparation returned. */
internal object CaptureAcceptance {
    fun needsReview(rawCapture: Boolean, warped: Boolean, clipped: Boolean): Boolean =
        rawCapture && (!warped || clipped)
}
