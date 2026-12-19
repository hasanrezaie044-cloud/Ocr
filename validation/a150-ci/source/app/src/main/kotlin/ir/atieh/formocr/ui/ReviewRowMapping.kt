package ir.atieh.formocr.ui

import ir.atieh.formocr.data.Cell

/** UI ordering is physical top-to-bottom, never map iteration, OCR rownum or RTL.
 * Missing positions are UI-only: without geometry their physical location is unknown. */
internal object ReviewRowMapping {
    data class Row(val uiIndex: Int, val sourceKey: Int?, val gridIndex: Int?, val cells: List<Cell>) {
        val band get() = CellOverlayMath.rowBand(cells)
    }
    fun build(cells: List<Cell>, expected: Int?): List<Row> {
        val groups = cells.groupBy { it.rowIndex }.entries.sortedWith(
            compareBy<Map.Entry<Int,List<Cell>>> { CellOverlayMath.rowBand(it.value)?.top ?: Float.MAX_VALUE }.thenBy { it.key })
        val rows = groups.mapIndexed { i, entry -> Row(i+1, entry.key,
            entry.value.firstOrNull()?.gridRowIndex ?: entry.key, entry.value) }.toMutableList()
        // No invented Y coordinates. A count alone cannot identify which five rows were missed.
        val target = maxOf(rows.size, expected?.coerceIn(0,200) ?: rows.size)
        for(i in rows.size until target) rows += Row(i+1,null,null,emptyList())
        return rows
    }
    fun logLine(row: Row) = "UI row ${row.uiIndex} → grid row ${row.gridIndex ?: "unknown"} " +
        "(physical Y: from ${row.band?.top ?: "unknown"} to ${row.band?.bottom ?: "unknown"})"
}
