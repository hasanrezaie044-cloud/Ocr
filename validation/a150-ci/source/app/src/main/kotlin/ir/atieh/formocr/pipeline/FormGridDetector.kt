package ir.atieh.formocr.pipeline

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import ir.atieh.formocr.pipeline.layout.LayoutProposal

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
    // A printed rule does not run the full width of the *page*, only of the
    // *table*, and the table is usually inset with margins.  Demanding 55 % of
    // the page for a row to count threw away most of the real rules and left
    // 9 of 38 rows; 30 % is what the reference detector effectively needs.
    // Re-measured after the tilt sweep: 0.55 -> 9/38 rows, 0.30 -> correct on
    // flat scans but already down to 22 rows at half a degree of tilt, 0.25 ->
    // correct on every reference image AND tolerant of the residual tilt that
    // survives deskew.  0.15 and 0.12 look more tolerant still on the tilted
    // sweep but regress on a flat SnapScanner scan (38 -> 33 -> 29), because at
    // that threshold text runs start being counted as rules.  0.25 is the
    // point where neither failure happens.
    private val minRowCoverage: Float = 0.25f,
    private val minRuleSupport: Float = 0.30f,
    /**
     * Coverage a *vertical* rule needs, which is a much lower bar than a
     * horizontal one, and deliberately a separate parameter.
     *
     * A horizontal rule runs the full width of the table and survives
     * `openHorizontal`; a vertical rule runs the full height, but it is crossed
     * by every one of ~49 horizontal rules, and handwriting sits against it.
     * After `openVertical` the surviving column still has gaps wherever the
     * pen crossed it, so its coverage of the table height is genuinely low --
     * measured at 0.12-0.20 on a reference scan where the rules are visibly
     * continuous.  At 0.30 only 3-4 of the 12 vertical rules were found, and
     * the template then *extrapolated* the other eight from the row pitch.
     * That extrapolation is what put the 12th column boundary 89 px away from
     * the real rule in the on-device report.
     *
     * Lowering the shared threshold instead is not an option: the same 0.30
     * value is what makes the horizontal rule search pick out ~49 clean rules
     * out of the text, and dropping it there floods the row list with text
     * runs.
     */
    private val minColumnSupport: Float = 0.12f
) {

    companion object {
        /**
         * Share of the table height a column rule must be unbroken over before
         * the *live preview* counts it as a rule.
         *
         * Only the preview uses this.  The still-image detector keeps
         * [minColumnSupport] because it has the row pitch to cross-check a rule
         * against, and because its own coverage-based search is tuned around it.
         * The preview has no such check -- it only has the pixels -- so it uses
         * the stronger evidence: measured on rectified camera photos, real rules
         * show 0.55 and above, stacked text shows under 0.2.
         */
        /** Restore all template columns; do not silently export a visible subset. */
        internal fun strictColumns(grid: Grid, pageWidth: Int): Grid? {
            if (!grid.templateMatched) return grid
            val first = grid.firstVisibleColumn
            val last = first + grid.columns.size
            if (first !in 0..10 || last > 11) return null
            val anchors = grid.columnBounds
            val units = FormTemplate.CUMULATIVE
            val scale = (anchors.last() - anchors.first()).toDouble() / (units[last] - units[first])
            val left = anchors.first() - units[first] * scale
            val full = IntArray(12) { k ->
                if (k in first..last) anchors[k - first] else (left + units[k] * scale).roundToInt()
            }
            if (full.first() < 0 || full.last() > pageWidth || full.toList().zipWithNext().any { (a, b) -> b - a < 4 }) return null
            return grid.copy(columnBounds = full, columns = FormTemplate.COLUMNS.map { TableColumn.of(it) },
                firstVisibleColumn = 0, tableLeft = full.first(), tableRight = full.last())
        }

        /** Experimental still-frame refinement. Never resizes/warps the page or
         * changes rows. Rejects partial/ambiguous evidence as a whole; caller
         * preserves the original detector and all confirmed geometry.
         */
        internal fun refinePrintedColumns(grid: Grid, page: Gray): Grid {
            if (!grid.templateMatched || grid.columnBounds.size != 12 || grid.columns.size != 11 ||
                grid.rowTops.size < 21) return grid
            val bounds = measuredColumnBounds(page, grid.columnBounds, grid.rowTops.first(), grid.rowTops.last())
                ?: return grid
            if (bounds.contentEquals(grid.columnBounds)) return grid
            AppLog.add("هندسهٔ آزمایشی: ۱۲ مرز عمودی با پیکسل‌های همان فریم بازسنجی شد")
            return grid.copy(columnBounds = bounds, tableLeft = bounds.first(), tableRight = bounds.last())
        }

        internal fun measuredColumnBounds(page: Gray, previous: IntArray, top: Int, bottom: Int): IntArray? {
            if (previous.size != 12 || top < 0 || bottom >= page.h || bottom-top < 200 ||
                previous.toList().zipWithNext().any { (a,b) -> b-a < 12 }) return null
            val middle = (top+bottom)/2
            val radius = min(40, max(8, (page.w*.022).roundToInt()))
            val output = IntArray(12)
            for (k in previous.indices) {
                val candidates = mutableListOf<Pair<Int, Double>>()
                for (x in max(2,previous[k]-radius)..min(page.w-3,previous[k]+radius)) {
                    var best = 0.0
                    for (slope in doubleArrayOf(-.005, 0.0, .005)) {
                        var hits = 0
                        var total = 0
                        val bands = IntArray(4)
                        val counts = IntArray(4)
                        for (y in top..bottom step 4) {
                            val xx = x + ((y-middle)*slope).roundToInt()
                            if (xx < 1 || xx >= page.w-1) continue
                            val band = min(3, (y-top)*4/(bottom-top+1))
                            val dark = (xx-1..xx+1).any { page[it,y] < 180 }
                            counts[band]++; total++
                            if (dark) { hits++; bands[band]++ }
                        }
                        if (total > 0 && bands.indices.all { counts[it] > 0 && bands[it].toDouble()/counts[it] >= .45 }) {
                            best = max(best, hits.toDouble()/total)
                        }
                    }
                    if (best >= .65) candidates.add(x to best)
                }
                if (candidates.isEmpty()) return null
                val peak = candidates.maxOf { it.second }
                val supported = candidates.filter { it.second >= peak-.025 }.map { it.first }
                // Two competing distant strokes are ambiguous, not permission to guess.
                if (supported.last()-supported.first() > 10) return null
                output[k] = supported[supported.size/2]
            }
            for (k in 1..11) {
                val oldWidth = previous[k]-previous[k-1]
                val width = output[k]-output[k-1]
                if (width < 12 || width < oldWidth*.65 || width > oldWidth*1.35) return null
            }
            return output
        }

        /** Compare retries on the SAME image. Extra rows are not stronger evidence.
         * A high-hit crop must not win by throwing away a substantial measured
         * table span (the 24-vs-41 retry in scan97).
         */
        internal fun selectRecognitionGrid(candidates: List<Grid>, pageWidth: Int? = null): Grid? {
            val valid = candidates.filter { g ->
                g.rowTops.size >= 2 && g.columnBounds.size >= 2 &&
                    g.rowTops.toList().zipWithNext().all { (a,b) -> b > a } &&
                    g.columnBounds.toList().zipWithNext().all { (a,b) -> b > a } &&
                    g.confidence.isFinite() && g.pitch.isFinite() && g.scale.isFinite() &&
                    (pageWidth == null || recognitionCandidateUsable(g, pageWidth))
            }
            val plausible = valid.filter { it.rows >= 20 }
            val pool = plausible.ifEmpty { valid }
            val maxSpan = pool.maxOfOrNull { it.rowTops.last()-it.rowTops.first() } ?: return null
            fun complete(g: Grid) = g.rowTops.last()-g.rowTops.first() >= maxSpan*.85
            fun regularity(g: Grid): Double {
                val gaps = g.rowTops.toList().zipWithNext { a,b -> b-a }.sorted()
                val median = gaps[gaps.size/2].toDouble()
                return gaps.count { abs(it-median) <= median*.25 }.toDouble()/gaps.size
            }
            return pool.maxWithOrNull(compareBy<Grid>(
                { if (complete(it)) 1 else 0 },
                { if (it.templateMatched) 1 else 0 },
                { it.ruleHits.toDouble()/it.columnBounds.size },
                { regularity(it) },
                { it.confidence }
            ))
        }

        /** Apply the existing duplicate-sliver rejection BEFORE retry ranking.
         * An unusable generic grid must not set maxSpan and suppress valid
         * template candidates, only to be rejected after the selection.
         * Recoverable measured windows keep their existing repair path.
         */
        internal fun recognitionCandidateUsable(grid: Grid, pageWidth: Int): Boolean =
            grid.templateMatched || grid.rows < 20 ||
                !PrintedRuleEvidence.hasDuplicateSlivers(grid.columnBounds, pageWidth) ||
                PrintedRuleEvidence.fullFormWindow(grid.columnBounds, pageWidth) != null

        /** Repair only a measured double-height final band of the 40-row work form.
         * Never append a fictitious row outside the measured table borders.
         */
        internal fun recoverLastDataRow(grid: Grid, headerRows: Int, page: Gray? = null): Grid {
            if (!grid.templateMatched || page == null || grid.rows-headerRows >= 40) return grid
            val heights = (headerRows until grid.rows - 1)
                .map { grid.rowTops[it + 1] - grid.rowTops[it] }.filter { it >= 6 }.sorted()
            if (heights.isEmpty()) return grid
            val typical = heights[heights.size / 2]
            val last = grid.rowTops.lastIndex
            val height = grid.rowTops[last] - grid.rowTops[last - 1]
            if (height < typical * 1.6 || height > typical * 2.5 || height < 12) return grid
            val expectedMiddle = (grid.rowTops[last - 1] + grid.rowTops[last]) / 2
            val left = grid.columnBounds.first().coerceAtLeast(0)
            val right = grid.columnBounds.last().coerceAtMost(page.w-1)
            if (right-left < 40) return grid
            val radius = max(2,(typical*.10).roundToInt())
            // Require an actual printed separator in several independent spans.
            // A tall blank margin or a text baseline must not become a new row.
            val supported = (expectedMiddle-radius..expectedMiddle+radius).filter { y ->
                y in 1 until page.h-1 && (0 until 4).all { part ->
                    val a = left+(right-left)*part/4
                    val b = left+(right-left)*(part+1)/4
                    (a until b).count { x -> (y-1..y+1).any { yy -> page[x,yy] < 180 } } >= (b-a)*.65
                }
            }
            if (supported.isEmpty()) {
                AppLog.add("جدول: باند انتهایی بلند است ولی خط چاپی میانی پشتیبانی نشد؛ ردیف اضافه نشد")
                return grid
            }
            val middle = supported.minByOrNull { abs(it-expectedMiddle) }!!
            val lines = grid.rowTops.toMutableList().apply { add(last, middle) }.toIntArray()
            val slopes = grid.rowSlopes.toMutableList().apply {
                add(last, (grid.rowSlopes.getOrElse(last - 1) { 0f } +
                    grid.rowSlopes.getOrElse(last) { 0f }) / 2f)
            }.toFloatArray()
            AppLog.add("جدول: باند آخر دوبرابر بود؛ خط میانی با شاهد چاپی در چهار بخش تصویر بازیابی شد")
            return grid.copy(rowTops = lines, rowSlopes = slopes, layoutAssisted = true)
        }

        const val MIN_RULE_CONTINUITY = 0.45f
    }

    /** Detected geometry, in the plane of the image that was passed in. */
    data class Grid(
        val columnBounds: IntArray,       // size = visibleColumns + 1
        val columns: List<TableColumn>,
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
        val centreX: Float = tableLeft + (tableRight - tableLeft) / 2f,
        /**
         * True when the columns came from the printed template and every
         * boundary was checked against a real rule.  False means the columns
         * are *measured* vertical strokes of some table we have no model of:
         * usable, but not a claim about which column is the date.
         */
        val templateMatched: Boolean = true,
        /**
         * True when at least one row boundary came from the layout scorer rather
         * than from a measured printed rule.  Recorded, not hidden: an assisted
         * grid must be reportable as such.
         */
        val layoutAssisted: Boolean = false,
        /**
         * True when the first/last row boundary was *recovered* from the
         * vertical rules rather than from a measured horizontal rule.
         *
         * A table's vertical rules run the full height of the table, so their
         * ink extent is independent evidence of where the table starts and
         * ends.  When a horizontal border is clipped by the page edge, faint,
         * or broken, the ladder of horizontal rules stops one pitch early and
         * the last data row vanishes from the output — which is exactly a
         * 38-row form reported as 37.  These flags keep that recovery visible
         * instead of silently inventing a row.
         */
        val recoveredTop: Boolean = false,
        val recoveredBottom: Boolean = false,
        val inferredRowBoundaries: Set<Int> = emptySet()
    ) {
        val rows: Int get() = rowTops.size - 1
    }

    /**
     * The table's vertical extent, measured from the vertical rules themselves:
     * `[firstRow, lastRow]` as the *median* of each rule's own ink span.
     *
     * The median, not the outermost row, is what makes this safe on a real
     * scan.  A photographed page is never perfectly level: the rules are ruled
     * with a residual tilt, so the leftmost rule ends a pitch below the
     * midline and the rightmost a pitch above it.  Taking "the last row on
     * which most rules are inked" would therefore report a table bottom up to a
     * pitch too low on every tilted capture and invent a row -- measured on the
     * repository's reference scans, that is exactly what a majority vote did
     * (39 rows instead of 38, and the extra row pushed the column template off
     * by 3 % so eleven columns came out as fifteen).  The median of per-rule
     * spans is the tilted line's value at the page's centre, which is where
     * [Grid.tableBottom] is defined too.
     *
     * A rule crossed by the pen may end early; the median ignores that as well.
     *
     * @return null when fewer than two rules carry any ink.
     */
    private fun verticalRuleExtent(ink: Gray, rules: List<Int>): IntArray? {
        val starts = ArrayList<Int>(rules.size)
        val ends = ArrayList<Int>(rules.size)
        for (x in rules) {
            val from = max(0, x - 2)
            val to = min(ink.w - 1, x + 2)
            var first = -1
            var last = -1
            var inked = 0
            for (y in 0 until ink.h) {
                var hit = false
                for (xx in from..to) {
                    if (ink.data[y * ink.w + xx].toInt() != 0) {
                        hit = true
                        break
                    }
                }
                if (hit) {
                    if (first < 0) first = y
                    last = y
                inked++
                }
            }
            // A rule that is only a few pixels long is text or noise, not a rule.
            if (first >= 0 && inked >= 8) {
                starts += first
                ends += last
            }
        }
        if (starts.size < 2) return null
        starts.sort()
        ends.sort()
        return intArrayOf(starts[starts.size / 2], ends[ends.size / 2])
    }

    private data class HLine(val yAtMid: Double, val slope: Double, val support: Double)
    private data class VLine(val xAtMid: Double, val slope: Double, val support: Double)

    /**
     * One candidate placement of the column template.
     *
     * Ordering matters and is deliberate: boundaries that land on a real rule
     * first (that is the actual evidence), then how many fall on the page (a
     * fit that hangs half its template off the left edge is useless even if it
     * scores well), and only then the raw distance error, which is dominated by
     * boundaries that have no rule near them at all.
     */
    private class Fit(
        val hits: Int,
        val onPage: Int,
        val err: Double,
        val first: Int,
        val pred: DoubleArray,
        val anchorDesc: String
    ) {
        fun betterThan(o: Fit): Boolean = when {
            hits != o.hits -> hits > o.hits
            onPage != o.onPage -> onPage > o.onPage
            else -> err < o.err
        }
    }

    /**
     * [assist] is the layout scorer's opinion on where the row and column
     * boundaries are, or null when no layout model is in production.
     *
     * It is used the narrow way the measurement supports: *measured* rules stay
     * authoritative, and a proposal only fills a gap where a rule is broken,
     * faint or missing.  The scorer was not allowed to move a detected rule even
     * on the synthetic corpus where it scores 0.59 row F1 against 0.58 — a
     * two-point margin is not licence to overwrite the evidence.
     */
    fun detect(gray: Gray, assist: LayoutProposal? = null): Grid? = detectMask(gray, assist)

    /** Only recognition uses native multi-pass retries; page/camera probing stays unchanged. */
    fun detectForRecognition(gray: Gray, assist: LayoutProposal? = null): Grid? {
        val candidates = mutableListOf<Grid>()
        detect(gray, assist)?.let { candidates.add(it) }
        try {
            OpenCvGridThresholds.each(gray) { label, mask ->
                val candidate = detectMask(gray, assist, mask)
                AppLog.add("جدول: پاس $label → ${candidate?.rows ?: 0} ردیف، مرز=${candidate?.ruleHits ?: 0}")
                if (candidate != null) candidates.add(candidate)
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Throwable) { AppLog.add("جدول: بازگشت به تشخیص JVM پس از خطای پاس بومی",e) }
        val excluded = candidates.count { !recognitionCandidateUsable(it, gray.w) }
        if (excluded > 0) AppLog.add("جدول: $excluded پاس ژنریک با مرزهای تکراریِ بازیابی‌ناپذیر پیش از رتبه‌بندی حذف شد؛ سایر پاس‌ها مستقل بررسی می‌شوند")
        val best = selectRecognitionGrid(candidates, gray.w)
        if (best != null) AppLog.add("جدول: انتخاب پاس با حفظ گستره و شواهد مرز؛ ${best.rows} ردیف، مرز=${best.ruleHits}/${best.columnBounds.size}")
        val selected = best
        if (selected != null && !selected.templateMatched && selected.rows >= 20) {
            val measured = PrintedRuleEvidence.fullFormWindow(selected.columnBounds,gray.w)
            if (measured != null) {
                AppLog.add("جدول: مرزهای تکراری با شواهد اندازه‌گیری‌شده ادغام شد؛ ۱۱ ستون با نسبت مستقل از ارتفاع ردیف")
                return selected.copy(columnBounds=measured,columns=FormTemplate.COLUMNS.map { TableColumn.of(it) },
                    templateMatched=true,firstVisibleColumn=0,ruleHits=12,confidence=.8f,
                    tableLeft=measured.first(),tableRight=measured.last())
            }
            if (PrintedRuleEvidence.hasDuplicateSlivers(selected.columnBounds,gray.w)) {
                AppLog.add("جدول رد شد: مرزهای نزدیک تکراری و تطبیق نامطمئن؛ تنظیم دستی کادر لازم است")
                return null
            }
        }
        return best
    }

    private fun detectMask(gray: Gray, assist: LayoutProposal? = null, suppliedInk: Gray? = null): Grid? {
        val robust = suppliedInk != null
        val flat = ImageOps.flattenBackground(gray, radius = max(8, min(gray.w, gray.h) / 60))
        // window 41 / k 0.5 measured on the reference scans: this is the point
        // where the printed rules separate from the paper without the mask
        // filling in.  Both numbers are consequences of the corrected local
        // threshold in ImageOps.adaptiveInk, not independent tuning.
        val ink = suppliedInk ?: ImageOps.adaptiveInk(flat, window = 41, k = 0.50)
        // Ink coverage is the single most diagnostic number in this stage: a
        // value near zero means the threshold found no print at all, a value
        // near one means it saturated and there are no rules left, and the
        // healthy range for this form is roughly 0.05-0.20.
        val inkCoverage = ink.data.count { it.toInt() != 0 }.toDouble() / (ink.w * ink.h)

        // ---- horizontal rules -------------------------------------------
        //
        // Coverage is measured against the *table's* width, not the page's.
        //
        // A printed rule spans the table.  On a scan cropped tightly to the
        // paper those are nearly the same, which is why the page width worked
        // there.  On a rectified photograph the page is 1308 px wide while the
        // table inside it is about 1250 -- and more importantly the rectified
        // page keeps the *photograph's* aspect, so there are wide white margins
        // where the desk was.  Measured on a rectified reference photo: the
        // longest rule reaches only 25 % of the page width, so no row could ever
        // clear a 30 % bar and detection returned zero rows on an image where
        // the table was perfectly readable.
        //
        // The denominator is the span of the ink mask's occupied columns, which
        // is the table's own extent and costs one extra pass.
        val hSpan = ImageOps.inkColumnSpan(ink)
        val hWidth = max(1, hSpan[1] - hSpan[0])
        var hMask = ImageOps.openHorizontal(ink, max(if(robust) 50 else 24, hWidth / 28))
        var hCov = ImageOps.rowCoverage(hMask, hSpan[0], hSpan[1], dilate = false)
        var hRows = findRuleRows(hCov, minRowCoverage)

        // ---- second pass, for lines that are faint or broken into dashes ----
        //
        // The first pass opens the ink with a kernel about 1/28 of the table's
        // width, which deletes everything that is not a long run — a rule that
        // is printed faintly, or interrupted where the scan is light, arrives as
        // several short runs and is dropped.  That is the "faint lines" case, and
        // the cure is the standard one: a *closing* with a longer horizontal
        // kernel bridges the gaps, and the usual opening then finds the rule.
        // (OpenCV's `MORPH_CLOSE` with a (40,1) element, on this binary mask.)
        // Coverage is read with a lower bar afterwards, because a bridged rule
        // is real ink that is simply less dense.
        //
        // Only ever reached when the first pass found no table at all: a page
        // that already has four rules is measured exactly as before, so the
        // bench's numbers cannot move.
        if (hRows.size < if(robust) 3 else 4) {
            val bridge = max(40, hWidth / 14)
            val mask2 = ImageOps.openHorizontal(ImageOps.closeHorizontal(ink, bridge), max(if(robust) 50 else 24, hWidth / 28))
            val cov2 = ImageOps.rowCoverage(mask2, hSpan[0], hSpan[1], dilate = false)
            val rows2 = findRuleRows(cov2, minRowCoverage * 0.75f)
            if (rows2.size >= if(robust) 3 else 4) {
                AppLog.add(
                    "تشخیص جدول: پاس اول ${hRows.size} خط افقی؛ هستهٔ پل‌زن $bridge px " +
                        "با آستانهٔ ${"%.2f".format(minRowCoverage * 0.75f)} → ${rows2.size} خط"
                )
                hMask = mask2
                hCov = cov2
                hRows = rows2
            }
        }

        if (hRows.size < if(robust) 3 else 4) {
            // This is the failure the device reported, and the message now
            // carries the numbers needed to tell its causes apart.
            //
            // A full-page scan has an ink span of nearly the whole width and a
            // peak coverage around 0.9.  A camera photo whose sheet was *not*
            // cut out of the frame has an ink span covering the desk too -- also
            // nearly the whole width -- and the peak coverage drops to 0.4-0.5
            // because the rules now only cover the paper's share of it.  Those
            // two look identical in "only 3 rules found" and are different bugs,
            // so the span and its share of the page are printed with it.
            val spanShare = 100.0 * hWidth / gray.w
            val strokeLen = max(if(robust) 50 else 24, hWidth / 28)
            AppLog.add(
                "تشخیص جدول: فقط ${hRows.size} خط افقی (حداقل ۴)؛ " +
                    "پوشش بیشینه=${"%.2f".format(hCov.maxOrNull() ?: 0f)} " +
                    "آستانه=$minRowCoverage طول‌جوهر=$strokeLen"
            )
            AppLog.add(
                "تشخیص جدول: ناحیهٔ جوهر x=[${hSpan[0]}..${hSpan[1]}] " +
                    "(${"%.0f".format(spanShare)}٪ عرض ${gray.w}px)؛ " +
                    if (spanShare > 90.0) {
                        "اگر این عکس دوربین است، برگه از فریم بیرون نرفته و پس‌زمینه " +
                            "با جدول قاطی شده؛ برگه را کامل در کادر بگیرید."
                    } else {
                        "ناحیهٔ جوهر باریک‌تر از صفحه است؛ احتمالاً جدول در کادر نیست."
                    }
            )
            return null
        }

        // pick the longest evenly-spaced block = the table body
        val kept = longestEvenBlock(hRows.map { it.first.toDouble() }, gray.h, if(robust) 8 else 2, if(robust) 3 else 4)
        if (kept == null) {
            AppLog.add("تشخیص جدول: ${hRows.size} خط افقی بود ولی هیچ نردبان منظمی نداشتند")
            return null
        }
        val bodyTops = kept.map { hRows[it] }
        val assistRowsY = assist?.let { rowsToPixels(it.rows, gray.h) } ?: emptyList()
        var mergedTops = mergeAssistRows(bodyTops.map { it.first }, assistRowsY)
        val assistedRows = mergedTops.size - bodyTops.size
        if (assistedRows > 0) {
            AppLog.add(
                "تشخیص جدول: ${assistedRows} مرز ردیف از مدل ساختار جدول " +
                    "(${"%.2f".format(assist?.confidence ?: 0f)}) پیشنهاد شد؛ " +
                    "خطوط اندازه‌گیری‌شده جابه‌جا نشدند"
            )
        }
        var rows = mergedTops.size - 1
        // The form has 28-42 data rows, depending on the month, but the table
        // engine is deliberately not specialised to it: any ruled table with
        // 5..200 rows is accepted.  A lattice with fewer than five rungs is a
        // *failed* detection, not a short table.
        if (!robust && rows < 5) {
            AppLog.add("تشخیص جدول: نردبان فقط $rows ردیف (حداقل ۵)")
            return null
        }
        if (rows > 200) {
            AppLog.add("تشخیص جدول: نردبان $rows ردیف؛ جدول‌ها تا ۲۰۰ ردیف پشتیبانی می‌شوند")
            return null
        }
        var yTop = mergedTops.first()
        var yBottom = mergedTops.last()
        var pitch = (yBottom - yTop).toDouble() / rows

        // ---- vertical rules ---------------------------------------------
        var vMask = ImageOps.openVertical(ink, max(20, (yBottom - yTop) / 26))
        var vCovRaw = ImageOps.columnCoverage(vMask, yTop, yBottom, dilate = false)
        var vCov = dropBorderArtefacts(ink, vCovRaw, yTop, yBottom)
        var vRules = findRuleColumns(vCov, minColumnSupport, max(5, gray.w / 220))
        // The same second pass, vertically: a column rule broken by a shadow is
        // one column too few, and one column too few renumbers every value on
        // the row.  Only reached when the first pass found fewer than two.
        if (vRules.size < 2) {
            val bridge = max(30, (yBottom - yTop) / 13)
            val mask2 = ImageOps.openVertical(ImageOps.closeVertical(ink, bridge), max(20, (yBottom - yTop) / 26))
            val cov2r = ImageOps.columnCoverage(mask2, yTop, yBottom, dilate = false)
            val cov2 = dropBorderArtefacts(ink, cov2r, yTop, yBottom)
            val cols2 = findRuleColumns(cov2, minColumnSupport * 0.75f, max(5, gray.w / 220))
            if (cols2.size >= 2) {
                AppLog.add(
                    "تشخیص جدول: پاس اول ${vRules.size} خط عمودی؛ هستهٔ پل‌زن $bridge px → " +
                        "${cols2.size} خط"
                )
                vMask = mask2
                vCovRaw = cov2r
                vCov = cov2
                vRules = cols2
            }
        }
        if (vRules.size < 2) {
            AppLog.add(
                "تشخیص جدول: فقط ${vRules.size} خط عمودی (حداقل ۲)؛ " +
                    "پوشش بیشینه=${"%.2f".format(vCov.maxOrNull() ?: 0f)} آستانه=$minColumnSupport"
            )
            return null
        }

        if(robust) {
            val measured = mergedTops.size - 1
            mergedTops = RowRecovery.interpolate(mergedTops) { a,b -> RowRecovery.hasCellContent(ink, vRules, a,b) }
            if(mergedTops.size - 1 > measured) AppLog.add("Detected $measured rows but span suggests ${mergedTops.size - 1}; interpolated ${mergedTops.size - 1 - measured} missing rows.")
            rows = mergedTops.size - 1
            yBottom = mergedTops.last()
            pitch = (yBottom-yTop).toDouble()/rows
        }

        // ---- table extent from the vertical rules ------------------------
        //
        // Root cause of the missing row: the row ladder is built from the
        // *horizontal* rules alone, so a table whose top or bottom border is
        // clipped by the page edge, printed faintly, or broken by the scanner
        // loses its final row with no error anywhere -- 38 real rows come out
        // as 37 and every cell of the last row silently disappears.
        //
        // The vertical rules do not share that failure mode: they span the
        // whole table, so their ink extent is a second, independent measurement
        // of where the table ends.  When that extent continues at least half a
        // row pitch past the last measured horizontal rule, the missing
        // boundary is added at the measured extent -- not at `last + pitch`,
        // which would be an assumption about row height rather than a
        // measurement.  Both recoveries are recorded on the [Grid].
        var recoveredTop = false
        var recoveredBottom = false
        val extent = verticalRuleExtent(ink, vRules)
        if (robust && mergedTops.size in 3..6 && extent != null && vRules.size >= 3) {
            val supportedBottom = if(RowRecovery.hasCellContent(ink, vRules, yBottom, extent[1])) extent[1] else yBottom
            val expanded = RowRecovery.extend(mergedTops, extent[0], supportedBottom, gray.h)
            recoveredTop = expanded.first() < mergedTops.first()
            recoveredBottom = expanded.last() > mergedTops.last()
            if(expanded.size > mergedTops.size) {
                AppLog.add("جدول: ${expanded.size - mergedTops.size} مرز از امتداد خطوط عمودی بازیابی شد")
                mergedTops = expanded
                rows = mergedTops.size - 1
                yTop = mergedTops.first(); yBottom = mergedTops.last()
                pitch = (yBottom-yTop).toDouble()/rows
            }
        }
        if (extent != null && pitch > 1.0) {
            val bottom = extent[1]
            // A recovery is a *small* continuation: more than 1.6 pitches
            // below the last rule is not a clipped border but a page edge or a
            // text column mistaken for a rule, and adding a boundary there
            // would invent rows -- the opposite of the bug being fixed.
            if ((!robust || rows < 40) && bottom > yBottom + 0.5 * pitch && bottom <= yBottom + 1.6 * pitch &&
                bottom <= gray.h - 2 && (!robust || RowRecovery.hasCellContent(ink, vRules, yBottom, bottom))
            ) {
                mergedTops = mergedTops + bottom
                recoveredBottom = true
            }
            val top = extent[0]
            if ((!robust || mergedTops.size - 1 < 40) && top < yTop - 0.5 * pitch && top >= yTop - 1.6 * pitch && top >= 1) {
                mergedTops = listOf(top) + mergedTops
                recoveredTop = true
            }
            if (recoveredTop || recoveredBottom) {
                rows = mergedTops.size - 1
                yTop = mergedTops.first()
                yBottom = mergedTops.last()
                pitch = (yBottom - yTop).toDouble() / rows
                AppLog.add(
                    "تشخیص جدول: مرز " +
                        listOfNotNull(
                            if (recoveredTop) "بالا" else null,
                            if (recoveredBottom) "پایین" else null
                        ).joinToString(" و ") +
                        " از امتداد خطوط عمودی بازیابی شد " +
                        "(جدول y=[$yTop..$yBottom]، ${rows} ردیف، " +
                        "pitch=${"%.1f".format(pitch)})؛ " +
                        "خط افقی آن مرز در تصویر پیدا نشده بود"
                )
            }
        }

        if(robust) {
            val measuredBoundaries = bodyTops.map { it.first }
            val physicalGaps = measuredBoundaries.zipWithNext { a,b -> b-a }.sorted()
            val physicalPitch = physicalGaps[physicalGaps.size/2].toDouble()
            val trimmed = RowRecovery.trimTrailingWhitespace(mergedTops) { a,b ->
                // A threshold mask can erase faint text without erasing the
                // printed row. Blank OCR/content is not permission to drop it.
                RowRecovery.preservesMeasuredBand(measuredBoundaries,a,b,physicalPitch) ||
                    RowRecovery.hasCellContent(ink, vRules, a,b)
            }
            if(trimmed.size < mergedTops.size) {
                AppLog.add("جدول: ${mergedTops.size - trimmed.size} ردیف سفید انتهایی حذف شد")
                mergedTops = trimmed
                rows = trimmed.size - 1
                yBottom = trimmed.last()
                pitch = (yBottom-yTop).toDouble()/rows
                recoveredBottom = false
            }
        }

        if(robust && rows < 3) {
            AppLog.add("تشخیص جدول: نردبان فقط $rows ردیف (حداقل ۳)")
            return null
        }

        // ---- scale + column window --------------------------------------
        val scale = FormTemplate.WIDTH_PER_PITCH * pitch / FormTemplate.TOTAL_UNITS
        if (scale <= 0.0) return null
        AppLog.add(
            "تشخیص جدول: ${rows} ردیف، pitch=${"%.1f".format(pitch)}، " +
                "${vRules.size} خط عمودی، scale=${"%.4f".format(scale)}، " +
                "ضخامت جوهر=${"%.3f".format(inkCoverage)}"
        )
        val tol = max(8.0, 0.035 * FormTemplate.TOTAL_UNITS * scale / 11.0)

        // ---- fit the template, trying every rule as the anchor --------------
        //
        // This used to anchor on `vRules.first()` only, and that was the defect
        // behind "9 columns" on a scan whose 12 real boundaries were all
        // present.
        //
        // `findRuleColumns` legitimately returns the *image border* as a rule:
        // on a scan of the full page the frame is a strong vertical edge that
        // covers the whole table height.  Measured on the user's own image the
        // rule list was
        //     3, 77, 160, 291, 436, 598, 726, 806, 887, 1159, ...
        // where 77..1610 are the twelve real column boundaries and 3 is the
        // picture's edge.  Anchoring on 3 offset the whole template by 74 px,
        // so the "best" fit had 2 hits and started at the fourth column --
        // which is exactly the `اولین‌ستون=2` and `9 ستون` in the report.
        //
        // Every rule is now a candidate anchor, and the fit is scored on how
        // many predicted boundaries land on a real rule, then on how many land
        // inside the page.  With the border rule present this finds
        // anchor=887, first=7, **12/12 hits, 11 columns, max error 7 px**.
        //
        // The cost is rules x columns = 14 x 12 = 168 distance checks; nothing.
        var best: Fit? = null
        for (ai in vRules.indices) {
            val anchor = vRules[ai]
            for (first in 0 until FormTemplate.COLUMN_UNITS.size) {
                val x0 = anchor - FormTemplate.CUMULATIVE[first] * scale
                val pred = DoubleArray(FormTemplate.CUMULATIVE.size) {
                    x0 + FormTemplate.CUMULATIVE[it] * scale
                }
                // A template that collapses, or whose right edge is far left of
                // the page, is not this table.
                val spanPred = pred.last() - pred.first()
                val spanObs = vRules.last() - vRules.first()
                if (spanPred < 0.55 * spanObs) continue
                if (pred.last() < 0.30 * gray.w) continue

                var hits = 0
                var err = 0.0
                var onPage = 0
                for (p in pred) {
                    val d = vRules.minOf { abs(it - p) }
                    if (d <= tol) hits++
                    if (p >= -10.0 && p <= gray.w + 10.0) onPage++
                    err += d
                }
                val cand = Fit(hits, onPage, err, first, pred, "vRules[$ai]=$anchor")
                if (best == null || cand.betterThan(best!!)) best = cand
            }
        }
        // ---- is the work-form template a match at all? -------------------
        //
        // The template is a *prior*, not a requirement: when the page really is
        // the work form most predicted boundaries land on real rules.  When it
        // does not — a generic ruled table, a different form, a badly cropped
        // page — forcing the template produces exactly the column-shift bug this
        // detector is otherwise famous for, so we fall back to a generic grid
        // built straight from the measured vertical rules instead.
        val templateUsable = best != null && best!!.hits >= max(4, (FormTemplate.CUMULATIVE.size + 1) / 2)
        if (templateUsable && best != null) {
            val pred = best.pred
            AppLog.add(
                "تشخیص جدول: لنگر=${best.anchorDesc} تطابق=${best.hits}/${pred.size} " +
                    "داخل‌صفحه=${best.onPage}"
            )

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
            // `bounds[k]` is the image x of *template boundary* k, so
            // `visibleIdx` holds template boundary indices, not column indices.
            // Column i spans boundaries i and i+1.
            val firstRule = visibleIdx.first()
            val lastRule = visibleIdx.last()
            val cols = FormTemplate.columnsForWindow(firstRule, lastRule - firstRule)
                .map { TableColumn.of(it) }
            if (cols.isEmpty()) return null
            val cut = bounds.slice(visibleIdx.first()..visibleIdx.last()).toIntArray()

            val confidence = ((best.hits.toFloat() / pred.size) * 0.7f +
                min(1f, vRules.size / 10f) * 0.3f).coerceIn(0f, 1f)

            val rowTopsArr = mergedTops.toIntArray()
            val centre = (cut.first() + cut.last()) / 2f
            val slopes = FloatArray(rowTopsArr.size) { i ->
                ruleSlope(hMask, rowTopsArr[i], cut.first(), cut.last(), centre, gray.h)
            }

            return Grid(
                columnBounds = cut,
                columns = cols,
                rowTops = rowTopsArr,
                inferredRowBoundaries = if(robust) rowTopsArr.indices.filter { rowTopsArr[it] !in bodyTops.map { line -> line.first } }.toSet() else emptySet(),
                rowSlopes = slopes,
                centreX = centre,
                tableTop = yTop,
                tableBottom = yBottom,
                tableLeft = cut.first(),
                tableRight = cut.last(),
                scale = scale,
                pitch = pitch,
                ruleHits = best.hits,
                firstVisibleColumn = firstRule,
                confidence = confidence,
                layoutAssisted = assistedRows > 0 || (robust && mergedTops.any { y -> bodyTops.none { it.first == y } }),
                recoveredTop = recoveredTop,
                recoveredBottom = recoveredBottom
            )
        }

        // ---- generic ruled table (1..20 columns) -------------------------
        //
        // No template: the detected vertical rules are the column boundaries
        // themselves.  This is what lets the app OCR a *different* printed or
        // hand-ruled table instead of insisting it is the work form.
        if (vRules.size < 2) {
            AppLog.add("تشخیص جدول: نه قالب تطبیق کرد و نه خط عمودی کافی بود (${vRules.size})")
            return null
        }
        if (vRules.size - 1 > 20) {
            AppLog.add("تشخیص جدول: ${vRules.size - 1} ستون — بیش از ۲۰ ستون؛ رد شد")
            return null
        }
        /*
         * A table needs *evidence*, not just a couple of long black strokes.
         *
         * The old floor was two vertical rules, which a desk edge and a shadow
         * boundary satisfy.  On the gallery import in the device report that is
         * exactly what happened: the whole frame went in (page never located),
         * four rules' worth of furniture was found, and the app cut a 38-row
         * page of desk into fourteen invented columns and 287 cells.  A CSV
         * with fourteen confident-looking columns is worse than a refusal.
         *
         * Four columns and four rows spanning a quarter of the page is the
         * smallest thing that is still recognisably a table.  Below that the
         * detector returns null, and the caller refuses the document instead of
         * guessing.
         */
        val gSpan = (vRules.last() - vRules.first()).toFloat()
        if (vRules.size < 5 || mergedTops.size < 5 || gSpan < gray.w * 0.25f) {
            AppLog.add(
                "تشخیص جدول: شواهد کافی برای جدول ژنریک نبود " +
                    "(خط عمودی=${vRules.size}، خط افقی=${mergedTops.size}، " +
                    "پهنا=${gSpan.toInt()} از ${gray.w})"
            )
            return null
        }
        AppLog.add(
            "تشخیص جدول: قالب تطبیق نکرد؛ استفاده از ${vRules.size - 1} ستون ژنریک " +
                "(خطوط عمودی اندازه‌گیری‌شده)"
        )
        val gCut = vRules.toIntArray()
        val gCols = (0 until vRules.size - 1).map { TableColumn.generic(it) }
        val rowTopsArr = mergedTops.toIntArray()
        val centre = (gCut.first() + gCut.last()) / 2f
        val slopes = FloatArray(rowTopsArr.size) { i ->
            ruleSlope(hMask, rowTopsArr[i], gCut.first(), gCut.last(), centre, gray.h)
        }
        // Number of vertical strokes is not evidence of a correct column fit:
        // text and page borders can be mistaken for rules.  A generic table has
        // no validated semantic template, so never label it 100% confident.
        val confidence = (min(1f, vRules.size / 12f) * 0.4f + 0.1f).coerceIn(0f, 0.5f)
        return Grid(
            columnBounds = gCut,
            columns = gCols,
            rowTops = rowTopsArr,
                inferredRowBoundaries = if(robust) rowTopsArr.indices.filter { rowTopsArr[it] !in bodyTops.map { line -> line.first } }.toSet() else emptySet(),
            rowSlopes = slopes,
            centreX = centre,
            tableTop = yTop,
            tableBottom = yBottom,
            tableLeft = gCut.first(),
            tableRight = gCut.last(),
            scale = scale,
            pitch = pitch,
            ruleHits = best?.hits ?: 0,
            firstVisibleColumn = 0,
            confidence = confidence,
            templateMatched = false,
            layoutAssisted = assistedRows > 0 || (robust && mergedTops.any { y -> bodyTops.none { it.first == y } }),
            recoveredTop = recoveredTop,
            recoveredBottom = recoveredBottom
        )
    }


    /**
     * Row proposals in pixels, from page-normalised fractions.
     *
     * The proposal is computed on the page that was handed to the scorer, which
     * is the same rectified page this detector is looking at, so the mapping is
     * a plain scale — no per-cell arithmetic, no template units.
     */
    private fun rowsToPixels(rows: FloatArray, height: Int): List<Int> {
        if (rows.isEmpty()) return emptyList()
        val last = (height - 1).toFloat()
        return rows.map { (it * last).toInt().coerceIn(0, height - 1) }
    }

    /**
     * Merge proposed rows into measured ones, keeping the measured ones as-is.
     *
     * A proposal is only accepted if it sits at least a third of a row pitch
     * away from every measured rule: closer than that and it is describing a
     * rule we already have, and moving a real rule by half a row is the exact
     * class of error this project keeps fixing.  Proposals outside the measured
     * table extent are ignored for the same reason — the table's own outer rules
     * define where its rows may live.
     */
    private fun mergeAssistRows(measured: List<Int>, proposal: List<Int>): List<Int> {
        if (measured.size < 2 || proposal.size < 3) return measured
        val top = measured.first()
        val bottom = measured.last()
        if (bottom <= top) return measured
        val pitch = (bottom - top).toDouble() / (measured.size - 1)
        val tol = max(2.0, pitch * 0.34)
        val out = measured.toMutableList()
        for (y in proposal) {
            if (y <= top + tol || y >= bottom - tol) continue
            if (out.any { kotlin.math.abs(it - y) < tol }) continue
            out.add(y)
        }
        out.sort()
        // A "gap" narrower than half a pitch is not a row; merging must not
        // produce slivers where two proposals crowd a real rule.
        val cleaned = ArrayList<Int>(out.size)
        for (y in out) {
            if (cleaned.isEmpty() || y - cleaned.last() >= max(2, (pitch * 0.5).toInt())) cleaned.add(y)
        }
        return cleaned
    }

    /**
     * Locate the table's own extent and row/column count in a page.
     *
     * This is the *same* chain the still-image detector runs -- flatten, ink,
     * horizontal open, coverage over the table's own span, the ladder search,
     * then the vertical rules -- but it stops before fitting the column
     * template, because the live preview only needs to draw an outline and a
     * count.
     *
     * It exists because the preview used to have its own, weaker version of
     * this: a hard-coded 0.30 coverage threshold and a hand-rolled ladder walk.
     * Measured on three rectified camera photos it reported 52 rows and 1-2
     * columns, so the turquoise outline did not describe the table it was drawn
     * around -- and a guide that is confidently wrong is worse than none, which
     * is the rule this whole screen is supposed to follow.  Sharing the code is
     * the only way the outline and the final grid cannot disagree.
     */
    data class TableHint(
        val rows: Int,
        val columns: Int,
        val top: Int,
        val bottom: Int,
        val left: Int,
        val right: Int
    )

    fun hint(gray: Gray): TableHint? {
        if (gray.w < 120 || gray.h < 160) return null
        val flat = ImageOps.flattenBackground(gray, radius = max(8, min(gray.w, gray.h) / 60))
        val ink = ImageOps.adaptiveInk(flat, window = 41, k = 0.50)
        val span = ImageOps.inkColumnSpan(ink)
        // A table occupies a real share of the page.  If the ink span is a thin
        // strip the frame caught something else entirely.
        val width = span[1] - span[0]
        if (width < gray.w / 3) return null

        val hMask = ImageOps.openHorizontal(ink, max(20, width / 28))
        val hCov = ImageOps.rowCoverage(hMask, span[0], span[1], dilate = false)
        val rows = findRuleRows(hCov, minRowCoverage)
        if (rows.size < 6) return null
        val kept = longestEvenBlock(rows.map { it.first.toDouble() }, gray.h) ?: return null
        val tops = kept.map { rows[it].first }
        if (tops.size < 4) return null
        val top = tops.first()
        val bottom = tops.last()
        if (bottom - top < 200) return null

        val vMask = ImageOps.openVertical(ink, max(20, (bottom - top) / 26))
        val vCov = ImageOps.columnCoverage(vMask, top, bottom, dilate = false)
        val vRules = findRuleColumns(vCov, minColumnSupport, max(5, gray.w / 220))

        // ---- how complete is the lattice? --------------------------------
        //
        // The number of *detected* vertical rules is not the number of columns,
        // and reporting it as one was wrong: on a rectified camera photo it
        // produced 16-26 "columns" for a form that has eleven, because stacked
        // handwriting covers a column as thoroughly as a rule does.
        //
        // What can be stated honestly from pixels alone is whether the column
        // rules form the evenly-spaced ladder the template predicts.  When they
        // do, the spacing gives the boundary count.  When they do not, the
        // preview says "table found" with its row count and does not pretend to
        // know the number of columns -- the exact geometry is computed once, on
        // the still, where the row pitch cross-checks it.
        val consistent = evenLadder(vRules, tolerance = 0.25)
        var columns = 0
        if (consistent != null && consistent > 3) {
            columns = consistent
        }

        return TableHint(
            rows = tops.size - 1,
            columns = columns,
            top = top,
            bottom = bottom,
            left = span[0].coerceAtMost(vRules.first()),
            right = span[1].coerceAtLeast(vRules.last())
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
    /**
     * Remove column "rules" that are really the picture's own edge.
     *
     * Both camera photos and several of the reference scans carry a dark one- or
     * two-pixel column wherever the capture ends.  On the user's ۲۳۳۵۴۷ scan the
     * last pixel column reads 16-102 against paper at ~230, so [ImageOps.adaptiveInk]
     * marks it as ink from top to bottom and it survives `openVertical` with a
     * coverage of exactly 1.0: a perfect, perfectly fake, full-height rule
     * pinned to the image border.
     *
     * The template latches onto it, because a fit anchored on the border can be
     * slid along the page and still score the same.  Measured on that image, the
     * best fit put the date column's boundary at x=1717 -- 17 px outside a
     * 1700 px page -- so the date column was dropped and the scan reported five
     * columns where it visibly has six.
     *
     * The test is what the two have in common everywhere except the artefact:
     * a printed rule covers the *table* and stops there, while an edge artefact
     * covers the whole picture.  Measured on that image, 1689 (a real rule)
     * scores 0.31 over the image height and 1699 (the artefact) scores 1.00, so
     * the two are not close.  Only columns already inside the table band are
     * considered, so this cannot remove a rule that happens to be tall.
     */
    private fun dropBorderArtefacts(
        ink: Gray,
        coverage: FloatArray,
        yTop: Int,
        yBottom: Int
    ): FloatArray {
        val out = coverage.copyOf()
        for (x in out.indices) {
            if (out[x] < minColumnSupport) continue
            var overImage = 0
            for (y in 0 until ink.h) if (ink[x, y].toInt() != 0) overImage++
            val imageFraction = overImage.toFloat() / ink.h.coerceAtLeast(1)
            val bandFraction = (yBottom - yTop).toFloat() / ink.h.coerceAtLeast(1)
            // Ink covering more of the *whole picture* than the table itself
            // spans is not part of the table -- it is the frame.
            if (imageFraction > bandFraction * 1.6 && imageFraction > 0.85) {
                AppLog.add(
                    "تشخیص جدول: ستون x=$x کنار گذاشته شد " +
                        "(جوهر تمام‌قد تصویر=${"%.2f".format(imageFraction)} — لبهٔ تصویر)"
                )
                out[x] = 0f
            }
        }
        return out
    }

    /**
     * Length of the longest evenly-spaced run among [rules], in boundaries.
     *
     * "Evenly spaced" is judged relative to the run's own median gap, so a
     * cropped form whose first or last columns are missing still resolves: the
     * gaps inside the visible window are all equal.  Returns null when no run of
     * at least four boundaries is consistent, which is the honest answer for a
     * page where the vertical rules are not the template's.
     */
    internal fun evenLadder(rules: List<Int>, tolerance: Double): Int? {
        if (rules.size < 3) return null
        val sorted = rules.sorted()
        var best = 0
        for (s in sorted.indices) {
            val gaps = ArrayList<Double>()
            var last = sorted[s]
            for (j in s + 1 until sorted.size) {
                val d = (sorted[j] - last).toDouble()
                if (d < 6.0) continue
                gaps.add(d)
                if (gaps.size >= 3) {
                    val med = gaps.sorted()[gaps.size / 2]
                    // integer multiples are allowed: a missing middle rule
                    // should cost one boundary, not invalidate the run
                    val m = Math.round(d / med)
                    if (m >= 1 && m <= 2 && abs(d - m * med) <= tolerance * med) {
                        last = sorted[j]
                    } else continue
                } else {
                    last = sorted[j]
                }
            }
            if (last > sorted[s]) {
                val count = sorted.count { it in sorted[s]..last }
                if (count > best) best = count
            }
        }
        return if (best >= 4) best else null
    }

    internal fun findRuleRows(cov: FloatArray, thr: Float): List<Pair<Int, Float>> {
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

    internal fun findRuleColumns(cov: FloatArray, thr: Float, minGap: Int): List<Int> {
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
    internal fun longestEvenBlock(ys: List<Double>, pageH: Int, maxGap: Int = 2, minLines: Int = 4): List<Int>? {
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
                if (k < 1 || k > maxGap) continue            // between points, or too far
                if (abs(d - k * pitch) > tol * pitch) continue
                seq.add(j)
                pitch = 0.75 * pitch + 0.25 * (d / k)
            }
            return if (seq.size < minLines) null else seq to pitch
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
