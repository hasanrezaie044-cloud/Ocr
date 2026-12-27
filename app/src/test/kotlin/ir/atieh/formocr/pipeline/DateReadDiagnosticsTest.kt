package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class DateReadDiagnosticsTest {
    @Test fun cellIdentityHashesExactReceivedPixelsWithoutMutatingThem() {
        val cell = Gray.of(3, 1)
        "abc".toByteArray().copyInto(cell.data)
        val before = cell.data.copyOf()
        assertEquals("date-cell row=3 input=3x1 sha256=ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            DateTessWitness.describeCell(3, cell))
        assertArrayEquals(before, cell.data)
    }

    @Test fun conflictingThreeIsVisibleWithoutRelaxingDigitAcceptance() {
        val evidence = DateTessWitness.glyphEvidence('2', .99f, '3', null, 0f)
        assertTrue(evidence.contains("primary=2@0.99"))
        assertTrue(evidence.contains("observedTess=3"))
        assertFalse(DateSkeleton.needsGlyphConfirmation('2', '3'))
        assertNull(DateSkeleton.confirmedGlyph('2', '3', '3', .99f))
        assertEquals('2', DateSkeleton.fuse('2', .99f, null)!!.first)
    }

    @Test fun diagnosticGlyphEvidenceCannotInjectControlCharacters() {
        val evidence = DateTessWitness.glyphEvidence('\n', Float.NaN, '\t', '/', Float.POSITIVE_INFINITY)
        assertFalse(evidence.contains('\n'))
        assertFalse(evidence.contains('\t'))
        assertTrue(evidence.contains("primary=-@NaN observedTess=- alternate=-@Infinity"))
        assertTrue(evidence.length < 160)
    }

    @Test fun failedOutlineExplainsSegmentationWithoutChangingPixelsOrAcceptance() {
        val cell = Gray.of(206, 52, 255)
        val before = cell.data.copyOf()
        val outlineBefore = DateSkeleton.outline(cell)
        val diagnostic = DateSkeleton.diagnose(cell)
        assertTrue(diagnostic.contains("stage=no-ink,raw=0,filtered=0,run=0"))
        assertTrue(diagnostic.length < 1000)
        assertNull(outlineBefore)
        assertEquals(outlineBefore, DateSkeleton.outline(cell))
        assertArrayEquals(before, cell.data)
    }
}
