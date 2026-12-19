package ir.atieh.formocr.safety

import ir.atieh.formocr.data.Cell
import ir.atieh.formocr.data.Record
import org.junit.Assert.*
import org.junit.Test

/** Pure projection tests, not Room/device proof or real OCR accuracy. */
class DraftObservationRegressionTest {
    private fun cell() = Cell(id=11, recordId=7, rowIndex=1, columnKey="km",
        rawText="۸۰", normalizedText="80", confidence=.99f, uncertain=false)
    private fun project(c:Cell, events:List<ReviewEvent> = emptyList()) =
        AcceptedPolicy.project(Record(id=7,capturedAt=1,rowCount=1),listOf(c),events)
    private fun event(c:Cell, action:String, value:String?) = ReviewEvent(
        recordId=7,cellId=c.id,snapshot=cellSnapshot(c),action=action,value=value,
        actor="regression-test",reason="controlled projection check",at=1)

    @Test fun unreviewedDraftRetainsObservationButCannotBecomeAccepted() {
        val c=cell();val result=project(c);val displayed=result.cells.single()
        assertFalse(result.final)
        assertEquals(c.rawText,displayed.rawText)
        assertEquals(c.normalizedText,displayed.normalizedText)
        assertEquals(c.effectiveText,displayed.effectiveText)
        assertNull(displayed.correctedText)
        assertTrue(displayed.uncertain)
        assertTrue(displayed.note!!.contains("DRAFT_NOT_ACCEPTED"))
    }
    @Test fun explicitBlankIsNotReplacedByOriginalOCRInDraft() {
        val c=cell();val result=project(c,listOf(event(c,"BLANK","")))
        assertFalse(result.final)
        assertEquals("",result.cells.single().effectiveText)
        assertEquals(c.rawText,result.cells.single().rawText)
        assertEquals("80",c.normalizedText)
    }
    @Test fun legacyCorrectionIsVisibleButNeverInferredAsRecordApproval() {
        val c=cell().copy(correctedText="81")
        val result=project(c)
        assertFalse(result.final)
        assertEquals("81",result.cells.single().effectiveText)
        assertTrue(result.cells.single().uncertain)
        assertEquals("۸۰",result.cells.single().rawText)
    }
    @Test fun reopeningOrRejectingDisplaysObservationWithoutChangingLegacySource() {
        val c=cell().copy(correctedText="81")
        for(action in listOf("REOPEN","REJECT")) {
            val result=project(c,listOf(event(c,action,null)))
            assertFalse(result.final)
            assertNull(result.cells.single().correctedText)
            assertEquals("80",result.cells.single().effectiveText)
            assertEquals("81",c.correctedText)
        }
    }
    @Test fun staleReviewValueDoesNotOverrideCurrentObservation() {
        val c=cell();val stale=event(c,"CORRECT","99").copy(snapshot="old-snapshot")
        val result=project(c,listOf(stale))
        assertFalse(result.final)
        assertEquals("80",result.cells.single().effectiveText)
        assertNull(result.cells.single().correctedText)
    }
    @Test fun reviewedCorrectionDoesNotApproveIncompleteRecord() {
        val c=cell();val result=project(c,listOf(event(c,"CORRECT","81")))
        assertFalse(result.final)
        assertEquals("81",result.cells.single().effectiveText)
        assertTrue(result.cells.single().uncertain)
        assertEquals("۸۰",result.cells.single().rawText)
    }
    @Test fun lowConfidenceDateRetainsOriginalReadingInDraft() {
        val c=cell().copy(columnKey="date",rawText="1409/06/02",normalizedText="1405/06/02",
            confidence=.6f,ocrConfidence=.6f,uncertain=true)
        val result=project(c)
        assertFalse(result.final)
        assertEquals("1409/06/02",result.cells.single().effectiveText)
        assertEquals("1405/06/02",result.cells.single().normalizedText)
    }
}
