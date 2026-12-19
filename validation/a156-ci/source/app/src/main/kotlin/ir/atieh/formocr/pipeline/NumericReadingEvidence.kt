package ir.atieh.formocr.pipeline

/** Review-only guard: a mean CTC posterior must not hide a weak emitted digit.
 * Does not correct a value, change its raw text, or claim to detect omitted digits.
 */
internal object NumericReadingEvidence {
    // Same existing review boundary as NumericCellParser; not an acceptance cutoff.
    private const val REVIEW_CONFIDENCE = 0.72f

    fun apply(value: FieldValue?, text: String?, perCharacter: FloatArray?): FieldValue? {
        if (value == null || value.uncertain) return value
        val valid = !text.isNullOrEmpty() && perCharacter != null &&
            perCharacter.size == text.length &&
            perCharacter.all { it.isFinite() && it in 0f..1f }
        val reason = when {
            !valid -> "missing or invalid per-digit confidence; verify raw image"
            perCharacter!!.any { it < REVIEW_CONFIDENCE } ->
                "mean digit confidence hides weak character evidence; verify raw image"
            else -> return value
        }
        return value.copy(uncertain = true,
            note = listOfNotNull(value.note?.takeIf { it.isNotBlank() }, reason).joinToString("; "))
    }
}
