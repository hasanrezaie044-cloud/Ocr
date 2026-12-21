package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class RuledColumnEvidenceTest {
    private val bounds=intArrayOf(100,400,408,800,1100)
    private val rows=IntArray(11) { 50+it*50 }
    private fun page(vararg lines: Int): Gray {
        val p=Gray(1200,650,ByteArray(1200*650) { 255.toByte() })
        for (x in lines) for (y in 50..550) for (xx in x-1..x+1) p.data[y*p.w+xx]=0
        return p
    }
    @Test fun onePhysicalRuleRemovesDuplicatePeakWithoutInventingColumns() {
        assertArrayEquals(intArrayOf(100,400,800,1100), RuledColumnEvidence.refine(bounds,rows,page(100,400,800,1100)))
    }
    @Test fun strongerMeasuredStrokeCanBeTheRightMemberOfThePair() {
        assertArrayEquals(intArrayOf(100,408,800,1100), RuledColumnEvidence.refine(bounds,rows,page(100,408,800,1100)))
    }
    @Test fun genuinelyNarrowPrintedColumnIsNotDeleted() {
        assertArrayEquals(bounds,RuledColumnEvidence.refine(bounds,rows,page(100,400,408,800,1100)))
    }
    @Test fun closeNumbersWithoutPersistentInkNeverJustifyRepair() {
        assertArrayEquals(bounds,RuledColumnEvidence.refine(bounds,rows,page()))
    }
    @Test fun topOnlyStrokeCannotBecomeFullHeightEvidence() {
        val p=page(100,800,1100)
        for(y in 50..180) for(x in 399..401) p.data[y*p.w+x]=0
        assertArrayEquals(bounds,RuledColumnEvidence.refine(bounds,rows,p))
    }
    @Test fun ordinaryGridAndOuterFrameRemainUnchanged() {
        val b=intArrayOf(100,400,800,1100)
        assertArrayEquals(b,RuledColumnEvidence.refine(b,rows,page(100,400,800,1100)))
        val edge=intArrayOf(100,108,400,800,1100)
        assertArrayEquals(edge,RuledColumnEvidence.refine(edge,rows,page(100,400,800,1100)))
    }
    @Test fun malformedOrInsufficientGeometryIsNotRepaired() {
        assertArrayEquals(bounds,RuledColumnEvidence.refine(bounds,intArrayOf(1,2),page()))
        val invalid=intArrayOf(100,400,399,800,1100)
        assertArrayEquals(invalid,RuledColumnEvidence.refine(invalid,rows,page(400)))
    }
}
