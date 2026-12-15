package ir.atieh.formocr.pipeline

import ir.atieh.formocr.data.Cell
import org.junit.Assert.*
import org.junit.Test

class DateSuggestionPolicyTest {
    private val col = TableColumn.of(Column.DATE)
    private fun rows(conf: Float, date: String="1409/06/02") = mutableListOf(FormRow(1,
        mapOf(col to FieldValue(col,1,date,date,conf))))
    @Test fun lowConfidenceRetainsReadingAndFlagsSuggestion() {
        val rows=rows(.69f)
        assertEquals(0,DateReconciler.run(rows,"1405/06").corrected)
        val v=rows.first().fields.getValue(col)
        assertEquals("1409/06/02",v.normalized)
        assertEquals("1405/06/02",v.suggestedDate)
        assertEquals(1409,v.rawYear)
        assertEquals(1405,v.correctedYear)
        assertTrue(v.uncertain)
    }
    @Test fun thresholdUsesPerDateOriginalConfidenceNotConsensusLoweredConfidence() {
        val rows=rows(.7f)
        assertEquals(1,DateReconciler.run(rows,"1405/06").corrected)
        val v=rows.first().fields.getValue(col)
        assertEquals("1405/06/02",v.normalized)
        val cell=Cell(recordId=1,rowIndex=1,columnKey="date",rawText=v.raw,normalizedText=v.normalized,
            confidence=.2f,uncertain=true,suggestedDate=v.suggestedDate,ocrConfidence=v.ocrConfidence)
        assertEquals("1405/06/02",cell.effectiveText)
        assertEquals("1409/06/02",cell.copy(ocrConfidence=.69f).effectiveText)
        assertEquals("manual",cell.copy(ocrConfidence=.1f,correctedText="manual").effectiveText)
    }
    @Test fun validHighConfidenceReadingMatchingHeaderIsUntouched() {
        val rows=rows(.95f,"1405/08/02")
        assertEquals(0,DateReconciler.run(rows,"1405/08").corrected)
        assertEquals("1405/08/02",rows.first().fields.getValue(col).normalized)
        assertNull(rows.first().fields.getValue(col).suggestedDate)
    }
}
