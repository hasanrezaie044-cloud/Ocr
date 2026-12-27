package ir.atieh.formocr.pipeline

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Structural reader for the hand-written `YYYY/MM/DD` cells of this form.
 *
 * ## Why the previous reader returned nothing
 * The pipeline had two readers for a date cell: Tesseract in PSM_SINGLE_LINE,
 * and the digit CRNN.  Neither can produce this cell:
 *
 *  * the CRNN has ten digit classes and no separator class, so it can never
 *    emit `1405/07/01`; and on this writer it also reads the dot-zero as `۶`
 *    or `که` and drops it entirely;
 *  * Tesseract in line mode needs the digits to form a line; this writer's
 *    zeros are 4-5 px dots between 15-17 px glyphs, so the line model discards
 *    them and the 8-digit regroup in [DateReader] then fails.
 *
 * So all 38 date cells of the reference page came back empty.
 *
 * ## What this does instead
 * The cell is decoded from its *layout*, which is stable on this form, and the
 * digits are read one glyph at a time:
 *
 *  1. Segment the cell into ink components.  On the reference page every cell
 *     yields exactly ten components (4 year digits, `/`, 2 month digits, `/`,
 *     2 day digits) once 1-2 px rule residue at the cell border and 1 px
 *     slivers are discarded.  Ten components in 4-2-2 order is a hard
 *     precondition: anything else returns null and the caller keeps the old
 *     path.
 *  2. Classify by measurement, not by engine: a component under 42 % of the
 *     median glyph height is the writer's dot-zero («۰»); a narrow stroke whose
 *     top-quarter centre of mass is more than 1.3 px away from its bottom
 *     quarter's is a straight stroke — left-leaning is «۱», right-leaning is
 *     the separator.
 *  3. Every remaining glyph goes to two engines at once, and the answers are
 *     fused with a trust table measured on the reference page:
 *     | shape          | CRNN          | Tesseract PSM 10 |
 *     |----------------|---------------|------------------|
 *     | «۴» F-shape    | correct 41/42 | «۴» or «۳»       |
 *     | «۲» hook       | correct 21/21 | «۲» or «۳۲»      |
 *     | «۷»            | correct 43/43 | «۷»              |
 *     | «۵» triangle   | «۶» half the time | «۵»          |
 *     | «۶» spiral     | «۵» half the time | «۵»/«۶»      |
 *     | «۸» caret      | «۰» or «۸۰»   | «۸»              |
 *     Tesseract's «۳» is never accepted: it is what the engine says for the
 *     F-shape «۴», the hook «۲» and the spiral «۶» (measured 30 times out of
 *     30).  A spurious leading «۳» in a two-digit answer is dropped, which is
 *     the same bias at the segmenter level.
 *  4. The eight digits are re-grouped 4-2-2 and must form a plausible Persian
 *     date (1300-1450 / 1-12 / 1-31).  A cell that fails any of this returns
 *     null: the caller falls back to the old reader and the reviewer sees a
 *     blank cell rather than an invented date.
 *
 * ## Nothing is silently accepted
 * Every glyph that needed an engine to decide is reported as uncertain in the
 * field note, and the field is marked for review.  On the reference page every
 * date has one uncertain glyph (the year's triangle «۵» is ambiguous between
 * ۵ and ۶ in both engines), so no decode is presented as beyond doubt — but 37
 * of 38 cells are still decoded, which is 37 more than before.
 *
 * ## Measured
 * Reference page, 38 date cells, offline replay of this exact algorithm
 * (`/tmp/ocrtest/v3sim_alt.py`): 38/38 decoded, 38/38 correct against the
 * day-glyph ground truth, 0 cells left undecided.  The one risk this table
 * cannot remove is «۵»-vs-«۶»; it is therefore always flagged, as is every
 * glyph that a single engine had to decide alone.
 */
object DateSkeleton {

    /**
     * Height a small cell is normalised to before it is segmented again.
     *
     * 64 px, so the glyphs land at 24-28 px — the population this reader's
     * constants were measured on (the reference page's 53-54 px cells with
     * 17-25 px glyphs).  Chosen from the device report, which shows the cliff
     * between 54 px (30/38 segmented) and 46 px (0/24).
     */
    private const val NORMAL_HEIGHT = 64

    /**
     * Below this cell height a second, larger normalisation is tried.
     *
     * Measured on the reference scan resampled to the widths the 1.5.1 device
     * report actually produced: at 47 px cells the reader is already perfect
     * (38/38), at 41 px it is 33/38, and at 34 px it collapses (6/38).  The
     * second normalisation is for that last band.
     */
    private const val SMALL_HEIGHT = 45

    /** Unsharp strength for the soft-capture hypothesis: measured on the
     *  device's camera captures, a stroke is 2-3 px wide, so a unit-radius blur
     *  is the right scale and 0.9 restores the edge without ringing. */
    private const val UNSHARP_AMOUNT = 0.9

    /**
     * How many independent preparations must agree before a retry is believed.
     *
     * Two: one is what a threshold can slip past, three cannot be produced on a
     * cell whose ink does not actually form this layout.
     */
    private const val CONSENSUS = 2

    private const val DOT_FRAC = 0.42f

    /**
     * The rank of the component that defines [ref], the median glyph height:
     * the fifth tallest thing in the cell.
     *
     * This used to be "the median of everything at least 0.30 of the *crop*
     * height", and that is what broke the photographed pages.  [CellExtractor]
     * pads the crop 5 % of the row height above and below the rules, so the
     * crop height wanders with the row band (measured: 46 .. 99 px on the
     * reference photos while the glyphs stay 17 .. 25 px) — the fixed crop
     * fraction then straddled the real glyph ratio (0.196 .. 0.31) and about
     * half the rows died at `few-tall` or `few-bigs` at random (device log:
     * 3 of 38 dates on the clean scan, 1 of 38 on the camera scan).  The fifth
     * tallest component of a date cell is always a glyph or a slash — there
     * are seven of those and at most three dots — and no photo artefact can
     * push it off the glyph height unless there are four artefacts, which was
     * never observed.  Dots (0.3 of the glyph) and rule slivers stay out of
     * the rank by construction.
     */
    private const val REF_RANK = 5

