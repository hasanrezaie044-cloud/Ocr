package ir.atieh.formocr.pipeline

/**
 * Cross-cell checking of the dates on one page.
 *
 * Every date cell on this form is read on its own, and that is exactly what the
 * 1.5.3 device report shows going wrong: the page is a single month's sheet, yet
 * the export contains «۱۴۰۵/۰۲/۰۴» and «۱۴۰۹/۰۷/۱۴» among thirty-eight rows of
 * ۱۴۰۵/۰۷.  The reader was not unsure about those two — it reported them as
 * plausible dates, so they never reached the "only uncertain" filter and the
 * person reviewing the page had no reason to look at them.
 *
 * A page is a *sequence*, and that is a second, independent source of evidence
 * that costs nothing to use:
 *
 *  * the month is printed once and repeated by almost every row, so the month
 *    that most rows agree on is the page's month;
 *  * the rows run in date order, so a day that steps backwards is suspect;
 *  * a date the reader could not have seen (day 35, month 13) is not a date.
 *
 * This pass never rewrites a value.  It cannot: the reader's digits are the only
 * evidence of what is written in the cell, and "the neighbours all say 27" is
 * not evidence about *this* cell's ink.  What it does is move the review weight
 * onto the cells that deserve it — a date that contradicts the page it is
 * printed on is marked uncertain, so it appears under «فقط نامطمئن‌ها» and in the
 * confidence report instead of being exported as fact.
 *
 * Runs in place on the built rows, before they become a document.
 */
object DateConsensus {

    /** A page with fewer dated rows than this has no month to speak of. */
    private const val MIN_AGREEING_ROWS = 3

    /** Date-shaped text: four digits, two, two. */
    private val SHAPE = Regex("""\d{4}/\d{2}/\d{2}""")

    data class Summary(
        val monthKey: String?,
        /** Rows whose year/month is not the page's. */
        val monthMismatch: List<Int>,
        /** Rows whose day steps backwards in a page that is otherwise ordered. */
        val outOfOrder: List<Int>,
        /** Rows whose text is date-shaped but cannot be a date (month 13, day 40). */
        val impossible: List<Int>,
        /** Dated cells considered. */
        val dated: Int
    ) {
        val touched: List<Int> get() = (monthMismatch + outOfOrder + impossible).distinct().sorted()

        /** One line for the diagnostics log, or null when the page is coherent. */
        fun lineFa(): String? {
            if (monthKey == null && touched.isEmpty()) return null
            val parts = mutableListOf<String>()
            parts += "هم‌سنجی تاریخ: ${fa(dated)} تاریخ، " +
                "ماه صفحه ${monthKey?.let { fa(it) } ?: "نامشخص"}"
            if (monthMismatch.isNotEmpty()) parts += "${fa(monthMismatch.size)} خانه با ماه صفحه نمی‌خواند"
            if (outOfOrder.isNotEmpty()) parts += "${fa(outOfOrder.size)} خانه ترتیب زمانی را می‌شکند"
            if (impossible.isNotEmpty()) parts += "${fa(impossible.size)} خانه تاریخ ناممکن"
            if (touched.isEmpty()) parts += "همه با هم می‌خوانند"
            return parts.joinToString(" — ")
        }

        private fun fa(n: Any): String = PersianText.toPersianDigits(n.toString())
    }

