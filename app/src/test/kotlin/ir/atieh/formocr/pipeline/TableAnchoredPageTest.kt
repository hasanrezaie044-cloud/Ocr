package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Inferring the page from the printed table, and being honest about it.
 *
 * On the user's frames the sheet's own edge is invisible (white paper on a white
 * floor, measured in `eval/LIVE-SCENE.md`), while the table is ruled and sharp.
 * The reconstruction must therefore (a) produce a quad that contains the table
 * with a margin, (b) refuse when the table says nothing about where the page
 * ends, and (c) never present itself as a measured edge — [TableAnchoredPage.Page.estimated]
 * is fixed at true.
 */
class TableAnchoredPageTest {

    private fun hint(
        rows: Int = 38,
        columns: Int = 11,
        top: Int = 200,
        bottom: Int = 900,
        left: Int = 100,
        right: Int = 600
    ) = FormGridDetector.TableHint(rows, columns, top, bottom, left, right)

    @Test
    fun `the inferred page contains the table with a margin`() {
        val page = TableAnchoredPage.fromTable(hint(), 720, 1135)!!
        val q = page.quad
        // TL, TR, BR, BL: the x of the right side is q[2] and q[4], the y of the
        // bottom side is q[5] and q[7].
        assertTrue("left margin", q[0] < 100f)
        assertTrue("top margin", q[1] < 200f)
        assertTrue("right margin", q[2] > 600f && q[4] > 600f)
        assertTrue("bottom margin", q[5] > 900f && q[7] > 900f)
        assertTrue(
            "and it is still a rectangle",
            q[0] == q[6] && q[1] == q[3] && q[2] == q[4] && q[5] == q[7]
        )
        assertTrue("recorded as an estimate", page.estimated)
        assertEquals("the evidence is quoted", 500f * 700f / (720f * 1135f), page.tableShare, 1e-4f)
    }

    @Test
    fun `a table that fills the frame tells us nothing about the page`() {
        // No margin is possible and the sheet continues past the edge, so there
        // is no evidence to anchor on.
        assertNull(TableAnchoredPage.fromTable(hint(top = 2, bottom = 1130, left = 2, right = 715), 720, 1135))
    }

    @Test
    fun `a tiny or short table is not a page`() {
        assertNull("a stamp", TableAnchoredPage.fromTable(hint(top = 10, bottom = 60, left = 10, right = 70), 720, 1135))
        assertNull("too few rows", TableAnchoredPage.fromTable(hint(rows = 3), 720, 1135))
        assertNull("one column", TableAnchoredPage.fromTable(hint(columns = 1), 720, 1135))
    }

    @Test
    fun `the estimate is clamped to the frame`() {
        val page = TableAnchoredPage.fromTable(hint(top = 3, bottom = 900, left = 3, right = 600), 720, 1135)!!
        assertTrue("no negative coordinates", page.quad.all { it >= 0f })
        assertTrue("nothing outside the frame", page.quad[2] <= 720f && page.quad[5] <= 1135f)
    }

    @Test
    fun `a larger table is stronger evidence`() {
        // 23 % of the frame: a real table, well below the 43 % one below.
        val small = TableAnchoredPage.fromTable(
            hint(top = 200, bottom = 700, left = 150, right = 520), 720, 1135
        )!!
        val large = TableAnchoredPage.fromTable(hint(), 720, 1135)!!
        assertTrue(
            "confidence must follow the evidence: ${small.confidence} vs ${large.confidence}",
            large.confidence > small.confidence
        )
        assertTrue("and neither claims certainty", large.confidence < 1f)
    }
}
