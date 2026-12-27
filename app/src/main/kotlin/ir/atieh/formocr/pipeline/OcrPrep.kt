package ir.atieh.formocr.pipeline

import kotlin.math.abs
import kotlin.math.max

/**
 * Chooses which version of a *corrected* page the recognisers should read.
 *
 * The rule this replaces was absolute: OCR always read the untouched
 * perspective-corrected page, and every enhancement was presentation-only.
 * That rule was right about the danger — [Enhancer] can whiten a page until
 * thin strokes and Persian dots are gone, and the digit network was trained on
 * plain greyscale crops — but it is wrong about the cure.  A capture taken in
 * dim light with a lamp on one side is *harder* for the network than the same
 * page after illumination flattening, and the old rule gave it no way to say
 * so.  The device report is the evidence: the same form reads 29/38 dates as a
 * CamScanner scan and 0/38 as a hand-held capture.
 *
 * So the decision is made per page, from measurements, not per policy:
 *
 *  * **stroke energy** — the Laplacian energy of the candidate relative to the
 *    rectified original.  Below 0.80 the candidate ate structure; above 1.60 it
 *    invented some.  This is [Enhancer.checkForOcr]'s band, reused rather than
 *    re-invented.
 *  * **ink mass** — how much local-darkness the candidate still contains,
 *    relative to the original.  This catches the failure stroke energy cannot:
 *    an aggressive whitening leaves the *rules* (long, high-contrast) intact
 *    while erasing dots and thin digit strokes, so the edge energy can look fine
 *    on a page whose ink is half gone.
 *  * **clipping** — the share of pixels pinned to 0 or 255.  A candidate that
 *    clips twice as much as the original has thrown away grey levels the
 *    recogniser uses to tell «۱» from «۷».
 *  * **contrast** — 10th-to-90th percentile spread.  Only used to break ties
 *    between candidates that are all safe; a wider spread at the same ink mass
 *    is a better image for the network.
 *
 * Only a candidate that passes all three safety checks can be chosen, and the
 * original is always one of the candidates, so the worst case is the old
 * behaviour.  The full table is written to the event log: if a scan reads badly
 * on a device, the log says which image the engine was given and why.
 */
object OcrPrep {

    /** A named candidate image plus the measurements behind its verdict. */
    data class Candidate(
        val name: String,
        val labelFa: String,
        val image: Gray,
        val strokeRatio: Double,
        val inkRatio: Double,
        val clipRatio: Double,
        val contrast: Double,
        val safe: Boolean,
        val score: Double,
        val note: String
    )

    data class Choice(
        val image: Gray,
        val name: String,
        val labelFa: String,
        val candidates: List<Candidate>
    ) {
        /** Multi-line, Persian, for the event log. */
        fun describe(): String = buildString {
            append("آماده‌سازی OCR: انتخاب «").append(labelFa).append("» از ")
            append(candidates.size).append(" گزینه")
            for (c in candidates) {
                append("\n  • ").append(c.labelFa)
                append(": لبه=").append("%.0f".format(100 * c.strokeRatio)).append("٪")
                append(" جوهر=").append("%.0f".format(100 * c.inkRatio)).append("٪")
                append(" کلیپ=").append("%.1f".format(100 * c.clipRatio)).append("٪")
                append(" کنتراست=").append("%.0f".format(c.contrast))
                append(" امتیاز=").append("%.2f".format(c.score))
                append(if (c.safe) "" else " [ناسالم: " + c.note + "]")
            }
        }
    }

    private const val STROKE_LO = 0.80
    private const val STROKE_HI = 1.60
    private const val INK_LO = 0.80
    private const val INK_HI = 1.25

    /**
     * Build the candidates for [page] and pick one.
     *
     * @param page the perspective-corrected page, untouched (the evidence)
     */
    fun choose(page: Gray): Choice {
        val original = measured("original", "اصلی (بدون بهبود)", page, page, safe = true, note = "")
        val list = ArrayList<Candidate>(4)
        list.add(original)

        // 1. Illumination flattening: divide by a large-radius blur.  Capped at
        //    1.4x, so it cannot amplify sensor noise into fake ink.
        val lit = runCatching { Perspective.flattenLighting(page) }.getOrNull()
        if (lit != null) list.add(measured("lighting", "هموارسازی نور", lit, page, safe = false, note = ""))

        // 2. The display-grade smart enhancement: flatten + paper stretch +
        //    soft unsharp.  Deliberately in the candidate list: it is what makes
        //    a dim capture look like a scan, and the measurements decide whether
        //    it may be read.
        val smart = runCatching { Enhancer.present(page, ScanMode.SMART) }.getOrNull()
        if (smart != null && smart.w == page.w && smart.h == page.h) {
            list.add(measured("smart", "اسکن هوشمند", smart, page, safe = false, note = ""))
        }

        // 3. Denoise: 3x3 median over the lighting-flattened image.  Only worth
        //    having on a noisy capture (high ISO in dim light), where JPEG noise
        //    in the paper turns into speckle the adaptive threshold calls ink.
        //    The selector rejects it when it costs stroke energy, which is
        //    exactly the risk (a 1 px Persian dot or a thin digit stem).
        if (lit != null) {
            val den = runCatching { ImageOps.median3(lit) }.getOrNull()
            if (den != null) list.add(measured("denoise", "نویزگیری", den, page, safe = false, note = ""))
        }

        // Pick: the highest score among the safe candidates.  `maxByOrNull`
        // returns the first of equal scores, and the original is first, so a tie
        // never costs the evidence.
        val best = list.filter { it.safe }.maxByOrNull { it.score } ?: original
        return Choice(best.image, best.name, best.labelFa, list)
    }