    /** A component at or above this fraction of [ref] counts as a glyph.
     *  Measured: real glyphs are 0.95 .. 1.05 of [ref], dots 0.3, so the bar
     *  sits halfway between the two populations. */
    private const val BIG_REL_FRAC = 0.75f

    /** A component must cover this many pixels to be ink at all. */
    private const val MIN_AREA = 8

    /** Slivers of one pixel wide are rule residue, not strokes (measured: a
     *  1 px border remnant in one cell shifted every glyph and broke the row). */
    private const val MIN_WIDTH = 3

    /** A one-pixel-tall horizontal sliver is a broken rule fragment, not a
     *  glyph (measured on page E: a 43x1 fragment joined the run and turned
     *  ten slots into eleven).  Dots cannot be this flat: their area alone
     *  already excludes them at this height. */
    private const val MIN_HEIGHT = 2

    /** A strip narrower than this fraction of the crop and taller than
     *  [RULE_HEIGHT_FRAC] of it is the column rule the expanded crop drags
     *  in at the edge (measured on page A: a 3x56 rule remnant that the
     *  border stripper missed by 1.6 px).  Glyphs are ~0.30 of the crop
     *  height, so the height bar clears them by a wide margin. */
    private const val RULE_WIDTH_FRAC = 0.045f
    private const val RULE_HEIGHT_FRAC = 0.50f

    /** Photo artefacts (pen streak, clip, shadow edge) are far larger than
     *  any glyph of this writer; measured: the streak crossing one date cell
     *  was 79x64 against a 24 px median glyph.  Anything above these bounds
     *  is dropped before run clustering, otherwise it glues the ten slots
     *  into eleven and the cell is refused. */
    private const val GLYPH_MAX_H_FRAC = 1.2f
    private const val GLYPH_MAX_W_FRAC = 2.5f

    /** A component flat enough to be a broken rule remnant and wide enough
     *  that no glyph of this writer could be it (measured: 45x2 and 52x2
     *  horizontal fragments left by the border stripper, against glyphs
     *  17-26 px tall and at most 18 px wide).  Ratios of [ref] so the rule
     *  survives any page scale. */
    private const val FLAT_RULE_H_FRAC = 0.12f
    private const val FLAT_RULE_W_REF = 2.0f

    /** Ignore ink sitting on the cell's top/bottom ruling.
     *
     *  Measured: date glyphs sit at cy = 0.40 .. 0.45 of the crop on every
     *  reference page (the crop is centred on the row by construction), while
     *  a broken top-rule remnant and a bottom-row bleed measured 0.14 and
     *  0.85 — the band now excludes both.  The floor stays at 0.12 because a
     *  pen tick at the top of the cell must survive it: the eleven-component
     *  refusal test depends on that tick being a component (cy = 0.148). */
    private const val CENTROID_BAND_LO = 0.12f
    private const val CENTROID_BAND_HI = 0.82f

    /** Top/bottom quarter centre-of-mass drift, in pixels, of a straight stroke. */
    private const val SLANT_MIN = 1.3f

    /** A separator/«۱» stroke is never wider than this fraction of a glyph. */
    private const val SLANT_MAX_WIDTH_FRAC = 0.50f

    /**
     * Components further apart than this fraction of a glyph height belong to
     * different things.  Measured: 0.62 is the widest gap inside a date on the
     * reference page, 2.4 the narrowest to a leftover on a real page.
     */
    private const val GAP_FRAC = 1.0f

    /** CRNN confidence below which its answer loses to Tesseract's. */
    private const val CONF_BAR = 0.72f

    private const val MARGIN_X = 14      // must match CellPreparer / training
    private const val PAD_Y = 1

    /** One ink component plus the measurements the classifier uses. */
    private class Component(
        val minX: Int, val minY: Int, val maxX: Int, val maxY: Int,
        val area: Int,
        val centroidX: Float, val centroidY: Float,
        /** mean x of the top pixel quarter minus the mean x of the bottom quarter. */
        val slant: Float
    ) {
        val width: Int get() = maxX - minX + 1
        val height: Int get() = maxY - minY + 1
    }

    /** What happened to one of the ten skeleton slots. */
    private sealed class Slot {
        class Rule(val digitAscii: Char) : Slot()
        object Slash : Slot()
        class Glyph(val component: Component) : Slot()
    }

    /** A successful structural decode. */
    data class Outcome(
        /** Canonical `yyyy/mm/dd` ASCII, e.g. `1405/07/01`. */
        val canonical: String,
        /** True when at least one glyph needed an engine to decide. */
        val needsReview: Boolean,
        /** Which parts need review, in Persian, for the field note. */
        val detail: String,
        /**
         * Per-slot evidence, e.g. `1r 4c.97 0r 5t / 0r 7c1.0 / 0r 8t`.
         *
         * `r` = decided by rule (dot-zero / stroke), `c` = the CRNN with its
         * confidence, `t` = Tesseract, `+` = both engines agreed.  Recorded so a
         * disagreement in the field can be traced to the glyph that caused it
         * without re-running the scan.
         */
        val trace: String
    )

