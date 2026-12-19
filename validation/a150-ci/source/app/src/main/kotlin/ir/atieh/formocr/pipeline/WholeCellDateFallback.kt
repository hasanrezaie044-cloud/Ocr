package ir.atieh.formocr.pipeline

/** Only unambiguous eight-digit whole-cell readings can become dates; never infer a day. */
internal object WholeCellDateFallback {
    data class Result(val raw: String, val canonical: String?, val attempts: List<String>, val doubled: Boolean)
    fun canonical(raw: String): String? {
        val digits = PersianText.toAsciiDigits(raw.trim())
        if(!Regex("[0-9]{8}").matches(digits)) return null
        return PersianText.parseJalaliDate(digits.take(4) + "/" + digits.substring(4,6) + "/" + digits.takeLast(2))?.let { PersianText.toAsciiDigits(it) }
    }
    fun read(cell: Gray, recognize: (Gray) -> String?): Result {
        val first = recognize(cell).orEmpty()
        canonical(first)?.let { return Result(first, it, listOf(first), false) }
        val second = recognize(ImageOps.resizeIfNeeded(cell, 2.0)).orEmpty()
        return Result(second.ifEmpty { first }, canonical(second), listOf(first, second), true)
    }
}
