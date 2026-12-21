package ir.atieh.formocr.pipeline

/** Extract accounting-period evidence, never a prefix of an issue/report date. */
internal object HeaderYearCorrection {
    data class Evidence(val period: Pair<Int, Int>?, val ambiguous: Boolean)

    private val completeDate = Regex("(?<!\\d)1[34]\\d{2}\\s*[/.-]\\s*\\d{1,2}\\s*[/.-]\\s*\\d{1,2}(?!\\d)")
    private val periodShape = Regex("(?<!\\d)(1[34]\\d{2})\\s*[/.-]\\s*(0?[1-9]|1[0-2])(?!\\d)")
    private val yearShape = Regex("(?<!\\d)(1[34]\\d{2})(?!\\d)")
    private val labelledYear = Regex("سال\\s*[:：]?\\s*(1[34]\\d{2})(?!\\d)")
    private val labelledMonth = Regex("ماه\\s*[:：]?\\s*(0?[1-9]|1[0-2])(?!\\d)")
    private val monthNames = listOf("فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور", "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند")

    fun evidence(headerText: String): Evidence {
        val ascii = PersianText.toAsciiDigits(PersianText.normalize(headerText))
            .replace('／', '/').replace('٫', '/')
        // Discard the WHOLE date, including its year, before interpreting fields.
        // A date printed beside a named month is not evidence for that month's year.
        val header = completeDate.replace(ascii, " ")
        val periods = periodShape.findAll(header)
            .map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }.toMutableSet()
        val years = labelledYear.findAll(header).map { it.groupValues[1].toInt() }.toSet()
        val months = labelledMonth.findAll(header).map { it.groupValues[1].toInt() }.toMutableSet()
        monthNames.forEachIndexed { index, name ->
            if (Regex("(?:^|[^\\p{L}])" + name + "(?:$|[^\\p{L}])").containsMatchIn(header)) months += index + 1
        }
        // Overlapping bands and two engines can repeat one word many times.
        // Unique conflicting candidates require review, not a frequency vote.
        if (years.size > 1 || months.size > 1) return Evidence(null, true)
        val candidateYears = years.ifEmpty { yearShape.findAll(header).map { it.groupValues[1].toInt() }.toSet() }
        if (months.isNotEmpty()) {
            if (candidateYears.size > 1) return Evidence(null, true)
            if (candidateYears.size == 1) periods += candidateYears.single() to months.single()
        }
        if (periods.size > 1 || (years.isNotEmpty() && periods.any { it.first != years.single() })) return Evidence(null, true)
        return Evidence(periods.singleOrNull(), false)
    }

    fun context(headerText: String): Pair<Int, Int>? = evidence(headerText).period

    /** Compatibility entry point; raw OCR and human edits remain untouched. */
    fun apply(rows: MutableList<FormRow>, headerText: String): Int =
        context(headerText)?.let { DateReconciler.correct(rows, it) } ?: 0
}
