package ir.atieh.formocr.pipeline

    /**
     * Table width expressed in row pitches: the sheet is this many row-heights
     * wide.  Measured directly from the two reference scans whose table spans
     * the whole page -- form D gives 1919 px / 60.7 px = 31.61 and form A gives
     * 2284 px / 72.0 px = 31.72.  The earlier value of 31.8 sits outside both
     * measurements and scales every predicted column outward by about 0.6 %,
     * which is enough to drift a boundary off a faint rule near the right edge.
     * Keep this equal to ASPECT_K in tools/training/grid_geometry.py.
     */
    const val WIDTH_PER_PITCH = 31.6

    /** Number of printed row bands on one page (the form is fixed at 33 rows). */
    const val ROWS_PER_PAGE = 33

    /** The logical columns present on a complete page, page order. */
    val COLUMNS: List<Column> = Column.LTR

    /**
     * The visible window of columns for a scan whose leftmost detected rule is
     * template rule index [firstRule], where rule 0 is the table's left border
     * and rule 11 its right border.  Returns the Column list actually on the page.
     */
    fun columnsForWindow(firstRule: Int, ruleCount: Int): List<Column> {
        val a = firstRule.coerceIn(0, COLUMNS.size - 1)
        val b = (firstRule + ruleCount).coerceIn(a + 1, COLUMNS.size)
        return COLUMNS.subList(a, b).toList()
    }
}