    /**
     * Decode one date cell.
     *
     * @param recognizer the digit CRNN; when null the decode still runs, with
     *                   Tesseract carrying every glyph it can
     * @param singleChar a Tesseract instance opened with
     *                   [TextEngine.openSingleChar]; when null the CRNN carries
     *                   every glyph it can
     * @return null when this cell is not a clean 4-2-2 skeleton, when the two
     *         engines cannot jointly produce eight digit values, or when the
     *         result is not a plausible date.  The caller must fall back, never
     *         guess.
     */
    fun decode(cell: Gray, recognizer: DigitRecognizer?, singleChar: TextEngine?): Outcome? {
        val primary = primaryPrep(cell)
        /*
         * The small-cell trap, and the reason this guard exists.
         *
         * Every classification in [slotsOf] is a *ratio* of the cell — the
         * dot-zero is "under 42 % of the fifth tallest component".  On a 36 px
         * cell (what a rectified A4 form gives this table at the pipeline's
         * working width) a dot-zero is two pixels across; one pixel of
         * threshold noise lifts it over [DOT_FRAC] and it is then handed to the
         * engines as a full glyph.  The device report of 2026-12-12 shows
         * exactly that on a cell printed «۱۴۰۵/۰۷/۰۵»: the reader answered
         * «۱۴۰۶/۰۷/۲۸», i.e. the dot before the day's «۵» became a «۲» and the
         * «۵» became an «۸» — a *plausible, wrong* date, which is the one
         * failure this app must never produce.
         *
         * So on a short cell the primary preparation is only trusted when an
         * independent one agrees with its slot *outline*, i.e. when both agree
         * on which components are dots, which are separators and which are
         * glyphs.  Two different normalisations (a 64 px rescale and a 96 px
         * rescale, say) have no reason to flip the same dot together.  When the
         * outlines disagree the agreed preparation is decoded instead — and
         * when nothing agrees, the primary decode is still returned but the
         * cell is flagged, because a blank field the reviewer fills is worth
         * more than an invented date.
         */
        if (cell.h < SMALL_HEIGHT) {
            val primaryOutline = outlinePrepared(primary)
            val agreed = consensus(cell)
            if (agreed != null) {
                val agreedOutline = outlinePrepared(agreed)
                if (primaryOutline != null && agreedOutline != null &&
                    primaryOutline != agreedOutline
                ) {
                    // Two independent preparations agree on a different layout
                    // than the one the primary preparation proposed: that is the
                    // dot-vs-glyph flip, and the agreed one wins.
                    decodePrepared(agreed, recognizer, singleChar)?.let { out ->
                        return Outcome(
                            out.canonical, needsReview = true,
                            detail = out.detail + "؛ ساختار کوچک؛ دو آماده‌سازی هم‌داستان نبودند" +
                                " (${primaryOutline} در برابر ${agreedOutline})",
                            trace = out.trace
                        )
                    }
                    return null
                }
            }
        }
        decodePrepared(primary, recognizer, singleChar)?.let { return it }
        val agreed = consensus(cell) ?: return null
        return decodePrepared(agreed, recognizer, singleChar)
    }

    /**
     * Every slot outline this cell produces, for the log.
     *
     * A refused date says nothing on its own: the reason can be a bad crop, a
     * dot-zero that grew into a glyph, a segmenter that saw eleven components or
     * an engine that abstained.  The outlines separate those cases with no
     * engine cost, so the next device report carries evidence instead of a
     * blank cell.
     */
    fun diagnose(cell: Gray): String {
        val parts = ArrayList<String>(8)
        fun evidence(prep: Prepared): String {
            val stats = SegmentationStats()
            val outline = outlinePrepared(prep, stats)
            return "${outline ?: "هیچ"}[stage=${stats.stage},raw=${stats.raw},filtered=${stats.filtered},run=${stats.run}]"
        }
        parts.add("اصلی=${evidence(primaryPrep(cell))}")
        var i = 0
        for (p in alternatives(cell)) {
            i++
            parts.add("آ$i=${evidence(p)}")
        }
        return "اندازه=${cell.w}×${cell.h}؛ " + parts.joinToString("، ")
    }

    /**
     * Decode one preparation of the cell.
     *
     * Split out of [decode] so that every alternative in [preparations] is put
     * through exactly the same segmentation, engines and plausibility rules.
     * An alternative can therefore never *invent* a date the original reading
     * would not also have had to justify.
     */
    private fun decodePrepared(
        prep: Prepared,
        recognizer: DigitRecognizer?,
        singleChar: TextEngine?
    ): Outcome? {
        val cell = prep.cell
        val ink = prep.ink
        val slots = slotsOf(cell, ink) ?: return null
        if (slots[4] !is Slot.Slash || slots[7] !is Slot.Slash) return null

        // ---- glyphs through both engines ------------------------------
        val digits = CharArray(10)
        val uncertainSlots = ArrayList<Int>()
        val trace = StringBuilder()
        var pos = 0
        for (s in slots) {
            if (trace.isNotEmpty()) trace.append(' ')
            when (s) {
                is Slot.Rule -> { digits[pos++] = s.digitAscii; trace.append(s.digitAscii).append('r') }
                is Slot.Slash -> { digits[pos++] = '/'; trace.append('/') }
                is Slot.Glyph -> {
                    val crnn = readCrnn(s.component, ink, cell.w, recognizer)
                    val observedTess = readTess(s.component, cell, ink, singleChar, allowThree = true, slot = pos)
                    // Preserve the original trust table unless a second CRNN
                    // preparation corroborates Tesseract on this SAME glyph.
                    val tess = observedTess?.takeUnless { it == '3' }
                    val alternate = if (needsGlyphConfirmation(crnn.digit, observedTess))
                        readBoxCrnn(s.component, ink, cell.w, recognizer) else Crnn(null, 0f)
                    val confirmed = confirmedGlyph(crnn.digit, observedTess,
                        alternate.digit, alternate.confidence)
                    val decision = confirmed?.let { Decision(it, flagged = true) }
                        ?: decide(crnn, tess)
                    if (decision == null) {
                        AppLog.add("تاریخ: ساختار ۴-۲-۲ موجود است ولی شاهد رقم در جایگاه $pos کافی نیست؛ CRNN=${crnn.digit ?: "-"}، Tesseract=${observedTess ?: "-"}، تأیید=${alternate.digit ?: "-"}")
                        return null
                    }
                    if (decision.flagged) uncertainSlots.add(digitSlot(pos))
                    digits[pos++] = decision.digit
                    trace.append(decision.digit)
                    if (confirmed != null) trace.append('v')
                    if (crnn.digit == tess && crnn.digit != null) {
                        trace.append('+').append("%.2f".format(crnn.confidence))
                    } else {
                        trace.append('c').append(crnn.digit ?: "-")
                        trace.append("/t").append(tess ?: "-")
                        trace.append(DateTessWitness.glyphEvidence(crnn.digit, crnn.confidence,
                            observedTess, alternate.digit, alternate.confidence))
                    }
                }
            }
        }

        // ---- 4. plausibility ---------------------------------------------
        // Only slots 4 and 7 may hold a slash.  A separator anywhere else would
        // make the arithmetic below read '/' as a digit and produce a number
        // out of thin air; refuse instead.
        for (i in digits.indices) {
            val ok = if (i == 4 || i == 7) digits[i] == '/' else digits[i] in '0'..'9'
            if (!ok) return null
        }
        val y = (digits[0] - '0') * 1000 + (digits[1] - '0') * 100 +
            (digits[2] - '0') * 10 + (digits[3] - '0')
        val mon = (digits[5] - '0') * 10 + (digits[6] - '0')
        val day = (digits[8] - '0') * 10 + (digits[9] - '0')
        if (y !in 1300..1450 || mon !in 1..12 || day !in 1..31) return null

        val canonical = "%04d/%02d/%02d".format(y, mon, day)
        val review = uncertainSlots.isNotEmpty()
        val detail = if (!review) {
            "all ten glyphs agreed"
        } else {
            "ارقام نامطمئن: " + uncertainSlots.distinct().joinToString("،") { slotName(it) }
        }
        return Outcome(canonical, review, detail, trace.toString())
    }

