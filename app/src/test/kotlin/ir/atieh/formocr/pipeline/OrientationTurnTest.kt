package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which quarter turn the scan pipeline accepts, and when a generic lattice must
 * not be exported at all.
 *
 * Both rules come from one device report (2026-12-13).  The first: a dark
 * hand-held capture of the form logged
 *
 *     جهت با محتوا سنجیده شد — ۰°=0، 90°=24، 180°=0، 270°=24 → صفحه ۹۰° چرخیده
 *
 * i.e. the page was turned a quarter because a *generic* 24-row lattice on the
 * sideways warp outscored the upright page that found no lattice at all.  The
 * export was a landscape ۲۳×۱۷ sheet with zero dates.  A generic row count is a
 * measurement of some table; it is not evidence of orientation.
 *
 * The second: the same run then warned "تعداد ردیف بیرون از محدودهٔ فرم (۲۸..۴۲)"
 * and exported the 23 rows anyway.  A wrong table announced and shipped is worse
 * than no table.
 */
class OrientationTurnTest {

    private fun generic(rows: Int) = OrientationRules.PageProbe(rows, false)
    private fun form(rows: Int) =
        OrientationRules.PageProbe(1000 + rows, true)

    @Test
    fun `a near-square generic lattice cannot turn the page`() {
        // The exact report: 24 rows sideways, 0 upright, twice.
        val turned = OrientationRules.chooseTurn(
            natural = generic(0),
            turns = listOf(90 to generic(24), 180 to generic(0), 270 to generic(24))
        )
        assertEquals("a generic score must never win a turn", 0, turned)
    }

    @Test
    fun `a sideways capture that fits the template is turned`() {
        val turned = OrientationRules.chooseTurn(
            natural = generic(0),
            turns = listOf(90 to form(38), 180 to generic(0), 270 to form(39))
        )
        assertEquals(90, turned)
    }

    @Test
    fun `a bigger generic score never beats an earlier template match`() {
        val turned = OrientationRules.chooseTurn(
            natural = generic(0),
            turns = listOf(90 to form(38), 180 to generic(200), 270 to form(39))
        )
        assertEquals("first template fit wins; generic 200 is still not a form", 90, turned)
    }

    @Test
    fun `an upright page that already fits the template is never re-warped`() {
        assertEquals(
            0,
            OrientationRules.chooseTurn(natural = form(38), turns = emptyList())
        )
    }

    @Test
    fun `a weak template match is not enough to turn the page`() {
        // The user's rule: no template fit above 0.80, no rotation.  A page
        // showing four of the eleven columns on a foreshortened sheet can match
        // with 0.62 and still be the form -- and keeping it upright costs one
        // unread column, while turning it costs the page.
        val weak = OrientationRules.PageProbe(1038, true, trust = 0.62f)
        assertEquals(0, OrientationRules.chooseTurn(generic(0), listOf(90 to weak)))
    }

    @Test
    fun `a strong template match still turns a sideways page`() {
        val strong = OrientationRules.PageProbe(1038, true, trust = 0.85f)
        assertEquals(90, OrientationRules.chooseTurn(generic(0), listOf(90 to strong)))
    }

    @Test
    fun `an upright page whose fit is weak is left as measured`() {
        assertEquals(
            0,
            OrientationRules.chooseTurn(
                OrientationRules.PageProbe(1030, true, trust = 0.70f),
                emptyList()
            )
        )
    }

    @Test
    fun `a generic misread with the wrong row count is refused, not exported`() {
        assertTrue("24 generic rows on a 38-row form", OrientationRules.genericGridRefused(false, 24))
        assertTrue("22 generic rows — the old plausibility floor", OrientationRules.genericGridRefused(false, 22))
        assertTrue("45 generic rows", OrientationRules.genericGridRefused(false, 45))
        assertFalse("38 generic rows — the lab sheet reads this way", OrientationRules.genericGridRefused(false, 38))
        assertFalse("template-matched page is never refused on row count", OrientationRules.genericGridRefused(true, 24))
    }
}
