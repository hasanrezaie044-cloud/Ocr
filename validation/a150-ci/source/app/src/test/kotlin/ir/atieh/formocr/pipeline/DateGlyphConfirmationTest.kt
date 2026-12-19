package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class DateGlyphConfirmationTest {
    @Test fun corroborationCanResolveDisagreementButAlwaysNeedsAllEvidence() {
        assertEquals('7', DateSkeleton.confirmedGlyph('2','7','7',.9f))
        assertNull(DateSkeleton.confirmedGlyph('2','7','2',.99f))
        assertNull(DateSkeleton.confirmedGlyph('2',null,'7',.99f))
        assertNull(DateSkeleton.confirmedGlyph('2','7','7',.71f))
        assertFalse(DateSkeleton.needsGlyphConfirmation('7','7'))
    }
    @Test fun threeNeedsThreeWayAgreementNotTheOldThreeHallucination() {
        assertEquals('3', DateSkeleton.confirmedGlyph('3','3','3',.9f))
        assertNull(DateSkeleton.confirmedGlyph('4','3','3',.99f))
        assertNull(DateSkeleton.confirmedGlyph('3','3','4',.99f))
        assertNull(DateSkeleton.confirmedGlyph(null,'3','3',.99f))
    }
    @Test fun zerosAndInvalidConfidenceCannotBePromoted() {
        assertNull(DateSkeleton.confirmedGlyph('8','0','0',.99f))
        assertNull(DateSkeleton.confirmedGlyph('2','7','7',Float.NaN))
        assertNull(DateSkeleton.confirmedGlyph('2','7','7',Float.POSITIVE_INFINITY))
        assertNull(DateSkeleton.confirmedGlyph('2','7','7',1.1f))
        assertNull(DateSkeleton.confirmedGlyph('2','7','7',-.1f))
    }
}