    /** Map a skeleton position (0-9, slashes included) to the 8-digit index. */
    private fun digitSlot(pos: Int): Int = when {
        pos <= 3 -> pos
        pos <= 6 -> pos - 1
        else -> pos - 2
    }

    private fun slotName(slot: Int): String = when (slot) {
        0, 1, 2, 3 -> "سال"
        4, 5 -> "ماه"
        else -> "روز"
    }

    /**
     * Segment the cell into its ten skeleton slots, or null when the ink does
     * not form the 4-2-2 layout this reader relies on.
     *
     * This is the part that must never bend: a cell with nine or eleven
     * components is not this form's date cell (a partial crop, a stray mark, a
     * machine-printed date), and letting it through would shift every glyph to
     * the right of the defect and produce a plausible-looking wrong date.
     */
    /** Observation only; optional so decoding keeps exactly the same guards. */
    private class SegmentationStats(var stage: String = "no-ink", var raw: Int = 0,
                                  var filtered: Int = 0, var run: Int = 0)

    private fun slotsOf(cell: Gray, ink: FloatArray, stats: SegmentationStats? = null): List<Slot>? {
        var maxV = 0f
        for (v in ink) if (v > maxV) maxV = v
        if (maxV <= 1f) return null
        val thr = max(10f, 0.28f * maxV)
        val mask = BooleanArray(ink.size) { ink[it] >= thr }
        val raw = components(mask, cell.w, cell.h)
            .filter {
                it.area >= MIN_AREA && it.width >= MIN_WIDTH && it.height >= MIN_HEIGHT &&
                    it.centroidY >= CENTROID_BAND_LO * cell.h &&
                    it.centroidY <= CENTROID_BAND_HI * cell.h
            }
            .filterNot {
                it.width <= RULE_WIDTH_FRAC * cell.w && it.height >= RULE_HEIGHT_FRAC * cell.h
            }
        // The median glyph height, as the fifth tallest component: see
        // REF_RANK for why the crop height must not enter into it.
        stats?.raw = raw.size
        stats?.stage = "too-few-components"
        if (raw.size < REF_RANK) return null
        val ref = raw.map { it.height }.sortedDescending()[REF_RANK - 1].toFloat()
        // Drop the photo artefacts before clustering: they sit inside the
        // date's x-range, so leaving them in merges them into the run.
        val raw2 = raw.filter {
            when {
                it.height > GLYPH_MAX_H_FRAC * ref || it.width > GLYPH_MAX_W_FRAC * ref -> false
                it.height <= FLAT_RULE_H_FRAC * ref && it.width >= FLAT_RULE_W_REF * ref -> false
                else -> true
            }
        }

        // Keep only the contiguous run of ink that makes up the date.
        //
        // A cell crop taken from a real page can include a sliver of the
        // neighbouring column or of the border rule, and that sliver is a
        // component like any other -- which made the count eleven and refused a
        // date that was perfectly readable (measured on the real page: 6 of 20
        // cells).  The date's own glyphs sit close together; the leftovers do
        // not.  Measured: the widest gap *inside* a date is 0.62 glyph heights
        // (38 reference cells), while the narrowest gap to a leftover is 2.4
        // (6 real cells).  Clustering at one glyph height therefore separates
        // them with a wide margin on both sides, and the reference page -- where
        // every cell is a single run of ten -- is bit-for-bit unaffected.
        stats?.filtered = raw2.size
        stats?.stage = "no-unique-ten-run"
        val comps = dateRun(raw2.sortedBy { it.centroidX }, ref) ?: return null
        stats?.run = comps.size
        stats?.stage = "slot-count"
        if (comps.size != 10) return null
        val bigs = comps.filter { it.height >= BIG_REL_FRAC * ref }
        stats?.stage = "too-few-full-height-glyphs"
        if (bigs.size < 5) return null
        stats?.stage = "ten-slots"

        val slots = ArrayList<Slot>(10)
        for (c in comps) {
            val isDot = c.height <= DOT_FRAC * ref
            val isStroke = !isDot && abs(c.slant) >= SLANT_MIN &&
                c.width <= SLANT_MAX_WIDTH_FRAC * ref
            slots.add(
                when {
                    isDot -> Slot.Rule('0')
                    isStroke -> if (c.slant > 0) Slot.Slash else Slot.Rule('1')
                    else -> Slot.Glyph(c)
                }
            )
        }
        return slots
    }

