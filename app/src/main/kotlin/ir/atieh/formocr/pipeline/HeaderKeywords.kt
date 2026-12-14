package ir.atieh.formocr.pipeline

/** A date always wins; only all three explicit labels identify a header. */
internal object HeaderKeywords {
    fun isHeader(text: String): Boolean {
        val normalized = PersianText.toAsciiDigits(PersianText.normalize(text))
        if (Regex("\\d{4}\\s*[/.-]\\s*\\d{1,2}\\s*[/.-]\\s*\\d{1,2}").containsMatchIn(normalized)) return false
        val words = normalized.replace("أ", "ا").replace("آ", "ا")
            .split(Regex("[^\\p{L}]+"))
        return "ردیف" in words && "تاریخ" in words && words.any { it == "مبداء" || it == "مبدا" }
    }
}
