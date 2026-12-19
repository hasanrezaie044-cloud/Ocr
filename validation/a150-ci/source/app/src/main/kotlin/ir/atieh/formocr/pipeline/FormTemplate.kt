package ir.atieh.formocr.pipeline

/**
 * The printed geometry of the "شرکت آتیه تعاون سپاهان" work-hour / vehicle
 * operation form.
 *
 * Every measurement below was taken from the four supplied reference scans
 * (see `docs/OCR_ARCHITECTURE.md`), which all show the same printed sheet at
 * different camera distances.  The numbers are in **physical template units**,
 * not pixels: one pixel on a scan equals `scale` template units, and `scale` is
 * recovered from the measured row pitch (see [FormGridDetector]).
 */
object FormTemplate {

    /**
     * Printed widths of the 11 columns, page order left -> right:
     * سری، عوارض، غذا، هتل، عوارض بزرگراه، ساعات در اختیار، کیلومتر،
     * مقصد، مبداء، تاریخ، ردیف.
     *
     * Measured on form D where every rule is visible.  The last entry
     * (ردیف, 81 units) is included so that the whole table has a physical width
     * of 1929 units, which is what the `pitch` formula in [FormGridDetector]
     * needs.
     */
    val COLUMN_UNITS = intArrayOf(
        104,   // سری            serial
        164,   // عوارض          toll
        185,   // غذا            food
        205,   // هتل            hotel
        164,   // عوارض بزرگراه  highway
        101,   // ساعات در اختیار hours
        100,   // کیلومتر        km
        342,   // مقصد           dest
        262,   // مبداء          origin
        221,   // تاریخ          date
        81     // ردیف           rownum
    )

    /** Cumulative column boundaries, size = 12. */
    val CUMULATIVE: IntArray = IntArray(COLUMN_UNITS.size + 1).also { c ->
        for (i in COLUMN_UNITS.indices) c[i + 1] = c[i] + COLUMN_UNITS[i]
    }

    /** Total printed width of the table in template units (1929). */
    val TOTAL_UNITS = CUMULATIVE.last()

    /**
     * Table width divided by row pitch.
     *
     * Only the two scans whose table actually spans the whole page can measure
     * this: form D gives 1919 px / 60.7 px = 31.61 and form A gives
     * 2284 px / 72.0 px = 31.72.  Forms B and C are cropped, so their visible
     * table width is smaller than the printed one by however many columns are
     * off the page -- dividing that by the pitch measures the crop, not the
     * sheet, which is why the earlier figure of 31.8 drifted.
     *
     * Must stay equal to ASPECT_K in tools/training/grid_geometry.py.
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