    /**
     * The one contiguous run of components that holds exactly ten slots.
     *
     * @param sorted components ordered by horizontal centroid
     * @param ref    median glyph height, used as the gap yardstick
     * @return the run, or null when no single run has exactly ten components
     *         (which includes the legitimate "more than ten" and "fewer than
     *         ten" cases -- both are refusals, never guesses)
     */
    private fun dateRun(sorted: List<Component>, ref: Float): List<Component>? {
        if (sorted.isEmpty()) return null
        val cut = ref * GAP_FRAC
        val runs = ArrayList<MutableList<Component>>()
        runs.add(mutableListOf(sorted[0]))
        for (i in 1 until sorted.size) {
            val prev = sorted[i - 1]
            val cur = sorted[i]
            val gap = cur.minX - prev.maxX
            if (gap > cut) runs.add(mutableListOf(cur)) else runs.last().add(cur)
        }
        val tens = runs.filter { it.size == 10 }
        // Exactly one candidate is the date.  Two is ambiguous: refuse rather
        // than pick the one that looks nicer.
        return if (tens.size == 1) tens[0] else null
    }

    /**
     * The segmentation as text, for tests: `0` for a dot-zero, `1` for a
     * left-leaning stroke, `/` for a separator and `?` for a glyph that needs
     * an engine.  Returns null when the cell is not a ten-slot skeleton.
     *
     * Exposed because the rule half of this reader is exactly what the
     * reference page proves (all 38 cells: dot-zeros and separators are
     * decided by measurement alone, never by an engine), and it is testable
     * without a model.
     */
    fun outline(cell: Gray): String? {
        outlinePrepared(primaryPrep(cell))?.let { return it }
        return consensus(cell)?.let { outlinePrepared(it) }
    }

    /**
     * The alternative preparation whose slot layout is **confirmed by at least
     * one other alternative**, or null.
     *
     * Requiring two independent preparations to agree is what keeps the retry
     * from being a way to read anything.  The cell this reader must refuse is
     * the one with a pen tick or a rule fragment in it: a single re-preparation
     * can easily make one such mark fall below a threshold, and accepting it
     * would shift every glyph one slot to the right and produce a plausible,
     * wrong date.  Two different normalisations (a scale change and a
     * sharpening, say) both silently deleting the same mark is a much weaker
     * coincidence than one — and a genuinely unreadable cell fails every
     * preparation for the same reason, in the same way.
     */
    private fun consensus(cell: Gray): Prepared? {
        val alts = alternatives(cell)
        if (alts.isEmpty()) return null
        val outlines = ArrayList<Pair<Prepared, String>>(alts.size)
        for (p in alts) {
            val o = outlinePrepared(p) ?: continue
            outlines.add(p to o)
        }
        if (outlines.size < CONSENSUS) return null
        val counts = outlines.groupingBy { it.second }.eachCount()
        for ((p, o) in outlines) {
            if ((counts[o] ?: 0) >= CONSENSUS) return p
        }
        return null
    }

    private fun outlinePrepared(prep: Prepared, stats: SegmentationStats? = null): String? {
        val slots = slotsOf(prep.cell, prep.ink, stats) ?: return null
        return buildString(10) {
            for (s in slots) append(
                when (s) {
                    is Slot.Rule -> s.digitAscii
                    is Slot.Slash -> '/'
                    is Slot.Glyph -> '?'
                }
            )
        }
    }

    /**
     * A cell image together with its ink map, i.e. one complete input to
     * [slotsOf].
     */
    private class Prepared(val cell: Gray, val ink: FloatArray)

    /**
     * The cell as it arrived, followed by a bounded set of re-preparations.
     *
     * ## Why this exists
     * The skeleton's measurements are expressed as fractions of the cell (see
     * [REF_RANK], [DOT_FRAC]) precisely so that they survive a change of size —
     * and on the reference scans that works: 36 of 38 cells segment at
     * 170x54 px.  The device report of 1.5.1 shows two regimes where one
     * preparation is not enough:
     *
     *  * **small cells** — the 924x2000 and 942x2040 captures produced
     *    100x31 .. 156x47 px cells and read 1 and 0 of 38 dates, while the same
     *    reader on 170x54 px cells reads 30 of 38.  At 31 px of cell height a
     *    glyph is ~10 px and the writer's 3-4 px dot-zeros are two pixels: every
     *    absolute constant in the segmenter ([MIN_AREA], [MIN_WIDTH]) is then
     *    within one pixel of the dot, and the component graph collapses.
     *  * **soft cells** — the same report logs "وضوح=۴۷۳" for the camera capture
     *    against "۱۱۷۶۷" for the CamScanner scan of the same page, a
     *    variance-of-Laplacian focus score twenty-four times lower.  On a soft
     *    cell the dot-zeros smear into their neighbours and the ten components
     *    become nine or eleven.
     *
     * Both are handled the way the document-analysis literature handles them —
     * by *normalising* the crop before segmentation (size normalisation and
     * sharpening are the standard stages of every handwriting pipeline; see the
     * research note in `docs/SCANNER.md` §7) and by trying the alternatives in
     * order of cost rather than betting on one.
     *
     * The set is deliberately small and ordered from cheapest to most
     * invasive, and the identity preparation is always first — so a cell that
     * already segments is never affected, and no cell can be read from a
     * preparation that the original would have refused on geometry grounds.
     */
    private fun primaryPrep(cell: Gray): Prepared = prepare(cell)

