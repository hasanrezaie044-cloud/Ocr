package ir.atieh.formocr.pipeline

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Detects the printed table grid of the work form.
 *
 * The detector was designed against four real scans and produces a rule-by-rule
 * exact fit on all of them.  The key insight is that the sheet is a fixed
 * printed form, so:
 *
 *  1. **the page scale is determined by the row pitch**.  Every printed row has
 *     the same height, and the table is `WIDTH_PER_PITCH` row-pitches wide.  So
 *     `scale = WIDTH_PER_PITCH * pitch / TOTAL_UNITS` needs no search.
 *  2. **only the crop offset and the leftmost visible column are unknown**, both
 *     of which a cheap 1-D search over 11 candidates resolves exactly.
 *
 * Vertical rules that fall outside the photographed page are simply not
 * produced, which is what makes the detector work on cropped scans (two of the
 * four reference images are cropped on the left).
 */
class FormGridDetector(
    private val minRowCoverage: Float = 0.55f,
    private val minRuleSupport: Float = 0.30f
) {

    /** Detected geometry, in the plane of the image that was passed in. */
    data class Grid(
        val columnBounds: IntArray,       // size = visibleColumns + 1
        val columns: List<Column>,
        val rowTops: IntArray,            // size = rows + 1
        val tableTop: Int,
        val tableBottom: Int,
        val tableLeft: Int,
        val tableRight: Int,
        val scale: Double,
        val pitch: Double,
        val ruleHits: Int,
        val firstVisibleColumn: Int,
        val confidence: Float,
        /** dy/dx of each horizontal rule, so cell warps follow the printed line. */
        val rowSlopes: FloatArray = FloatArray(rowTops.size),
        /** x where [rowTops] were sampled; slopes pivot about this column. */
        val centreX: Float = tableLeft + (tableRight - tableLeft) / 2f
    ) {
        val rows: Int get() = rowTops.size - 1
    }

    private data class HLine(val yAtMid: Double, val slope: Double, val support: Double)
    private data class VLine(val xAtMid: Double, val slope: Double, val support: Double)

    fun detect(gray: Gray): Grid? {
        val flat = ImageOps.flattenBackground(gray, radius = max(8, min(gray.w, gray.h) / 60))
        val ink = ImageOps.adaptiveInk(flat, window = 31, k = 0.18)

        // ---- horizontal rules -------------------------------------------
        val hMask = ImageOps.openHorizontal(ink, max(24, gray.w / 28))
        val hCov = ImageOps.rowCoverage(hMask, 0, gray.w, dilate = false)
        val rawRows = findRuleRows(hCov, minRowCoverage)
        if (rawRows.size < 4) return null
        // A printed table line is often a *double* rule: two thin strokes a few
        // pixels apart, one of which is partly lost to the photograph.  Both
        // survive the coverage test, and a lattice built from them is twice as
        // dense as the real table -- which halves the measured row pitch, halves
        // the derived page scale, and therefore misplaces every column boundary.
        // On a 38-row form this produced a 33-row grid whose cells were cut
        // across two real rows, so every value came from the wrong row and
        // nothing lined up with the printed labels.  Merge each pair to its
        // stronger member before the lattice is built.
        val hRows = mergeCloseRules(rawRows, hCov, gray.h)

        // pick the longest evenly-spaced block = the table body
        val kept = longestEvenBlock(hRows.map { it.first.toDouble() }, gray.h) ?: return null
        val bodyTops = kept.map { hRows[it] }
        val rows = bodyTops.size - 1
        if (rows < 5) return null
        val yTop = bodyTops.first().first
        val yBottom = bodyTops.last().first
        val pitch = (yBottom - yTop).toDouble() / rows

        // ---- vertical rules ---------------------------------------------
        val vMask = ImageOps.openVertical(ink, max(20, (yBottom - yTop) / 26))
        val vCov = ImageOps.columnCoverage(vMask, yTop, yBottom, dilate = false)
        val vRules = findRuleColumns(vCov, minRuleSupport, max(5, gray.w / 220))
        if (vRules.size < 2) return null

        // ---- scale + column window --------------------------------------
        val scale = FormTemplate.WIDTH_PER_PITCH * pitch / FormTemplate.TOTAL_UNITS
        if (scale <= 0.0) return null
        val tol = max(8.0, 0.035 * FormTemplate.TOTAL_UNITS * scale / 11.0)

        var best: Triple<Int, Int, Double>? = null   // hits, firstCol, error
        var bestPred: DoubleArray? = null
        for (first in 0 until FormTemplate.COLUMN_UNITS.size) {
            val x0 = vRules.first() - FormTemplate.CUMULATIVE[first] * scale
            val pred = DoubleArray(FormTemplate.CUMULATIVE.size) {
                x0 + FormTemplate.CUMULATIVE[it] * scale
            }
            // degenerate fits (template collapsed or absurdely large) are rejected
            val spanPred = pred.last() - pred.first()
            val spanObs = vRules.last() - vRules.first()
            if (spanPred < 0.55 * spanObs) continue
            if (pred.last() < 0.30 * gray.w) continue

            var hits = 0
            var err = 0.0
            for (p in pred) {
                val d = vRules.minOf { abs(it - p) }
                if (d <= tol) hits++
                err += d
            }
            val cand = Triple(hits, first, err)
            if (best == null || cand.first > best!!.first ||
                (cand.first == best!!.first && cand.third < best!!.third)
            ) {
                best = cand
                bestPred = pred
            }
        }
        val chosen = best ?: return null
        val pred = bestPred ?: return null
        val firstCol = chosen.second

        // snap each predicted rule to the nearest real one, else keep the prediction
        val bounds = IntArray(pred.size) { k ->
            val x = pred[k]
            // vRules are integer pixel columns; the prediction is a Double.
            val near = vRules.filter { abs(it - x) <= tol }
            if (near.isEmpty()) x.roundToInt()
            else near.minByOrNull { abs(it - x) }!!
        }
        for (k in 1 until bounds.size) {
            if (bounds[k] <= bounds[k - 1] + 3) bounds[k] = bounds[k - 1] + 3
        }

        // ---- which columns are actually inside the page ------------------
        val visibleIdx = bounds.indices.filter { bounds[it] in 0..gray.w }
        if (visibleIdx.size < 2) return null
        // `firstCol` is the template index of the template's first boundary,
        // and the template is anchored so that boundary sits at bounds[firstCol].
        // The first *readable* column is therefore the first boundary that is
        // actually on the page, i.e. `firstCol` itself -- not `firstCol` minus
        // the number of off-page rules.  Subtracting the crops double-counts the
        // cropping: on a scan missing four columns it hands back a column whose
        // left edge is off the paper, so every row yields one garbage cell and
        // every column after it is mislabelled.
        val firstRule = firstCol
        val lastRule = firstRule + (visibleIdx.last() - visibleIdx.first())
        val cols = FormTemplate.columnsForWindow(firstRule, lastRule - firstRule)
        if (cols.isEmpty()) return null
        val cut = bounds.slice(visibleIdx.first()..visibleIdx.last()).toIntArray()

        val confidence = ((chosen.first.toFloat() / pred.size) * 0.7f +
            min(1f, vRules.size / 10f) * 0.3f).coerceIn(0f, 1f)

        // ---- per-rule slope: where the rule sits at the left/right of the table
        val rowTopsArr = bodyTops.map { it.first }.toIntArray()
        val centre = (cut.first() + cut.last()) / 2f
        val slopes = FloatArray(rowTopsArr.size) { i ->
            ruleSlope(hMask, rowTopsArr[i], cut.first(), cut.last(), centre, gray.h)
        }

        return Grid(
            columnBounds = cut,
            columns = cols,
            rowTops = rowTopsArr,
            rowSlopes = slopes,
            centreX = centre,
            tableTop = yTop,
            tableBottom = yBottom,
            tableLeft = cut.first(),
            tableRight = cut.last(),
            scale = scale,
            pitch = pitch,
            ruleHits = chosen.first,
            firstVisibleColumn = firstRule,
            confidence = confidence
        )
    }

    /**
     * Measure the tilt of one horizontal rule by finding, in a narrow band
     * around [yAtCentre], where the rule's ink sits near the left and right
     * edges of the table.  The reference photos are rotated by up to 2 degrees,
     * which across a 1900 px table is a 60 px error at the edges -- enough to
     * clip a digit row, so following the line is worth the cost.
     */
    private fun ruleSlope(
        mask: Gray, yAtCentre: Int, xL: Int, xR: Int, centre: Float, height: Int
    ): Float {
        val band = 14
        fun yNear(x: Int): Int? {
            var bestY = -1
            var bestN = 0
            val lo = max(0, yAtCentre - band)
            val hi = min(height - 1, yAtCentre + band)
            for (y in lo..hi) {
                var n = 0
                for (dx in -3..3) {
                    val xx = x + dx
                    if (xx < 0 || xx >= mask.w) continue
                    if (mask[xx, y] != 0) n++
                }
                // a rule is a *run*; count the horizontal extent through this y
                var run = 0
                var xx = x
                while (xx >= 0 && xx < mask.w && mask[xx, y] != 0) { run++; xx-- }
                xx = x + 1
                while (xx >= 0 && xx < mask.w && mask[xx, y] != 0) { run++; xx++ }
                if (run > bestN) { bestN = run; bestY = y }
            }
            return if (bestN >= 12) bestY else null
        }
        val yl = yNear(min(mask.w - 1, max(0, xL + 8)))
        val yr = yNear(max(0, min(mask.w - 1, xR - 8)))
        if (yl == null || yr == null) return 0f
        val dx = (xR - 8) - (xL + 8)
        if (dx <= 0) return 0f
        return ((yr - yl).toFloat() / dx).coerceIn(-0.08f, 0.08f)
    }

    /**
     * Find row positions whose horizontal ink coverage exceeds [thr] and which
     * form runs.  Returns (centreRow, peakCoverage).
     */
    private fun findRuleRows(cov: FloatArray, thr: Float): List<Pair<Int, Float>> {
        val out = ArrayList<Pair<Int, Float>>()
        var start = -1
        var peak = 0f
        var peakIdx = -1
        for (y in cov.indices) {
            if (cov[y] >= thr) {
                if (start < 0) { start = y; peak = 0f; peakIdx = y }
                if (cov[y] > peak) { peak = cov[y]; peakIdx = y }
            } else if (start >= 0) {
                out.add(peakIdx to peak)
                start = -1
            }
        }
        if (start >= 0) out.add(peakIdx to peak)
        return out
    }

    /**
     * Collapse double rules into one line each.
     *
     * The reference scans print each table line as a pair of strokes. Detection
     * finds both, and because `longestEvenBlock` tolerates a 2x gap it happily
     * treats the pair as a lattice point plus a bridged hole. The pitch then
     * averages the real pitch with the sliver between the strokes, so it lands
     * near half the truth, the page scale halves with it, and every column
     * boundary is placed in the wrong place.
     *
     * Two rules are the same printed line when they are closer than a fixed
     * fraction of the *median* gap -- not a fixed pixel count, because the row
     * height depends on how the page was photographed. The stronger of the pair
     * is kept: it is the stroke that survived, and its position is the better
     * estimate of where the line really is.
     */
    private fun mergeCloseRules(
        rules: List<Pair<Int, Float>>,
        cov: FloatArray,
        pageH: Int
    ): List<Pair<Int, Float>> {
        if (rules.size < 3) return rules
        val ys = rules.map { it.first }
        val gaps = (1 until ys.size)
            .map { (ys[it] - ys[it - 1]).toDouble() }
            .filter { it > 0 }
            .sorted()
        if (gaps.isEmpty()) return rules
        val median = gaps[gaps.size / 2]
        // A pair separated by less than a third of a row is one printed line.
        val closeEnough = max(3.0, min(median * 0.34, pageH * 0.02))
        val out = ArrayList<Pair<Int, Float>>(rules.size)
        var best = rules.first()
        for (i in 1 until rules.size) {
            val r = rules[i]
            if (r.first - best.first < closeEnough) {
                if (cov[r.first] > cov[best.first]) best = r
            } else {
                out.add(best)
                best = r
            }
        }
        out.add(best)
        return out
    }

    private fun findRuleColumns(cov: FloatArray, thr: Float, minGap: Int): List<Int> {
        val cand = ArrayList<Pair<Int, Float>>()
        for (x in 1 until cov.size - 1) {
            if (cov[x] >= thr && cov[x] >= cov[x - 1] && cov[x] >= cov[x + 1]) {
                cand.add(x to cov[x])
            }
        }
        val keep = ArrayList<Pair<Int, Float>>()
        for (c in cand) {
            val last = keep.lastOrNull()
            if (last != null && c.first - last.first < minGap) {
                if (c.second > last.second) keep[keep.size - 1] = c
            } else keep.add(c)
        }
        return keep.map { it.first }
    }

    /**
     * Find the table's row lattice among the detected horizontal rules.
     *
     * The rows of a printed form are evenly pitched, but the detected rules are
     * not clean: handwriting underlines, stamp edges and half-visible rules show
     * up between the real ones.  Form C of the reference set has a spurious rule
     * about 40 px into an 89 px row; a "longest run of equal gaps" scan stops at
     * it and silently drops the last four rows of the table, which then get read
     * against the wrong ground-truth rows and score as failures.
     *
     * So walk the rules as a lattice: step to the next one when the gap is the
     * current pitch, or two of them to bridge a rule the detector missed, and
     * ignore anything lying between lattice points.  The best ladder counts the
     * most rows for the fewest bridged holes and the most regular pitch, so a
     * run of noise cannot masquerade as a long table.
     *
     * Finally prune points that *split* a real row: if the rules either side of
     * a point are one pitch apart, the point between them is an artefact.
     *
     * The retained indices are returned rather than only the endpoints, because
     * the caller needs to slice by them: pruning keeps the ends of the block
     * unchanged, so slicing the *original* list by first..last would quietly put
     * every artefact back.
     */
    private fun longestEvenBlock(ys: List<Double>, pageH: Int): List<Int>? {
        val n = ys.size
        if (n < 3) return null
        val floor = max(4.0, pageH * 0.004)

        fun walk(start: Int, tol: Double): Pair<MutableList<Int>, Double>? {
            val seq = mutableListOf(start)
            var pitch = 0.0
            for (j in start + 1 until n) {
                val d = ys[j] - ys[seq.last()]
                if (d < floor) continue                 // duplicate or noise
                if (pitch == 0.0) { pitch = d; seq.add(j); continue }
                val k = Math.round(d / pitch).toInt()
                if (k < 1 || k > 2) continue            // between points, or too far
                if (abs(d - k * pitch) > tol * pitch) continue
                seq.add(j)
                pitch = 0.75 * pitch + 0.25 * (d / k)
            }
            return if (seq.size < 4) null else seq to pitch
        }

        var bestScore: List<Comparable<*>>? = null
        var best: Pair<MutableList<Int>, Double>? = null
        for (tol in doubleArrayOf(0.12, 0.18)) {
            for (start in 0 until n) {
                val r = walk(start, tol) ?: continue
                val (seq, pitch) = r
                if (pitch <= 0.0) continue
                val gaps = (0 until seq.size - 1).map { ys[seq[it + 1]] - ys[seq[it]] }
                val mult = gaps.map { max(1, Math.round(it / pitch).toInt()) }
                val resid = gaps.zip(mult).map { (g, m) ->
                    abs(g - m * pitch) / (m * pitch)
                }
                val reg = if (resid.isEmpty()) 0.0 else 1.0 - resid.average()
                val holes = mult.sum() - mult.size
                // rows counted, then fewest holes, then most regular, then longest
                val score: List<Comparable<*>> = listOf(
                    seq.size - 1, -holes, Math.round(reg * 1000), Math.round(ys[seq.last()] - ys[seq.first()])
                )
                if (bestScore == null || compareScores(score, bestScore!!) > 0) {
                    bestScore = score
                    best = r
                }
            }
        }
        val (seq, rawPitch) = best ?: return null

        // Re-estimate the pitch from the ladder before pruning: the running
        // average drifted towards the bridging gaps it accepted.
        var pitch = rawPitch
        if (seq.size > 3) {
            val d = (0 until seq.size - 1).map { ys[seq[it + 1]] - ys[seq[it]] }
            val medAll = d.sorted()[d.size / 2]
            val single = d.filter { it <= 1.45 * medAll }
            if (single.size >= 3) pitch = single.sorted()[single.size / 2]
        }
        var changed = true
        while (changed && seq.size > 3) {
            changed = false
            for (k in 1 until seq.size - 1) {
                val d = ys[seq[k + 1]] - ys[seq[k - 1]]
                if (abs(d - pitch) <= 0.28 * pitch) {
                    seq.removeAt(k)
                    changed = true
                    break
                }
            }
        }
        return seq.toList()
    }

    private fun compareScores(a: List<Comparable<*>>, b: List<Comparable<*>>): Int {
        for (i in a.indices) {
            @Suppress("UNCHECKED_CAST")
            val c = (a[i] as Comparable<Any>).compareTo(b[i] as Any)
            if (c != 0) return c
        }
        return 0
    }
}
