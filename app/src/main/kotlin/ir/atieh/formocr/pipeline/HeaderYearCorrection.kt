package ir.atieh.formocr.pipeline

/** Explicit header or strong page-date majority; never hardcode a year or change raw OCR. */
internal object HeaderYearCorrection {
    private val monthShape = Regex("(?<!\\d)(1[34]\\d{2})\\s*[/.-]\\s*(0?[1-9]|1[0-2])(?!\\d)")
    fun apply(rows: MutableList<FormRow>, headerText: String): Int {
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
        val header = ranked.firstOrNull()?.takeIf {
            ranked.size == 1 || it.value > contexts.size / 2
        }?.key
        // Header OCR may be absent on a clipped scan. A strict majority of at
        // least three valid data dates provides page context, never a hardcoded year.
        val dates = rows.flatMap { it.fields.values }.filter { !it.corrected }.mapNotNull { it.asDate() }
        val pageRanked = dates.map { it.substring(0, 4).toInt() to it.substring(5, 7).toInt() }
            .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
        val consensus = pageRanked.firstOrNull()?.takeIf { it.value >= 3 && it.value > dates.size / 2 }?.key
        val (year, month) = header ?: consensus ?: return 0
        AppLog.add("زمینهٔ تاریخ: $year/%02d از %s".format(month,
            if (header != null) "سربرگ" else "اکثریت قوی تاریخ‌های صفحه (سربرگ خوانده نشد)"))
        var changed = 0
        rows.indices.forEach { i ->
            val fields = rows[i].fields.mapValues { (_, value) ->
                val date = value.asDate()
                if (value.corrected || date == null || date.substring(5, 7).toInt() != month ||
                    date.substring(0, 4).toInt() == year) value
                else {
                    changed++
                    value.copy(normalized = "$year" + date.substring(4), uncertain = true,
                        confidence = minOf(value.confidence, Confidence.LOW.threshold),
                        note = listOfNotNull(value.note, "year aligned to explicit header $year/$month; verify raw OCR").joinToString("; "))
                }
            }
            rows[i] = rows[i].copy(fields = fields)
        }
        return changed
    }
}