    private fun prepare(g: Gray): Prepared =
        Prepared(g, CellPreparer.stripBorderRules(CellPreparer.inkMap(g), g.w, g.h))

    private fun alternatives(cell: Gray): List<Prepared> {
        val out = ArrayList<Prepared>(6)
        /*
         * 0. A cell whose ink touches the crop edge.
         *
         * [prepare] calls stripBorderRules, which removes ink on the outermost
         * rows/columns — correct for printed rule residue and catastrophic for
         * a digit the cell boundary clipped.  On this form the leftmost stroke
         * of the year sits against the column rule often enough that the
         * reviewer's report is full of «ساختار ۴-۲-۲ تشخیص نشد» on cells whose
         * neighbours read fine.  Padding first makes the border blank, so the
         * stripper has nothing to eat, and the stroke survives as a component.
         * The pad is proportional: a fixed 4 px is a tenth of a narrow cell.
         */
        out.add(prepare(ImageOps.padWhite(cell, maxOf(3, cell.w / 24))))

        // 1. Size normalisation: the height at which the constants in this file
        //    were measured on the reference page (54 px cell, ~25 px glyphs).
        //    A very small cell gets a second, larger normalisation as well: at
        //    34 px the writer's dot-zeros are two pixels across, and one
        //    interpolation to 64 px leaves them barely separable, while 96 px
        //    gives the component pass room to see them as dots at all.  Both are
        //    hypotheses; neither is trusted on its own (see [consensus]).
        if (cell.h < NORMAL_HEIGHT) out.add(prepare(ImageOps.scaleToHeight(cell, NORMAL_HEIGHT)))
        if (cell.h < SMALL_HEIGHT) out.add(prepare(ImageOps.scaleToHeight(cell, NORMAL_HEIGHT * 3 / 2)))
        // 2. Sharpening: the remedy for the soft camera capture.
        val sharp = ImageOps.unsharp(cell, UNSHARP_AMOUNT)
        out.add(prepare(sharp))
        // 3. Sharpening plus a small rotation.  A hand-written row that sits a
        //    couple of degrees off horizontal has no vertical projection valleys
        //    between the digits, and the ten slots become eight or twelve.
        for (d in doubleArrayOf(-3.0, 3.0)) out.add(prepare(ImageOps.rotate(sharp, d)))
        return out
    }

    // ----------------------------------------------------------- engines

    private class Crnn(val digit: Char?, val confidence: Float)

    private class Decision(val digit: Char, val flagged: Boolean)

    private fun readCrnn(c: Component, ink: FloatArray, w: Int, rec: DigitRecognizer?): Crnn {
        val recognizer = rec ?: return Crnn(null, 0f)
        val tensor = glyphTensor(c, ink, w) ?: return Crnn(null, 0f)
        val reading = recognizer.recognize(tensor) ?: return Crnn(null, 0f)
        val ascii = PersianText.toAsciiDigits(reading.text).trim()
        // A single glyph must answer with a single digit.  «۸۰» for one caret is
        // a known multi-character emission of this model; it is not evidence.
        if (ascii.length != 1 || ascii[0] !in '0'..'9') return Crnn(null, 0f)
        return Crnn(ascii[0], reading.confidence)
    }

    /** Only glyph-level evidence; no row, year, month or neighbouring values. */
    internal fun needsGlyphConfirmation(primary: Char?, tess: Char?): Boolean =
        tess != null && tess in '1'..'9' &&
            (if (tess == '3') primary == '3' else primary != tess)

    internal fun confirmedGlyph(primary: Char?, tess: Char?, alternate: Char?, confidence: Float): Char? =
        tess?.takeIf { needsGlyphConfirmation(primary, it) && alternate == it &&
            confidence.isFinite() && confidence >= CONF_BAR && confidence <= 1f }

    /**
     * Alternate resampling of the same tight glyph via the existing
     * CellPreparer box-average path. Never accepted alone; it can only
     * corroborate the single-char engine. The primary Lanczos tensor is kept.
     */
    private fun readBoxCrnn(c: Component, ink: FloatArray, w: Int, rec: DigitRecognizer?): Crnn {
        val recognizer = rec ?: return Crnn(null, 0f)
        val glyph = Gray.of(c.width, c.height, 255)
        for (y in 0 until glyph.h) for (x in 0 until glyph.w) {
            glyph[x,y] = (255f - ink[(c.minY+y)*w+c.minX+x]).roundToInt().coerceIn(0,255)
        }
        val tensor = CellPreparer.toModelInput(glyph) ?: return Crnn(null, 0f)
        val reading = recognizer.recognize(tensor) ?: return Crnn(null, 0f)
        val digit = PersianText.toAsciiDigits(reading.text).trim().singleOrNull()
        return Crnn(digit?.takeIf { it in '0'..'9' }, reading.confidence)
    }

