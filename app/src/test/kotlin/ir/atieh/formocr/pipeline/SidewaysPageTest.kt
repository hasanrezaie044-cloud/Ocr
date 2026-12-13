package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The page is turned only when the printed form says so.
 *
 * The 2026-12-13 report: the warp came out sideways, the OCR stage measured a
 * generic lattice (about 11 "rows" by 38 "columns"), and the page was exported a
 * quarter turn wrong.  The rule that fixes it is the one tested here — a rotation
 * is taken only when the *rotated* page fits the template, never because the
 * table happens to have more rows in one orientation.
 *
 * Note why the "rows > columns" test that reads naturally cannot be used on this
 * form: it is 38 rows by 11 columns upright, so the upright page is the one with
 * *more* rows.  That test would rotate every good scan.
 */
class SidewaysPageTest {

    private val page = Gray.of(8, 8)
    private val r90 = Gray.of(8, 8)
    private val r270 = Gray.of(8, 8)

    /** A probe that answers by identity, so no image processing is needed. */
    private fun probe(
        upright: OrientationRules.PageProbe,
        at90: OrientationRules.PageProbe,
        at270: OrientationRules.PageProbe
    ): (Gray) -> OrientationRules.PageProbe = { g ->
        when (g) {
            r90 -> at90
            r270 -> at270
            else -> upright
        }
    }

    private fun rotate(g: Gray, deg: Int): Gray = when (deg) {
        90 -> r90
        270 -> r270
        else -> g
    }

    private fun form(trust: Float = 0.9f) = OrientationRules.PageProbe(1038, true, trust)
    private fun generic(rows: Int) = OrientationRules.PageProbe(rows, false)

    @Test
    fun `an upright page that fits the template is not touched`() {
        val choice = SidewaysPage.choose(
            page, probe(form(), generic(11), generic(11)), ::rotate
        )
        assertEquals(0, choice.turn)
    }

    @Test
    fun `a sideways page is turned when the turned page fits the template`() {
        val choice = SidewaysPage.choose(
            page, probe(generic(11), form(), generic(11)), ::rotate
        )
        assertEquals(90, choice.turn)
    }

    @Test
    fun `the other quarter turn is used when that is the one that fits`() {
        val choice = SidewaysPage.choose(
            page, probe(generic(11), generic(38), form()), ::rotate
        )
        assertEquals(270, choice.turn)
    }

    @Test
    fun `a generic lattice never turns the page, whatever its row count`() {
        // This is the reported failure in its purest form: 11 rows upright,
        // 38 rows at 90 degrees -- and neither is the form.
        val choice = SidewaysPage.choose(
            page, probe(generic(11), generic(38), generic(38)), ::rotate
        )
        assertEquals(0, choice.turn)
        assertTrue("the reason must say why", choice.reason.contains("ماند"))
    }

    @Test
    fun `a weak template fit is not enough to turn the page`() {
        val choice = SidewaysPage.choose(
            page, probe(generic(11), form(trust = 0.62f), generic(11)), ::rotate
        )
        assertEquals(0, choice.turn)
    }
}
