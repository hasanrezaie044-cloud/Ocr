package ir.atieh.formocr.export

import org.junit.Assert.*
import org.junit.Test

class DiagnosticPdfPagesTest {
    @Test fun exactPageBoundaryDoesNotCreateExtraBlankPage() {
        val pages=DiagnosticPdfPages.split(intArrayOf(0,20,40),40)
        assertEquals(listOf(DiagnosticPdfPages.Slice(0,2,0,40)),pages)
    }
    @Test fun overflowingLineMovesWholeToNextPageWithoutOverlap() {
        val pages=DiagnosticPdfPages.split(intArrayOf(0,20,40,60),40)
        assertEquals(listOf(DiagnosticPdfPages.Slice(0,2,0,40),DiagnosticPdfPages.Slice(2,3,40,60)),pages)
    }
    @Test fun variableLineHeightsUseRenderedMeasurements() {
        val pages=DiagnosticPdfPages.split(intArrayOf(0,10,30,45,70),40)
        assertEquals(listOf(DiagnosticPdfPages.Slice(0,2,0,30),DiagnosticPdfPages.Slice(2,4,30,70)),pages)
    }
    @Test fun longReportKeepsEveryLineExactlyOnceIncludingTheLast() {
        val tops=IntArray(10001) { it*13 }
        val pages=DiagnosticPdfPages.split(tops,712)
        assertTrue(pages.size>1)
        assertEquals((0 until 10000).toList(),pages.flatMap { it.firstLine until it.endLine })
        assertTrue(pages.all { it.bottom-it.top <= 712 })
        assertEquals(130000,pages.last().bottom)
    }
    @Test fun zeroRenderedLinesAreRepresentedExplicitly() {
        assertTrue(DiagnosticPdfPages.split(intArrayOf(0),700).isEmpty())
    }
    @Test fun malformedMetricsAndNonPositivePagesAreRejected() {
        for(tops in listOf(intArrayOf(), intArrayOf(1,20), intArrayOf(0,20,20),intArrayOf(0,30,10))) {
            assertTrue(runCatching { DiagnosticPdfPages.split(tops,700) }.isFailure)
        }
        assertTrue(runCatching { DiagnosticPdfPages.split(intArrayOf(0,20),0) }.isFailure)
    }
    @Test fun oversizedSingleLineFailsRatherThanLoopingOrClippingIt() {
        assertTrue(runCatching { DiagnosticPdfPages.split(intArrayOf(0,800),700) }.isFailure)
    }
}
