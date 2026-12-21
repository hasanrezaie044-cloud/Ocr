package ir.atieh.formocr.pipeline

/** Label-confirmed work-form variants. Column count/width alone never supplies meaning. */
internal object PrintedHeaderRoles {
    private fun clean(s: String) = PersianText.normalize(s).replace("أ","ا").replace("آ","ا")
        .replace("إ","ا").filter { it.isLetter() }
    private val aliases = mapOf(
        Column.SERIAL to listOf("سری"), Column.TOLL to listOf("عوارض"),
        Column.FOOD to listOf("غذا"), Column.HOTEL to listOf("هتل"),
        Column.HIGHWAY to listOf("عوارض بزرگراه"),
        Column.HOURS to listOf("ساعات در اختیار", "ساعات"),
        Column.KM to listOf("کیلومتر"), Column.DEST to listOf("مقصد"),
        Column.ORIGIN to listOf("مبداء", "مبدا", "مبدأ"),
        Column.DATE to listOf("تاریخ"), Column.ROWNUM to listOf("ردیف")
    ).mapValues { (_, values) -> values.map(::clean).toSet() }

    /** Readings retain engine identity per cell; conflicting engines abstain. */
    fun resolve(readings: List<List<String>>): List<TableColumn>? {
        val roles=readings.map { engines ->
            val found=engines.flatMap { raw ->
                // Do not relabel a data row whose digits happened to accompany a word.
                if (raw.any { it.isDigit() }) emptyList() else
                    aliases.filterValues { clean(raw) in it }.keys.toList()
            }.toSet()
            found.singleOrNull() ?: return null
        }
        val supported = listOf(Column.LTR, Column.LTR.filter { it != Column.HIGHWAY })
        if (roles !in supported) return null
        return roles.map { TableColumn.of(it) }
    }
}
