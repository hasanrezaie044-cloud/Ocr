package ir.atieh.formocr.pipeline

/** Explicit header year/month context only; never hardcode a year or change raw OCR. */
internal object HeaderYearCorrection {
    private const val YEAR = "(1[34]\\d{2})(?!\\d)"
    private const val MONTH = "(0?[1-9]|1[0-2])(?!\\d)"
    private const val SEP = "\\s*[/.-]\\s*"
    private val monthShape = Regex("(?<!\\d)$YEAR$SEP$MONTH(?!\\s*[/.-])")
    // A full date is not evidence of an operating month. Mask it before looking
    // for yyyy/mm so a report's day cannot be silently dropped by prefix matching.
    private val fullDate = Regex("(?<!\\d)$YEAR$SEP$MONTH$SEP\\d+")
    private val reportMonth = Regex("تاریخ\\s*(?:گزارش|صدور)\\s*[:：]?\\s*$YEAR$SEP$MONTH")
    private val months = listOf("فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور", "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند")

    fun context(headerText: String): Pair<Int, Int>? {
        val ascii = PersianText.toAsciiDigits(PersianText.normalize(headerText))
            .replace('／', '/').replace('٫', '/')
        val operating = reportMonth.replace(fullDate.replace(ascii, " "), " ")
        val contexts = monthShape.findAll(operating)
            .map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }.toMutableList()
        // Preserve explicit labelled headers, but never pair the first of
        // several conflicting years/months or borrow a year from a report date.
        val years = Regex("سال\\s*[:：]?\\s*$YEAR").findAll(operating)
            .map { it.groupValues[1].toInt() }.toSet()
        val namedMonths = months.mapIndexedNotNull { index, name ->
            (index + 1).takeIf { Regex("(?:^|[^\\p{L}])$name(?:$|[^\\p{L}])").containsMatchIn(operating) }
        }.toSet()
        val numberedMonths = Regex("ماه\\s*[:：]?\\s*$MONTH").findAll(operating)
            .map { it.groupValues[1].toInt() }.toSet()
        val labelledMonths = namedMonths + numberedMonths
        if (years.size > 1 || labelledMonths.size > 1) return null
        if (years.size == 1 && labelledMonths.size == 1) contexts += years.single() to labelledMonths.single()
        // The supplied form says "در آبان ماه ۱۴۰۵", without a "سال" label.
        // Bind the year locally to that operating-month phrase, not a remote date.
        for ((index, name) in months.withIndex()) {
            val phrase = Regex("(?:^|[^\\p{L}])$name\\s+ماه\\s*[:：]?\\s*(?:سال\\s*)?$YEAR")
            contexts += phrase.findAll(operating).map { it.groupValues[1].toInt() to (index + 1) }
        }
        val ranked = contexts.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
        if (ranked.isEmpty() || (ranked.size > 1 && ranked[0].value <= contexts.size / 2)) return null
        return ranked.first().key
    }

    /** Compatibility entry point for explicit-header corrections. */
    fun apply(rows: MutableList<FormRow>, headerText: String): Int =
        context(headerText)?.let { DateReconciler.run(rows, headerText).corrected } ?: 0
}
