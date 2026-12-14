package ir.atieh.formocr.pipeline

/** Explicit header year/month context only; never hardcode a year or change raw OCR. */
internal object HeaderYearCorrection {
    private val monthShape = Regex("(?<!\\d)(1[34]\\d{2})\\s*[/.-]\\s*(0?[1-9]|1[0-2])(?!\\d)")
    fun apply(rows: MutableList<FormRow>, headerText: String): Int {
        val contexts = monthShape.findAll(PersianText.toAsciiDigits(headerText))
            .map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }.distinct().toList()
        if (contexts.size != 1) return 0
        val (year, month) = contexts.single()
        var changed = 0
        rows.indices.forEach { i ->
            val fields = rows[i].fields.mapValues { (_, value) ->
                val date = value.asDate()
                if (value.corrected || date == null || date.substring(5, 7).toInt() != month ||
                    kotlin.math.abs(date.substring(0, 4).toInt() - year) !in 1..4) value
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
