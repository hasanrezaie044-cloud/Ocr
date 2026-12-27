package ir.atieh.formocr.pipeline

import kotlin.math.abs

/** Bounded page-context correction. Never modifies raw OCR, human edits or days. */
internal object DateReconciler {
    data class Summary(val monthKey: String?, val dated: Int, val corrected: Int, val remaining: Int,
                       val diagnostics: DateConsensus.Summary) {
        fun lineFa(): String {
            fun fa(value: Any) = PersianText.toPersianDigits(value.toString())
            return "هم‌سنجی تاریخ: ${fa(dated)} تاریخ، ${fa(corrected)} اصلاح شد، ${fa(remaining)} باقی‌مانده" +
                (monthKey?.let { " — ماه صفحه ${fa(it)}" } ?: " — ماه صفحه نامشخص؛ اصلاح خودکار انجام نشد") +
                if(diagnostics.outOfOrder.isNotEmpty()) " — ${fa(diagnostics.outOfOrder.size)} روز نیازمند بازبینی ترتیب (بدون تغییر روز)" else ""
        }
    }
    private fun dateOf(value: FieldValue): String? = value.asDate()?.let { PersianText.toAsciiDigits(it) }
    private fun key(context: Pair<Int, Int>) = "%04d/%02d".format(java.util.Locale.US, context.first, context.second)

    fun run(rows: MutableList<FormRow>, header: String): Summary {
        val dates = rows.flatMap { it.fields.values }.mapNotNull { dateOf(it) }
        val votes = dates.groupingBy { it.take(7) }.eachCount()
        // Count ALL detected dates, not merely a confident minority. No ties/pluralities.
        val majority = votes.maxByOrNull { it.value }?.takeIf { it.value * 2 > dates.size }?.key
        val headerContext = HeaderYearCorrection.context(header)
        val rowContext = majority?.let { it.take(4).toInt() to it.takeLast(2).toInt() }
        // A header/month conflict is a review case, not permission to rewrite
        // the operating month of a strict majority. Same-month year handling
        // and all per-cell correction/validation rules below remain unchanged.
        val context = if (headerContext != null && rowContext != null && headerContext.second != rowContext.second)
            null else headerContext ?: rowContext
        val changed = context?.let { correct(rows, it) } ?: 0
        val monthKey = context?.let { key(it) }
        val remaining = if(monthKey == null) dates.size else rows.flatMap { it.fields.values }
            .count { !it.corrected && dateOf(it)?.let { date -> date.take(7) != monthKey } == true }
        val diagnostics = DateConsensus.run(rows, monthKey)
        return Summary(monthKey, dates.size, changed, remaining, diagnostics)
    }

    internal fun correct(rows: MutableList<FormRow>, context: Pair<Int, Int>): Int {
        val (year, month) = context
        var changed = 0
        for(i in rows.indices) {
            val fields = rows[i].fields.mapValues { (_, value) ->
                val date = dateOf(value)
                if(value.corrected || date == null) value else {
                    val actualYear = date.take(4).toInt()
                    val actualMonth = date.substring(5,7).toInt()
                    val normalized = when {
                        actualMonth == month && actualYear != year && abs(actualYear-year) <= 4 -> "$year" + date.substring(4)
                        actualYear == year && actualMonth != month && abs(actualMonth-month) in 1..3 -> date.take(5) + "%02d".format(java.util.Locale.US, month) + date.substring(7)
                        else -> date
                    }
                    if(normalized == date) value else {
                        val sourceConfidence = value.ocrConfidence ?: value.confidence
                        val apply = sourceConfidence >= .7f
                        if(apply) changed++
                        value.copy(normalized = if(apply) normalized else date, uncertain = true,
                            rawYear = actualYear, correctedYear = normalized.take(4).toInt(),
                            suggestedDate = normalized, ocrConfidence = sourceConfidence,
                            note = listOfNotNull(value.note,
                                "page date suggestion ${key(context)}: $date -> $normalized; " +
                                (if(apply) "applied (OCR confidence >= 0.7)" else "NOT applied (OCR confidence < 0.7); needsReview") +
                                "; day unchanged; verify raw OCR").joinToString("; "))
                    }
                }
            }
            rows[i] = rows[i].copy(fields = fields)
        }
        return changed
    }
}
