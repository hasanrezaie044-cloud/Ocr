package ir.atieh.formocr.export

import org.junit.Assert.assertEquals
import org.junit.Test

class DiagnosticReportPaginationTest {
    @Test fun emptyLayoutHasNoSlices() {
        assertEquals(emptyList<DiagnosticReportPagination.Slice>(),
            DiagnosticReportPagination.slices(0, 30, { it * 10 }, { (it + 1) * 10 }))
    }

    @Test fun exactPageBoundaryDoesNotDropOrDuplicateLines() {
        val result = DiagnosticReportPagination.slices(6, 30, { it * 10 }, { (it + 1) * 10 })
        assertEquals(listOf(DiagnosticReportPagination.Slice(0, 3),
            DiagnosticReportPagination.Slice(3, 6)), result)
    }

    @Test fun lastPageKeepsItsPartialContent() {
        val result = DiagnosticReportPagination.slices(7, 30, { it * 10 }, { (it + 1) * 10 })
        assertEquals((0 until 7).toList(), result.flatMap { (it.firstLine until it.endLine).toList() })
        assertEquals(DiagnosticReportPagination.Slice(6, 7), result.last())
    }

    @Test fun variableLineHeightsAndTopPaddingArePreserved() {
        val tops = intArrayOf(5, 15, 35, 50)
        val bottoms = intArrayOf(15, 35, 50, 60)
        assertEquals(listOf(DiagnosticReportPagination.Slice(0, 2),
            DiagnosticReportPagination.Slice(2, 4)),
            DiagnosticReportPagination.slices(4, 30, { tops[it] }, { bottoms[it] }))
    }

    @Test(expected = IllegalArgumentException::class)
    fun oversizedLineIsExplicitlyRejectedRatherThanSilentlyClipped() {
        DiagnosticReportPagination.slices(1, 30, { 0 }, { 31 })
    }

    @Test(expected = IllegalArgumentException::class)
    fun invalidPageHeightIsRejected() {
        DiagnosticReportPagination.slices(1, 0, { 0 }, { 10 })
    }
}
