package ir.atieh.formocr.pipeline

/** Explicit header year/month context only; never hardcode a year or change raw OCR. */
internal object HeaderYearCorrection {
    private val monthShape = Regex("(?<!\\d)(1[34]\\d{2})\\s*[/.-]\\s*(0?[1-9]|1[0-2])(?!\\d)")
    fun context(headerText: String): Pair<Int, Int>? {
        val ascii = PersianText.toAsciiDigits(PersianText.normalize(headerText))
            .replace('／', '/').replace('٫', '/')
        val contexts = monthShape.findAll(ascii)
            .map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }.toMutableList()
        // Printed headers may separate year/month into labelled fields rather than yyyy/mm.
        val labelledYear = Regex("سال\\s*[:：]?\\s*(1[34]\\d{2})").find(ascii)?.groupValues?.get(1)?.toIntOrNull()
        val labelledMonth = Regex("ماه\\s*[:：]?\\s*(0?[1-9]|1[0-2])(?!\\d)").find(ascii)?.groupValues?.get(1)?.toIntOrNull()
            ?: listOf("فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور", "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند")
                .indexOfFirst { Regex("(?:^|[^\\p{L}])" + it + "(?:$|[^\\p{L}])").containsMatchIn(ascii) }.takeIf { it >= 0 }?.plus(1)
        if (labelledYear != null && labelledMonth != null) contexts += labelledYear to labelledMonth
        val ranked = contexts.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
        if (ranked.isEmpty() || (ranked.size > 1 && ranked[0].value <= contexts.size / 2)) return null
        return ranked.first().key
    }

    /** Compatibility entry point for explicit-header corrections. */
    fun apply(rows: MutableList<FormRow>, headerText: String): Int =
        context(headerText)?.let { DateReconciler.correct(rows, it) } ?: 0
}