    /** Marks the suspicious dates in [rows] uncertain.  Returns what it found. */
    fun run(rows: MutableList<FormRow>, pageMonthKey: String? = null): Summary {
        // ---- what is on the page -------------------------------------------
        class Dated(
            val listIndex: Int,
            val column: TableColumn,
            val value: FieldValue,
            val date: String,
            val day: Int
        )

        val dated = mutableListOf<Dated>()
        val badShaped = mutableListOf<Triple<Int, TableColumn, FieldValue>>()

        rows.forEachIndexed { i, row ->
            row.fields.forEach { (col, v) ->
                if (v.corrected) return@forEach
                val d = v.asDate()?.let { PersianText.toAsciiDigits(it) }
                if (d == null) {
                    // Date-shaped but not a date: the reader saw ten digits and
                    // two slashes and produced something like 1405/13/05.  That
                    // is a misread of a real date, not an empty cell, so it must
                    // not pass as a value either.
                    if (SHAPE.matches(PersianText.toAsciiDigits(PersianText.squash(v.normalized)))) {
                        badShaped += Triple(i, col, v)
                    }
                    return@forEach
                }
                val day = d.substring(8).toIntOrNull() ?: return@forEach
                dated += Dated(i, col, v, d, day)
            }
        }
        // ---- mark, never rewrite --------------------------------------------
        fun mark(listIndex: Int, column: TableColumn, reason: String) {
            val row = rows[listIndex]
            val old = row.fields[column] ?: return
            if (old.uncertain) return
            rows[listIndex] = row.copy(
                fields = row.fields + (column to old.copy(
                    uncertain = true,
                    confidence = minOf(old.confidence, Confidence.LOW.threshold),
                    note = listOfNotNull(
                        old.note?.takeIf { it.isNotBlank() },
                        "هم‌سنجی صفحه: $reason — با تصویر مقایسه کنید"
                    ).joinToString(" • ")
                ))
            )
        }

        // A cell whose text is date-shaped but impossible is marked even on a
        // page with too few dates to have a month: it is wrong on its own,
        // without needing any neighbour to prove it.
        for (b in badShaped) mark(b.first, b.second, "تاریخ ناممکن است")

        if (dated.size < MIN_AGREEING_ROWS && pageMonthKey == null) {
            return Summary(null, emptyList(), emptyList(), badShaped.map { it.third.row }.distinct(), dated.size)
        }

        // ---- the page's month ----------------------------------------------
        // Counted twice: over the readings the reader was already happy with,
        // and over all of them.  A confident minority must never outvote a
        // confident majority, but a page the reader was unsure about end to end
        // still gets a month from the plain count.
        val confidentVotes = HashMap<String, Int>()
        val allVotes = HashMap<String, Int>()
        for (d in dated) {
            val key = d.date.take(7)
            allVotes[key] = (allVotes[key] ?: 0) + 1
            if (!d.value.uncertain && d.value.confidence >= Confidence.MEDIUM.threshold) {
                confidentVotes[key] = (confidentVotes[key] ?: 0) + 1
            }
        }
        val source = if (confidentVotes.values.sum() >= MIN_AGREEING_ROWS) confidentVotes else allVotes
        val monthKey = pageMonthKey ?: source.maxByOrNull { it.value }?.takeIf { it.value >= MIN_AGREEING_ROWS }?.key

        // ---- chronology -----------------------------------------------------
        // Over the rows that claim the page's month and that the reader was not
        // already unsure of: two doubtful dates in a row must not be used to
        // condemn each other.
        val orderBreaks = mutableListOf<Int>()
        // Row -> the day it was read against, for the note the reviewer sees.
        val steppedBack = LinkedHashMap<Int, Int>()
        if (monthKey != null) {
            var highDay = Int.MIN_VALUE
            val ordered = dated
                .filter { it.date.take(7) == monthKey && !it.value.uncertain }
                .sortedBy { it.value.row }
            for (d in ordered) {
                if (d.day < highDay) {
                    // Only the row that steps backwards is marked: the day
                    // before it is as likely to be the right one, and blaming
                    // a correct cell is how a review list stops being read.
                    orderBreaks += d.value.row
                    steppedBack[d.value.row] = highDay
                } else {
                    highDay = d.day
                }
            }
        }

        val mismatch = dated
            .filter { monthKey != null && it.date.take(7) != monthKey }
            .map { it.value.row }
            .distinct()
            .sorted()

        for (d in dated) {
            val key = d.date.take(7)
            when {
                monthKey != null && key != monthKey -> mark(
                    d.listIndex, d.column,
                    "این تاریخ ماه ${fa(key)} را می‌گوید، ولی ماه بقیهٔ برگه ${fa(monthKey)} است"
                )
                d.value.row in orderBreaks -> mark(
                    d.listIndex, d.column,
                    "تاریخ‌های این برگه صعودی است؛ پیش از این ردیف " +
                        "${fa(steppedBack[d.value.row] ?: 0)} خوانده شد و این ردیف " +
                        "${fa(d.day)} — با تصویر مقایسه کنید"
                )
            }
        }

        return Summary(
            monthKey = monthKey,
            monthMismatch = mismatch,
            outOfOrder = orderBreaks.distinct().sorted(),
            impossible = badShaped.map { it.third.row }.distinct().sorted(),
            dated = dated.size
        )
    }

    private fun fa(n: Any): String = PersianText.toPersianDigits(n.toString())
}
