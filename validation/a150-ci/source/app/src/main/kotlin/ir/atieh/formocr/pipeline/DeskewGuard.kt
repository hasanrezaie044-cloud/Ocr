package ir.atieh.formocr.pipeline

/** A few noisy segments must never rotate an otherwise intact page. */
internal object DeskewGuard {
    fun accepts(lines: Int, angle: Double) = lines >= 5 && angle.isFinite() && kotlin.math.abs(angle) <= 3.0
}
