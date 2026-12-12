package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Paper size: what can and cannot be claimed from a camera frame.
 *
 * The ISO A series is one shape in seven sizes, so a ratio can only name the
 * family — the test for A4 must return *all* of A0..A6 and say the user has to
 * choose.  Letter, Legal, a receipt and a business card are different enough in
 * ratio to be named, and a real millimetre measurement is the only thing that may
 * pick a single A size.
 */
class PaperSizeTest {

    private val a4 = 297.0 / 210.0
    private val letter = 279.4 / 215.9
    private val legal = 355.6 / 215.9
    private val card = 85.6 / 53.98

    @Test
    fun `theA4ratioNamesTheFamilyAndAsksWhichSize`() {
        val e = PaperSize.estimate(a4)
        assertEquals(PaperSize.Family.A_SERIES, e.family)
        assertTrue("seven A sizes share this ratio", e.candidates.size == 7)
        assertTrue("and the user must choose", e.needsChoice)
        assertTrue("no single size may be claimed", e.exact == null)
        assertTrue("the family is a confident match", e.confidence > 0.8f)
        assertEquals(
            setOf("A0", "A1", "A2", "A3", "A4", "A5", "A6"),
            e.candidates.map { it.spec.id }.toSet()
        )
    }

    @Test
    fun `letterIsNotA4`() {
        val e = PaperSize.estimate(letter)
        assertEquals(PaperSize.Family.LETTER, e.family)
        assertFalse(e.candidates.any { it.spec.id.startsWith("A") })
    }

    @Test
    fun `legalIsItsOwnFamily`() {
        assertEquals(PaperSize.Family.LEGAL, PaperSize.estimate(legal).family)
    }

    @Test
    fun `aBusinessCardIsNotLegal`() {
        val e = PaperSize.estimate(card)
        assertEquals(PaperSize.Family.BUSINESS_CARD, e.family)
    }

    @Test
    fun `aReceiptIsRecognised`() {
        assertEquals(PaperSize.Family.RECEIPT, PaperSize.estimate(200.0 / 80.0).family)
    }

    @Test
    fun `anOddShapeStaysCustom`() {
        val e = PaperSize.estimate(1.05)
        assertEquals(PaperSize.Family.CUSTOM, e.family)
        assertTrue("and says so", e.note.isNotBlank())
        assertTrue(e.needsChoice)
    }

    @Test
    fun `aRealMillimetreMeasurementPicksOneSize`() {
        val e = PaperSize.estimate(a4, measuredLongMm = 297.0)
        assertNotNull("with scale, one size is a claim we can make", e.exact)
        assertEquals("A4", e.exact!!.spec.id)
        assertFalse(e.needsChoice)
        assertTrue(e.confidence > 0.9f)
    }

    @Test
    fun `aMillimetreMeasurementThatFitsNothingStaysCustom`() {
        val e = PaperSize.estimate(a4, measuredLongMm = 1000.0)
        assertEquals(PaperSize.Family.CUSTOM, e.family)
        assertTrue(e.needsChoice)
    }

    @Test
    fun `theManualSelectorFindsEverySize`() {
        for (id in listOf("A0", "A1", "A2", "A3", "A4", "A5", "A6", "LETTER", "LEGAL", "RECEIPT", "CARD", "CUSTOM")) {
            assertNotNull("$id must be selectable", PaperSize.byId(id))
        }
        assertNotNull("and case does not matter", PaperSize.byId("a4"))
    }

    @Test
    fun `quadRatioUsesTheSidesNotTheBoundingBox`() {
        // A page whose left and right edges are pulled inward at the bottom: the
        // bounding box is still 400x600 (ratio 1.50) while the page itself is
        // 320 wide and 605 tall (ratio 1.89).  Measuring the box would call this
        // A4-shaped; measuring the sides does not.
        val q = floatArrayOf(100f, 100f, 500f, 100f, 420f, 700f, 180f, 700f)
        val r = PaperSize.quadRatio(q)
        assertTrue("side-based ratio, not the bounding box: $r", r > 1.8 && r < 2.0)
    }
}
