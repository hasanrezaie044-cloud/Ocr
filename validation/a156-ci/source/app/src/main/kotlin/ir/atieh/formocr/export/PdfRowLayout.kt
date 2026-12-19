package ir.atieh.formocr.export

/** PDF point geometry only: never resizes the scanned image or changes cell data. */
internal object PdfRowLayout {
    data class Placement(val baseline: Float, val textScale: Float)

    fun place(top: Float, height: Float, fontTop: Float, fontBottom: Float): Placement {
        require(listOf(top, height, fontTop, fontBottom).all { it.isFinite() })
        require(height > 2f && fontBottom > fontTop)
        val padding = 1f
        val fontHeight = fontBottom - fontTop
        val scale = minOf(1f, (height - 2 * padding) / fontHeight)
        val baseline = top + (height - fontHeight * scale) / 2f - fontTop * scale
        return Placement(baseline, scale)
    }
}