    /**
     * Measurement scale.  1400, not 700: at 700 px a page of this form has
     * ~5 px glyphs, and the Persian dots and 1-2 px printed strokes this guard
     * exists to protect are gone from the measurement before it starts.  The
     * guard has to see the structure it is guarding.
     */
    private const val MEASURE_LONG_EDGE = 1400

    private fun measured(
        name: String,
        labelFa: String,
        candidate: Gray,
        original: Gray,
        safe: Boolean,
        note: String
    ): Candidate {
        val sameShape = candidate.w == original.w && candidate.h == original.h
        val originalSmall = ImageOps.downscale(original, MEASURE_LONG_EDGE)
        val candidateSmall = if (sameShape) ImageOps.downscale(candidate, MEASURE_LONG_EDGE) else originalSmall
        val strokeOriginal = strokeEnergy(originalSmall)
        val strokeCandidate = strokeEnergy(candidateSmall)
        val strokeRatio = if (strokeOriginal < 1e-6) 1.0 else strokeCandidate / strokeOriginal
        val inkOriginal = inkMass(originalSmall)
        val inkCandidate = inkMass(candidateSmall)
        val inkRatio = if (inkOriginal < 1e-9) 1.0 else inkCandidate / inkOriginal
        val clipRatio = clipShare(candidateSmall)
        val clipOriginal = clipShare(originalSmall)
        val contrast = spread(candidateSmall)

        var why = note
        var allowed = safe
        if (name != "original") {
            val strokeOk = strokeRatio in STROKE_LO..STROKE_HI
            val inkOk = inkRatio >= INK_LO && inkRatio <= INK_HI
            val clipOk = clipRatio <= max(0.05, clipOriginal * 1.8 + 0.02)
            allowed = sameShape && strokeOk && inkOk && clipOk
            if (!allowed) {
                why = when {
                    !sameShape -> "ابعاد متفاوت"
                    !strokeOk -> "انرژی لبه ${"%.0f".format(100 * strokeRatio)}٪"
                    !inkOk -> "جوهر ${"%.0f".format(100 * inkRatio)}٪"
                    else -> "کلیپ ${"%.1f".format(100 * clipRatio)}٪"
                }
            }
        }
        // Score: closeness of stroke energy to 1.05 (a hair of sharpening is
        // good), wider contrast, no extra clipping.  Bounded 0..1 each.
        val strokeScore = (1.0 - abs(strokeRatio - 1.05) / 0.55).coerceIn(0.0, 1.0)
        val contrastScore = (contrast / 190.0).coerceIn(0.0, 1.0)
        val clipScore = (1.0 - clipRatio / 0.05).coerceIn(0.0, 1.0)
        val score = if (!allowed) 0.0 else 0.45 * strokeScore + 0.40 * contrastScore + 0.15 * clipScore
        return Candidate(
            name, labelFa, candidate, strokeRatio, inkRatio, clipRatio, contrast, allowed, score, why
        )
    }

    /** Mean |Laplacian| over the ink-bearing part of the page. */
    fun strokeEnergy(small: Gray): Double {
        if (small.w < 4 || small.h < 4) return 0.0
        var sum = 0.0
        var n = 0L
        for (y in 1 until small.h - 1) {
            val row = y * small.w
            for (x in 1 until small.w - 1) {
                val c = small.data[row + x].toInt() and 0xFF
                val lap = (small.data[row - small.w + x].toInt() and 0xFF) +
                    (small.data[row + small.w + x].toInt() and 0xFF) +
                    (small.data[row + x - 1].toInt() and 0xFF) +
                    (small.data[row + x + 1].toInt() and 0xFF) - 4 * c
                sum += abs(lap)
                n++
            }
        }
        return if (n == 0L) 0.0 else sum / n
    }

    /** Ink pixels per megapixel, by the pipeline's own local-contrast rule. */
    fun inkMass(small: Gray): Double {
        val ink = ImageOps.adaptiveInk(small, window = 41, k = 0.50)
        var n = 0L
        for (b in ink.data) if (b.toInt() != 0) n++
        return n.toDouble() / (ink.w.toDouble() * ink.h).coerceAtLeast(1.0)
    }

    /** Share of pixels at either end of the scale. */
    fun clipShare(small: Gray): Double {
        var n = 0L
        for (b in small.data) {
            val v = b.toInt() and 0xFF
            if (v <= 2 || v >= 253) n++
        }
        return n.toDouble() / (small.w.toDouble() * small.h).coerceAtLeast(1.0)
    }

    /** 90th minus 10th percentile luminance. */
    fun spread(small: Gray): Double {
        val hist = IntArray(256)
        for (b in small.data) hist[b.toInt() and 0xFF]++
        val total = small.w.toLong() * small.h
        if (total == 0L) return 0.0
        fun pct(p: Double): Int {
            val target = (total * p).toLong()
            var acc = 0L
            for (v in 0 until 256) {
                acc += hist[v]
                if (acc >= target) return v
            }
            return 255
        }
        return (pct(0.90) - pct(0.10)).toDouble()
    }
}
