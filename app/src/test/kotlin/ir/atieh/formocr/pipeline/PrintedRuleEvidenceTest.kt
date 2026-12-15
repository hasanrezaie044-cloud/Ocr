package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class PrintedRuleEvidenceTest {
    private val real=FormTemplate.CUMULATIVE.map { 50+it }.toIntArray()
    @Test fun `duplicate peaks collapse only when all measured widths fit`() {
        val peaks=(real.toList()+listOf(real[0]+7,real[8]+8,real[10]+7)).sorted().toIntArray()
        val result=PrintedRuleEvidence.fullFormWindow(peaks,2050)
        assertNotNull(result)
        assertEquals(12,result!!.size)
        assertTrue(PrintedRuleEvidence.hasDuplicateSlivers(peaks,2050))
    }
    @Test fun `missing rules and unrelated equal columns are not fabricated`() {
        assertNull(PrintedRuleEvidence.fullFormWindow(real.filterIndexed { i,_ -> i!=5 }.toIntArray(),2050))
        assertNull(PrintedRuleEvidence.fullFormWindow(IntArray(12) { 50+it*160 },2050))
    }
    @Test fun `device failure bounds have no duplicate slivers after accepted repair`() {
        val bounds=intArrayOf(20,27,91,173,304,448,609,738,814,894,1166,1374,1382,1554,1620,1628,1702,1709)
        val fixed=PrintedRuleEvidence.fullFormWindow(bounds,1732)
        assertTrue(PrintedRuleEvidence.hasDuplicateSlivers(bounds,1732))
        if (fixed != null) assertFalse(PrintedRuleEvidence.hasDuplicateSlivers(fixed,1732))
    }
}
