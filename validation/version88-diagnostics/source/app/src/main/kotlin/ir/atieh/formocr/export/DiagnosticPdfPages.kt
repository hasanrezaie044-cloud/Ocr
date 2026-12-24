package ir.atieh.formocr.export

/** Pagination uses rendered line boundaries, not a fixed character count. */
internal object DiagnosticPdfPages {
    data class Slice(val firstLine: Int, val endLine: Int, val top: Int, val bottom: Int)

    fun split(lineTops: IntArray, availableHeight: Int): List<Slice> {
        require(availableHeight > 0)
        require(lineTops.isNotEmpty() && lineTops.first() == 0)
        require(lineTops.toList().zipWithNext().all { (a, b) -> b > a })
        if (lineTops.size == 1) return emptyList()
        val pages = mutableListOf<Slice>()
        var start = 0
        while (start < lineTops.lastIndex) {
            var end = start + 1
            require(lineTops[end] - lineTops[start] <= availableHeight) { "A rendered line exceeds the page height" }
            while (end < lineTops.lastIndex && lineTops[end + 1] - lineTops[start] <= availableHeight) end++
            pages += Slice(start, end, lineTops[start], lineTops[end])
            start = end
        }
        return pages
    }
}