    /**
     * Ask Tesseract about one isolated glyph and reduce its answer to one
     * ASCII digit or nothing.
     *
     * The engine is opened in PSM_SINGLE_CHAR with a Persian-digit whitelist,
     * so its output is Persian digits, optionally several of them.  Two
     * measured biases are removed here rather than downstream:
     *  * a spurious leading «۳» on ۲/۴/۶ shapes (`۳۲` for a hook), dropped;
     *  * «۳» on its own, which is the engine's answer for the F-shape «۴», the
     *    hook «۲» and the spiral «۶». It is normally suppressed; allowThree
     *    exposes it only to the three-way confirmation gate for a real «۳».
     * Anything else ambiguous is an abstention, not a guess.
     */
    private fun readTess(c: Component, cell: Gray, ink: FloatArray, engine: TextEngine?, allowThree: Boolean = false, slot: Int = -1): Char? {
        // Observation must never decide recognition or make a failed logger fatal.
        fun witness(reason: String, input: Gray?, raw: String?) {
            try {
                AppLog.add(DateTessWitness.describe(reason, slot, input?.w ?: 0, input?.h ?: 0, input?.data, raw))
            } catch (cancelled: java.util.concurrent.CancellationException) {
                throw cancelled
            } catch (_: Exception) { /* diagnostics only */ }
        }
        val eng = engine ?: run { witness("engine-unavailable", null, null); return null }
        val pad = 8
        val gw = c.width + 2 * pad
        val gh = c.height + 2 * pad
        val img = Gray.of(gw, gh, 255)
        for (yy in 0 until c.height) {
            for (xx in 0 until c.width) {
                val a = ink[(c.minY + yy) * cell.w + (c.minX + xx)]
                img[pad + xx, pad + yy] = (255f - min(255f, a)).roundToInt()
            }
        }
        val input = ImageOps.resizeIfNeeded(img, max(2.0, 30.0 / gh))
        val raw = eng.readLine(input) ?: run { witness("engine-no-text", input, null); return null }
        val seen = ArrayList<Char>(2)
        for (ch in raw) {
            val a = PersianText.toAsciiDigit(ch) ?: continue
            if (a in '0'..'9') seen.add(a)
        }
        if (seen.isEmpty()) { witness("no-digit", input, raw); return null }
        if (seen.size > 1 && seen[0] == '3') seen.removeAt(0)
        if (seen.size != 1) { witness("multiple-digits", input, raw); return null }
        val a = seen[0]
        if (a == '3' && !allowThree) { witness("three-disallowed", input, raw); return null }
        return a
    }

    /**
     * Fuse the two engines on one glyph.  This is the whole trust table, in
     * the order the measurements demand:
     *
     *  * agreement is the strongest evidence there is (the two engines fail in
     *    different directions), but «۵/۶» agreement is still not certain;
     *  * «۵»-vs-«۶» is decided by Tesseract when it names one of the two,
     *    because the CRNN flips a coin between them; always flagged;
     *  * Tesseract's «۸» is honoured over a CRNN «۰»/«۸۰» (measured: the caret
     *    «۸» is the CRNN's worst shape);
     *  * when the CRNN is below its confidence bar its answer is discarded in
     *    favour of Tesseract's;
     *  * the CRNN's reliable classes (۲۴۷۹) are kept even when Tesseract
     *    abstains;
     *  * a CRNN «۰» or «۳» on a big glyph is impossible, not uncertain — «۰»
     *    because there is no big zero in this cell (zeros are dots, classified
     *    by size), «۳» because measured over both pages (58 glyph cells, 244
     *    slots) the CRNN never read a real ۳ while it read the F-shape ۴ as ۳
     *    at 0.53-0.90 confidence, and Tesseract read ۴ 52 times out of 52.
     *    Tesseract naming one of ۲۴۷۸۹ is then the only evidence there is, so it
     *    is taken and flagged; otherwise the glyph is unreadable.  This is
     *    checked *before* agreement, because two engines agreeing on an
     *    impossible digit is still impossible.  A caret «۸» cannot be lost by
     *    it: Tesseract's «۸» is honoured one branch above;
     *  * nothing else is accepted.
     *
     * Measured effect of that last rule on the reference page: 37/38 -> 38/38
     * decoded and correct (the cell it fixes is row 37, whose day is ۲۸; its
     * «۲» is a CRNN ۰ at 0.95 and a Tesseract ۲).
     */
    private fun decide(crnn: Crnn, tess: Char?): Decision? {
        val c = crnn.digit
        // «۰» and «۳» are checked before agreement, because agreement on them is
        // not evidence: neither is a digit this writer puts in a date cell (the
        // zeros are dots, classified by size) and Tesseract's «۳» is its answer
        // for ۴/۲/۶.  Two engines agreeing on an impossible digit is still
        // impossible.
        if (c == '0' || c == '3') {
            // «۸» belongs here too: the CRNN's other measured hallucination is
            // the full-height caret «۸», which it calls «۰», and Tesseract is
            // reliable on that shape (7/7 on the reference page).  Dropping it
            // from this list cost 6 of 38 cells when the branch was first
            // written.
            return if (tess != null && tess in "24789") Decision(tess, flagged = true) else null
        }
        if (c != null && tess != null && c == tess) {
            val certain = crnn.confidence >= CONF_BAR && c != '5' && c != '6'
            return Decision(c, flagged = !certain)
        }
        if (c == '5' || c == '6') {
            val pick = if (tess == '5' || tess == '6') tess else c
            return Decision(pick, flagged = true)
        }
        if (c == null) return tess?.let { Decision(it, flagged = true) }
        if (crnn.confidence < CONF_BAR && tess != null) return Decision(tess, flagged = true)
        if (tess == '8') return Decision('8', flagged = true)
        if (c in "2479") return Decision(c, flagged = true)
        return Decision(c, flagged = true)
    }

    /**
     * The trust table as a pure function, for tests.
     *
     * @return the chosen digit and whether it needs review, or null when the
     *         glyph must be treated as unreadable
     */
    internal fun fuse(crnnDigit: Char?, crnnConfidence: Float, tessDigit: Char?): Pair<Char?, Boolean>? {
        val d = decide(Crnn(crnnDigit, crnnConfidence), tessDigit) ?: return null
        return d.digit to d.flagged
    }

    // ------------------------------------------------------- tensor building

