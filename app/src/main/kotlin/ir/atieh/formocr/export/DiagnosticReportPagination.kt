package ir.atieh.formocr.export

/** End-exclusive line slices: never split or drop a wrapped line between pages. */
internal object DiagnosticReportPagination {
    data class Slice(val firstLine: Int, val endLine: Int)

    fun slices(
        lineCount: Int,
        contentHeight: Int,
        lineTop: (Int) -> Int,
        lineBottom: (Int) -> Int
    ): List<Slice> {
        require(lineCount >= 0 && contentHeight > 0)
        val result = ArrayList<Slice>()
        var first = 0
        while (first < lineCount) {
            val top = lineTop(first)
            require(lineBottom(first) - top <= contentHeight) { "Report line exceeds page height" }
            var end = first + 1
            while (end < lineCount && lineBottom(end) - top <= contentHeight) end++
            result.add(Slice(first, end))
            first = end
        }
        return result
    }
}
