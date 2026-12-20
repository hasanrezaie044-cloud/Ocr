package ir.atieh.formocr.pipeline

/** Explicit header year/month context only; never hardcode a year or change raw OCR. */
internal object HeaderYearCorrection {
    private val fullDate = Regex("(?<!\\d)1[34]\\d{2}\\s*[/.-]\\s*\\d{1,2}\\s*[/.-]\\s*\\d{1,2}(?!\\d)")
    private val monthShape = Regex("(?<!\\d)(1[34]\\d{2})\\s*[/.-]\\s*(0?[1-9]|1[0-2])(?!\\d)")
    private val yearShape = Regex("(?<!\\d)(1[34]\\d{2})(?!\\d)")
    private val yearLabel = Regex("سال\\s*[:：]?\\s*(1[34]\\d{2})(?!\\d)")
    private val monthLabel = Regex("ماه\\s*[:：]?\\s*(0?[1-9]|1[0-2])(?!\\d)")
    private val monthNames = listOf("فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور", "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند")

    fun context(headerText: String): Pair<Int, Int>? {
        val ascii = PersianText.toAsciiDigits(PersianText.normalize(headerText))
            .replace('／', '/').replace('٫', '/')
        // A report/issue date is NOT the form's accounting month. Mask the whole
        // date before any year or month extraction, including labelled fields.
        val header = fullDate.replace(ascii, " ")
        val contexts = monthShape.findAll(header)
            .map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }.toMutableSet()
        val labelledYears = yearLabel.findAll(header).map { it.groupValues[1].toInt() }.toSet()
        val months = monthLabel.findAll(header).map { it.groupValues[1].toInt() }.toMutableSet()
        monthNames.forEachIndexed { i, name ->
            if (Regex("(?:^|[^\\p{L}])" + name + "(?:$|[^\\p{L}])").containsMatchIn(header)) months += i + 1
        }
        if (labelledYears.size > 1 || months.size > 1) return null
        // Also accept a printed 'مهر ۱۴۰۵' without a سال label. Never borrow its
        // year from a full date, and never rank duplicated OCR as independent votes.
        val years = labelledYears.ifEmpty { yearShape.findAll(header).map { it.groupValues[1].toInt() }.toSet() }
        if (months.isNotEmpty()) {
            if (years.size != 1) return null
            contexts += years.single() to months.single()
        }
        if (labelledYears.isNotEmpty() && contexts.any { it.first != labelledYears.single() }) return null
        return contexts.singleOrNull()
    }

    /** Compatibility entry point for explicit-header corrections. */
    fun apply(rows: MutableList<FormRow>, headerText: String): Int =
        context(headerText)?.let { DateReconciler.correct(rows, it) } ?: 0
}