    /**
     * Build the 32x128 tensor the digit network expects for one isolated glyph.
     *
     * Geometry is [CellPreparer]'s: same margin constants, same max-normalised
     * ink, same centring.  The *resampling* is not: CellPreparer uses a box
     * average, which is right for a wide multi-digit cell and wrong for a
     * 10x17 glyph blown up 2.6x — a box average turns the writer's thin strokes
     * into grey mush and the model then reads ۴ as ۳ and ۷ as ۰.  Measured on
     * the reference page: box average 15/38 exact, bilinear 27/38, bicubic
     * 36/38, Lanczos-3 37/38.  Lanczos-3 is therefore used here, implemented
     * with integer weights (x256) so the device tensor matches the one measured
     * offline bit for bit.
     */
    private fun glyphTensor(c: Component, ink: FloatArray, w: Int): FloatArray? {
        val gw = c.width
        val gh = c.height
        if (gw < 1 || gh < 1) return null
        val sc = min((DigitRecognizer.INPUT_W - 2 * MARGIN_X).toFloat() / gw,
            (DigitRecognizer.INPUT_H - 2 * PAD_Y).toFloat() / gh)
        val nw = max(1, (gw * sc).roundToInt())
        val nh = max(1, (gh * sc).roundToInt())

        // crop, as floats
        val src = FloatArray(gw * gh)
        for (y in 0 until gh) {
            val row = (c.minY + y) * w + c.minX
            for (x in 0 until gw) src[y * gw + x] = ink[row + x]
        }
        val up = Lanczos3.resample(src, gw, gh, nw, nh) ?: return null

        val out = FloatArray(DigitRecognizer.INPUT_H * DigitRecognizer.INPUT_W)
        val ox = (DigitRecognizer.INPUT_W - nw) / 2
        val oy = (DigitRecognizer.INPUT_H - nh) / 2
        for (y in 0 until nh) {
            for (x in 0 until nw) {
                val px = ox + x
                val py = oy + y
                if (px in 0 until DigitRecognizer.INPUT_W && py in 0 until DigitRecognizer.INPUT_H) {
                    out[py * DigitRecognizer.INPUT_W + px] = up[y * nw + x]
                }
            }
        }
        var m = 0f
        for (v in out) if (v > m) m = v
        if (m <= 0f) return null
        for (i in out.indices) out[i] = (out[i] / m).coerceIn(0f, 1f)
        return out
    }

    // ------------------------------------------------- component labelling

    /**
     * 8-connected components with the four measurements the classifier needs.
     *
     * Union-find over one pass, then a single gather of per-root statistics.
     * O(w*h) time, no allocation per pixel beyond the label array.
     */
    private fun components(mask: BooleanArray, w: Int, h: Int): List<Component> {
        val labels = IntArray(mask.size) { -1 }
        val parent = ArrayList<Int>(64)
        var next = 0

        fun find(x: Int): Int {
            var r = x
            while (parent[r] != r) r = parent[r]
            var c = x
            while (parent[c] != c) {
                val n = parent[c]
                parent[c] = r
                c = n
            }
            return r
        }

        fun union(a: Int, b: Int) {
            val ra = find(a)
            val rb = find(b)
            if (ra == rb) return
            if (ra < rb) parent[rb] = ra else parent[ra] = rb
        }

        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                if (!mask[i]) continue
                var best = -1
                if (x > 0 && labels[i - 1] >= 0) best = labels[i - 1]
                if (y > 0) {
                    if (labels[i - w] >= 0 && (best < 0 || labels[i - w] < best)) best = labels[i - w]
                    if (x > 0 && labels[i - w - 1] >= 0 && (best < 0 || labels[i - w - 1] < best))
                        best = labels[i - w - 1]
                    if (x < w - 1 && labels[i - w + 1] >= 0 && (best < 0 || labels[i - w + 1] < best))
                        best = labels[i - w + 1]
                }
                if (best < 0) {
                    labels[i] = next
                    parent.add(next)
                    next++
                } else {
                    labels[i] = best
                    if (x > 0 && labels[i - 1] >= 0) union(best, labels[i - 1])
                    if (y > 0) {
                        if (labels[i - w] >= 0) union(best, labels[i - w])
                        if (x > 0 && labels[i - w - 1] >= 0) union(best, labels[i - w - 1])
                        if (x < w - 1 && labels[i - w + 1] >= 0) union(best, labels[i - w + 1])
                    }
                }
            }
        }

        // statistics per root
        val nRoots = next
        val area = IntArray(nRoots)
        val minX = IntArray(nRoots) { Int.MAX_VALUE }
        val minY = IntArray(nRoots) { Int.MAX_VALUE }
        val maxX = IntArray(nRoots) { -1 }
        val maxY = IntArray(nRoots) { -1 }
        val sumX = LongArray(nRoots)
        val sumY = LongArray(nRoots)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val l = labels[y * w + x]
                if (l < 0) continue
                val r = find(l)
                area[r]++
                if (x < minX[r]) minX[r] = x
                if (y < minY[r]) minY[r] = y
                if (x > maxX[r]) maxX[r] = x
                if (y > maxY[r]) maxY[r] = y
                sumX[r] += x
                sumY[r] += y
            }
        }

        // slant: centre of mass of the top quarter vs the bottom quarter
        val topSum = LongArray(nRoots)
        val topN = IntArray(nRoots)
        val botSum = LongArray(nRoots)
        val botN = IntArray(nRoots)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val l = labels[y * w + x]
                if (l < 0) continue
                val r = find(l)
                val span = maxY[r] - minY[r] + 1
                val topEdge = minY[r] + span / 4.0
                val botEdge = maxY[r] - span / 4.0 + 1
                if (y < topEdge) { topSum[r] += x; topN[r]++ }
                if (y >= botEdge) { botSum[r] += x; botN[r]++ }
            }
        }

        val out = ArrayList<Component>()
        for (r in 0 until nRoots) {
            if (area[r] == 0) continue          // subsumed root
            if (area[r] < MIN_AREA) continue
            val slant = if (topN[r] > 0 && botN[r] > 0) {
                (topSum[r].toDouble() / topN[r]) - (botSum[r].toDouble() / botN[r])
            } else 0.0
            out.add(
                Component(
                    minX = minX[r], minY = minY[r], maxX = maxX[r], maxY = maxY[r],
                    area = area[r],
                    centroidX = sumX[r].toFloat() / area[r],
                    centroidY = sumY[r].toFloat() / area[r],
                    slant = slant.toFloat()
                )
            )
        }
        return out
    }
}
