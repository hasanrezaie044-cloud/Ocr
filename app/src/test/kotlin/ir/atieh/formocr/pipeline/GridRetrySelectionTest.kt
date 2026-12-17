package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class GridRetrySelectionTest {
    private fun grid(rows:Int,hits:Int,span:Int=rows*48,template:Boolean=true) = FormGridDetector.Grid(
        columnBounds=IntArray(12) { 20+it*100 }, columns=List(11) { TableColumn.generic(it) },
        rowTops=IntArray(rows+1) { 390+it*span/rows }, tableTop=390,tableBottom=390+span,
        tableLeft=20,tableRight=1120,scale=.8,pitch=span.toDouble()/rows,
        ruleHits=hits,firstVisibleColumn=0,confidence=if(hits==12) 1f else .7f,templateMatched=template)

    @Test fun scan96PrefersFullBoundaryEvidenceOverOneExtraRow() {
        val bad=grid(41,7)
        val better=grid(40,12)
        assertSame(better,FormGridDetector.selectRecognitionGrid(listOf(bad,better)))
        assertSame(better,FormGridDetector.selectRecognitionGrid(listOf(better,bad)))
    }
    @Test fun scan97DoesNotDiscardSixteenRowsForAHighHitCroppedRetry() {
        val full=grid(41,6)
        val truncated=grid(24,12)
        assertSame(full,FormGridDetector.selectRecognitionGrid(listOf(full,truncated)))
        assertSame(full,FormGridDetector.selectRecognitionGrid(listOf(truncated,full)))
    }
    @Test fun variableRealRowCountsAreNotForcedToForty() {
        for (rows in listOf(20,33,38,40,45,60)) {
            val original=grid(rows,12)
            assertSame(original,FormGridDetector.selectRecognitionGrid(listOf(original)))
        }
    }
    @Test fun moreRowsDoNotBeatTemplateEvidenceWithinTheSameExtent() {
        val full=grid(40,12)
        val generic=grid(41,5,template=false)
        assertSame(full,FormGridDetector.selectRecognitionGrid(listOf(full,generic)))
        assertNull(FormGridDetector.selectRecognitionGrid(emptyList()))
    }
    @Test fun invalidGeometryIsRejected() {
        val invalid=grid(40,12).copy(confidence=Float.NaN)
        assertNull(FormGridDetector.selectRecognitionGrid(listOf(invalid)))
    }

    private fun unusableGeneric() = grid(45,4,span=2400,template=false).copy(
        columnBounds=intArrayOf(10,12,14,100,200,300,400,500,600,700,800,900,1000,1100,1200,1300,1400),
        columns=List(16) { TableColumn.generic(it) })

    @Test fun rejectedGenericCannotPoisonSpanAndHideUsableTemplateRetry() {
        val invalid=unusableGeneric()
        val usable=grid(40,10,span=1915)
        assertFalse(FormGridDetector.recognitionCandidateUsable(invalid,1756))
        for (candidates in listOf(listOf(invalid,usable),listOf(usable,invalid)))
            assertSame(usable,FormGridDetector.selectRecognitionGrid(candidates,1756))
    }
    @Test fun noUsableCandidateStillFailsInsteadOfAcceptingDuplicateSlivers() {
        assertNull(FormGridDetector.selectRecognitionGrid(listOf(unusableGeneric()),1756))
    }
    @Test fun validFullExtentStillProtectsAgainstTruncatedTemplateRetry() {
        val full=grid(41,6,template=false)
        val short=grid(24,12)
        assertSame(full,FormGridDetector.selectRecognitionGrid(listOf(full,short),1756))
    }
    @Test fun recoverableMeasuredWindowIsNotExcluded() {
        val scale=1500.0/FormTemplate.TOTAL_UNITS
        val edges=mutableListOf(30)
        FormTemplate.COLUMN_UNITS.forEach { edges.add(edges.last()+(it*scale).toInt()) }
        val bounds=(edges+listOf(edges[3]+2,edges[5]+2)).sorted().toIntArray()
        val recoverable=grid(40,5,template=false).copy(columnBounds=bounds,
            columns=List(bounds.size-1) { TableColumn.generic(it) })
        assertTrue(PrintedRuleEvidence.hasDuplicateSlivers(bounds,1756))
        assertNotNull(PrintedRuleEvidence.fullFormWindow(bounds,1756))
        assertTrue(FormGridDetector.recognitionCandidateUsable(recoverable,1756))
    }
}
