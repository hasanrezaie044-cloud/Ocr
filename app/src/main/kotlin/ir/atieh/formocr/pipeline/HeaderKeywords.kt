package ir.atieh.formocr.pipeline

/** Missing/invalid dates and empty OCR are never evidence of a header. */
internal object HeaderKeywords {
    fun isHeader(text: String): Boolean {
        val words = PersianText.normalize(text).replace("أ", "ا").replace("آ", "ا")
            .split(Regex("[^\\p{L}]+"))
        return words.any { it in setOf("ردیف", "تاریخ", "مبداء", "مبدا") }
    }
}
