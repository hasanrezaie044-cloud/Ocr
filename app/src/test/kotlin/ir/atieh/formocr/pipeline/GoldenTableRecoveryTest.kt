package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Golden test for the "38 real rows, 37 extracted" defect.
 *
 * The report that started this work described one scanned form with 38 real
 * data rows whose last row never reached the output. Nothing else was wrong:
 * the other 37 rows were correct, the columns were correct, and no error was
 * logged. A single missing row with no diagnostic anywhere is the signature of
 * the row ladder being built from the *horizontal* rules alone — if the bottom
 * border is faint, broken, or clipped by the page edge, the ladder stops one
 * pitch early and the last row silently ceases to exist.
 *
 * The test draws that exact geometry instead of depending on a JPEG, because a
 * unit test has no `BitmapFactory` and no `javax.imageio`, and because a
 * synthetic page can be varied on purpose:
 *
 *  * `a fully printed 38-row table yields 38 rows` — the control;
 *  * `a faint bottom border does not lose the last row` — the regression;
 *  * `a broken bottom border does not lose the last row` — the same failure
 *    with a different cause (a gap in the stroke);
 *  * `a stray stroke past the table does not invent rows` — the guard that
 *    stops the fix from over-correcting;
 *  * `an even 38-row ladder keeps every neighbour separate` — the pitch is
 *    regular, so no two rows may be merged and no row may be dropped.
 *
 * Nothing here hardcodes "this table has 38 rows" inside the detector: the
 * number comes from the drawing, and a table of any other height is handled by
 * the same code path.
 */
class GoldenTableRecoveryTest {

    private val rows = 38
    private val pitch = 34
    private val tableLeft = 70
    private val tableRight = 1170
    private val tableTop = 150
    private val pageW = 1240
    private val pageH = 1750
    private val columnCount = 6

    /** A blank page with `255` paper. */
    private fun blank(): Gray = Gray(pageW, pageH, ByteArray(pageW * pageH) { 255.toByte() })

    private fun hLine(g: Gray, y: Int, ink: Int, from: Int = tableLeft, to: Int = tableRight) {
        for (dy in 0..1) {
            val yy = y + dy
            if (yy !in 0 until g.h) continue
            for (x in from until to) g[x, yy] = ink
        }
    }

    private fun vLine(g: Gray, x: Int, ink: Int, from: Int, to: Int) {
        for (dx in 0..1) {
            val xx = x + dx
            if (xx !in 0 until g.w) continue
            for (y in from until to) g[xx, y] = ink
        }
    }

    /**
     * A ruled table with [rows] data rows.
     *
     * @param bottomInk grey level of the bottom border: `40` is a printed rule,
     *        `205` is one that survived the scan only faintly
     * @param bottomGapFrom when set, the bottom border is missing over
     *        `[bottomGapFrom, tableRight)` — a broken stroke
     */
    private fun table(bottomInk: Int = 40, bottomGapFrom: Int = -1): Gray {
        val g = blank()
        val bottom = tableTop + rows * pitch
        for (i in 0..rows) {
            val y = tableTop + i * pitch
            val ink = if (i == rows) bottomInk else 40
            if (i == rows && bottomGapFrom > 0) {
                hLine(g, y, ink, from = tableLeft, to = bottomGapFrom)
                hLine(g, y, ink, from = bottomGapFrom + 90, to = tableRight)
            } else {
                hLine(g, y, ink)
            }
        }
        for (c in 0 until columnCount) {
            val x = tableLeft + (tableRight - tableLeft) * c / (columnCount - 1)
            vLine(g, x, 40, from = tableTop, to = bottom)
        }
        return g
    }

    private fun detectOrFail(g: Gray): FormGridDetector.Grid {
        val grid = FormGridDetector().detect(g)
        assertNotNull("the grid must be detected at all", grid)
        return grid!!
    }

    @Test
    fun `a fully printed 38-row table yields 38 rows`() {
        val grid = detectOrFail(table())
        assertEquals("a printed table must give every row", rows, grid.rows)
        assertFalse("no boundary had to be recovered", grid.recoveredBottom || grid.recoveredTop)
        assertEquals("the bottom rule is the table's bottom", tableTop + rows * pitch, grid.tableBottom)
    }

    @Test
    fun `a faint bottom border does not lose the last row`() {
        // Printed, but so light that the local threshold may or may not keep it.
        // Either answer is correct as long as the row survives.
        val grid = detectOrFail(table(bottomInk = 232))
        assertEquals("38 real rows must stay 38", rows, grid.rows)
    }

    @Test
    fun `a bottom border the scanner clipped does not lose the last row`() {
        // The line is gone from the image: the scanner cropped it away, or the
        // shadow made it vanish.  Only the vertical rules still measure where
        // the table ends, so this is the case the recovery exists for.
        val grid = detectOrFail(table(bottomInk = 255))
        assertEquals(
            "38 real rows must stay 38: the vertical rules still measure the table's height",
            rows, grid.rows
        )
        assertTrue("the recovery must be recorded, not silent", grid.recoveredBottom)
        val bottom = grid.tableBottom
        assertTrue(
            "the recovered bottom ($bottom) must sit on the table's end (${tableTop + rows * pitch})",
            kotlin.math.abs(bottom - (tableTop + rows * pitch)) <= pitch / 2
        )
    }

    @Test
    fun `a broken bottom border does not lose the last row`() {
        val grid = detectOrFail(table(bottomInk = 40, bottomGapFrom = tableLeft + 380))
        assertEquals("a gap in the stroke must not delete a row", rows, grid.rows)
    }

    @Test
    fun `a stray stroke past the table does not invent rows`() {
        val g = table()
        // A signature-like vertical stroke running past the table's bottom edge,
        // inside the table's x range: exactly the artefact that could make a
        // naive "extend to the last ink" rule add a fake row.
        val x = tableLeft + (tableRight - tableLeft) / 2
        vLine(g, x, 40, from = tableTop, to = tableTop + rows * pitch + 3 * pitch + 40)
        val grid = detectOrFail(g)
        assertEquals("a stray stroke must not add a row", rows, grid.rows)
        assertTrue(
            "38 rows means 38, not 39 or 40",
            grid.rows in rows..rows
        )
    }

    @Test
    fun `an even 38-row ladder keeps every neighbour separate`() {
        val grid = detectOrFail(table())
        assertEquals("boundaries = rows + 1", rows + 1, grid.rowTops.size)
        val gaps = grid.rowTops.toList().zipWithNext { a, b -> b - a }
        val minGap = gaps.min()
        val maxGap = gaps.max()
        assertTrue(
            "no row may be merged into its neighbour: min gap $minGap vs pitch $pitch",
            minGap >= pitch / 2
        )
        assertTrue(
            "no row may be split in two: max gap $maxGap vs pitch $pitch",
            maxGap <= pitch * 3 / 2
        )
        // Column alignment must survive the row recovery.
        assertEquals("six rules give five column regions", 6, grid.columnBounds.size)
        for (i in 1 until grid.columnBounds.size) {
            assertTrue(
                "column boundaries must stay ordered",
                grid.columnBounds[i] > grid.columnBounds[i - 1]
            )
        }
    }
}
