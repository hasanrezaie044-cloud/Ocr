package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The column-window arithmetic and the border-artefact rule.
 *
 * Both are places where the code was silently wrong in a way that produced a
 * *plausible* document: every value filled in, under the wrong heading.  The
 * tests below are the specific cases that were reported.
 */
class GridFitTest {

    @Test
    fun `columnsForWindow takes column indices, not boundary indices`() {
        // The bug: `firstCol` (the template index sitting at the anchor) was used
        // as the first *column*, so an anchor on boundary 7 produced
        // subList(7, 11) -- four columns of an eleven-column table, with the
        // first seven silently dropped and everything after them mislabelled.
        val all = FormTemplate.columnsForWindow(0, FormTemplate.COLUMNS.size)
        assertEquals(Column.SERIAL, all.first())
        assertEquals(Column.ROWNUM, all.last())

        val right = FormTemplate.columnsForWindow(5, 6)
        assertEquals(6, right.size)
        assertEquals(Column.HOURS, right.first())
        assertEquals(Column.ROWNUM, right.last())
    }

    @Test
    fun `a full page yields all eleven columns`() {
        val cols = FormTemplate.columnsForWindow(0, 11)
        assertEquals(11, cols.size)
        assertEquals(
            listOf(
                Column.SERIAL, Column.TOLL, Column.FOOD, Column.HOTEL,
                Column.HIGHWAY, Column.HOURS, Column.KM, Column.DEST,
                Column.ORIGIN, Column.DATE, Column.ROWNUM
            ),
            cols
        )
    }

    @Test
    fun `even ladder accepts a regular run`() {
        // Twelve evenly spaced boundaries, as on the printed form.
        val rules = (0..11).map { 100 + it * 120 }
        val n = FormGridDetector().evenLadder(rules, 0.25)
        assertNotNull(n)
        assertEquals(12, n)
    }

    @Test
    fun `even ladder tolerates one missing rule`() {
        val det = FormGridDetector()
        // One boundary genuinely not detected: the run should still resolve, and
        // should not claim more boundaries than there are rules.
        val rules = listOf(100, 220, 460, 580, 700)
        val n = FormGridDetector().evenLadder(rules, 0.25)
        assertNotNull(n)
        assertTrue("should keep the run, got $n", n!! >= 4)
    }

    @Test
    fun `even ladder rejects structure too sparse to be a table`() {
        // Two rules only: nothing to establish a pitch from, so no count may be
        // claimed.  (A run of near-equal gaps is legitimately accepted even when
        // it is short -- that is the cropped-form case -- so the rejection here
        // is about having too few boundaries, not about spacing.)
        assertNull(FormGridDetector().evenLadder(listOf(10, 100), 0.25))
        assertNull(FormGridDetector().evenLadder(emptyList(), 0.25))
    }

    @Test
    fun `even ladder returns null below four boundaries`() {
        assertNull(FormGridDetector().evenLadder(listOf(10, 100), 0.25))
        assertNull(FormGridDetector().evenLadder(emptyList(), 0.25))
    }

    @Test
    fun `template cumulative widths are monotonic and match the total`() {
        val c = FormTemplate.CUMULATIVE
        assertEquals(12, c.size)
        for (i in 1 until c.size) {
            assertTrue("cumulative must increase at $i", c[i] > c[i - 1])
        }
        assertEquals(FormTemplate.TOTAL_UNITS, c.last())
    }

    @Test
    fun `cumulative matches the column widths exactly`() {
        // A drift here scales every predicted boundary, so it is checked rather
        // than assumed: CUMULATIVE must be the running sum of COLUMN_UNITS and
        // its last entry must be TOTAL_UNITS.
        var running = 0
        for (i in FormTemplate.COLUMN_UNITS.indices) {
            running += FormTemplate.COLUMN_UNITS[i]
            assertEquals(FormTemplate.CUMULATIVE[i + 1], running)
        }
        assertEquals(FormTemplate.TOTAL_UNITS, running)
    }
}
