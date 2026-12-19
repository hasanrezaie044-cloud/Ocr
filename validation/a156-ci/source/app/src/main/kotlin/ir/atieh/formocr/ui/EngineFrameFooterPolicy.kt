package ir.atieh.formocr.ui

/** Dialog insets may be consumed/zero on OEM edge-to-edge windows.
 * Reserve at least 80dp below the footer even in that case. The image viewport
 * gives up this space; buttons must never give it up. No OCR pixels are changed.
 */
internal object EngineFrameFooterPolicy {
    const val MIN_BOTTOM_DP = 80f
    fun extraBottomDp(reportedSafeBottomDp: Float): Float {
        val safe = reportedSafeBottomDp.takeIf { it.isFinite() && it >= 0f } ?: 0f
        return (MIN_BOTTOM_DP-safe).coerceAtLeast(0f)
    }
}
