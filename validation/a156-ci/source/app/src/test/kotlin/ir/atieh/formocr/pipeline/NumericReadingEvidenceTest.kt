package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class NumericReadingEvidenceTest {
    private fun value(raw: String = "۱۲۳") =
        NumericCellParser.parse(raw, .95f, TableColumn.of(Column.SERIAL), 1, true)!!

    @Test fun weakDigitHiddenByMeanRequiresReviewWithoutChangingValue() {
        val original = value()
        val reviewed = NumericReadingEvidence.apply(original, "۱۲۳", floatArrayOf(.99f, .60f, .99f))!!
        assertTrue(reviewed.uncertain)
        assertEquals(original.raw, reviewed.raw)
        assertEquals(original.normalized, reviewed.normalized)
        assertEquals(original.confidence, reviewed.confidence)
        assertEquals(original.corrected, reviewed.corrected)
    }

    @Test fun reliableCharactersAndExistingReviewStateAreUnchanged() {
        val original = value()
        assertSame(original, NumericReadingEvidence.apply(original, "۱۲۳", floatArrayOf(.72f, .95f, .99f)))
        val flagged = original.copy(uncertain = true, note = "keep reason")
        assertSame(flagged, NumericReadingEvidence.apply(flagged, "۱۲۳", null))
        assertNull(NumericReadingEvidence.apply(null, null, null))
    }

    @Test fun malformedCharacterEvidenceCannotLookConfident() {
        for (scores in listOf(null, floatArrayOf(), floatArrayOf(.9f),
            floatArrayOf(.9f, Float.NaN, .9f), floatArrayOf(.9f, 1.1f, .9f))) {
            assertTrue(NumericReadingEvidence.apply(value(), "۱۲۳", scores)!!.uncertain)
        }
    }

    @Test fun invalidMeanConfidenceIsFiniteAndMarkedForReview() {
        for (confidence in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, -.1f, 1.1f)) {
            val v = NumericCellParser.parse("۱۲۳", confidence, TableColumn.of(Column.SERIAL), 1, true)!!
            assertTrue(v.confidence.isFinite())
            assertTrue(v.uncertain)
            assertEquals("۱۲۳", v.raw)
            assertEquals("", v.normalized)
            val zero = NumericCellParser.parse("0", confidence, TableColumn.of(Column.SERIAL), 1, true)!!
            assertEquals("0", zero.normalized)
            assertTrue(zero.uncertain)
        }
    }
}
