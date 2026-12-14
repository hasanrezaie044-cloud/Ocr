package ir.atieh.formocr.pipeline

/** Column-scoped zero recovery. A genuinely blank cell is not an OCR zero. */
internal object NumericCellParser {
    private val forceEmptyZero = setOf("serial", "toll", "food", "km")
    fun parse(raw: String, confidence: Float, column: TableColumn, row: Int, hasInk: Boolean): FieldValue? {
        if (!column.isNumeric) return null
        val text = PersianText.digitsToLatin(raw.trim())
        val forcedEmpty = column.key in forceEmptyZero && text.isEmpty() && confidence.isFinite() && confidence < .60f
        if (!hasInk && !forcedEmpty) return null
        val zeroAlias = text in setOf(".", "٠", "o", "O", "0") ||
            (text.isEmpty() && confidence.isFinite() && confidence < 0.60f)
        val threshold = if (text.length == 1) 0.30f else 0.40f
        val inferred = zeroAlias && text != "0"
        val accepted = zeroAlias || (confidence >= threshold && text.toLongOrNull() != null)
        val value = if (zeroAlias) "0" else if (accepted) text.toLongOrNull()?.toString().orEmpty() else ""
        return FieldValue(column, row, raw, value, confidence.coerceIn(0f, 1f),
            uncertain = inferred || !accepted || confidence < 0.72f,
            note = when {
                inferred -> "numeric zero inferred from OCR alias/empty low-confidence reading; verify raw image"
                !accepted -> "low-confidence numeric reading; verify raw image"
                confidence < 0.72f -> "uncertain numeric reading; verify raw image"
                else -> null
            })
    }
}
