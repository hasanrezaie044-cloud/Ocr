package ir.atieh.formocr.pipeline

/** Normalized Levenshtein similarity (not a raw distance threshold). */
object PersianLexicon {
    val places = listOf("اصفهان", "فولاد", "فولاد و بالعکس", "کاوه", "مبارکه", "ذوب آهن",
        "سپاهان", "شیخ", "حکیم", "پردیس", "ماهدشت")
    private fun key(s: String) = PersianText.normalize(s).replace("\u200c", " ").replace(Regex("\\s+"), " ").trim()
    fun similarity(a: String, b: String): Double {
        val x = key(a)
        val y = key(b)
        return if (x.isEmpty() && y.isEmpty()) 1.0 else
            1.0 - PersianText.levenshtein(x, y).toDouble() / maxOf(x.length, y.length, 1)
    }
    fun correct(text: String, vocabulary: List<String> = places): String {
        if (key(text).length < 3) return text
        // Explicit user-confirmed OCR spelling; do not lower the general threshold.
        val comparison = if (key(text) == "فولاد بالکی") "فولاد و بالعکس" else text
        val ranked = vocabulary.distinct().map { it to similarity(comparison, it) }.sortedByDescending { it.second }
        val best = ranked.firstOrNull() ?: return text
        if (best.second <= 0.75 || (ranked.size > 1 && best.second == ranked[1].second)) return text
        return best.first
    }
}
