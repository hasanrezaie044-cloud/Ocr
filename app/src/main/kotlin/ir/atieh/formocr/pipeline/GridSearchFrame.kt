package ir.atieh.formocr.pipeline

/** A translated image frame, not a rescale: all downstream geometry uses it. */
internal object GridSearchFrame {
    const val MARGIN = 20
    fun expand(page: Gray): Gray = ImageOps.padWhite(page, MARGIN)
}
