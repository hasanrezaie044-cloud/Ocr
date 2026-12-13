package ir.atieh.formocr.pipeline

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Is the quad the live detector found actually a *sheet of paper*?
 *
 * The report of 2026-12-13 (three screenshots of a phone held over a patterned
 * carpet) shows the failure this exists to stop: the outline locks onto a fold
 * of the carpet, the quad grows until it covers most of the frame, and the
 * shutter is offered as «آماده».  The capture then reads nothing -- a carpet is
 * not a table -- and the only thing that was ever wrong was the promise on
 * screen.  A wrong green box is worse than no box: the user aims at it.
 *
 * Four measurements separate a sheet from a patterned background, and all four
 * are cheap enough to run on every analysed frame (six a second, at ~640 px):
 *
 *  * **Flatness** -- the fraction of interior samples lying within
 *    [FLAT_BAND] luma of the interior median.  Paper is one tone; a carpet, a
 *    wood floor or a printed cloth is dozens.  This is the measurement that
 *    carries the decision.
 *  * **Area** -- a sheet fills a sensible part of the frame.  A quad covering
 *    95 % of it is the background itself ([MAX_AREA]), and one under 5 % cannot
 *    be read even if it is paper ([MIN_AREA]).
 *  * **Aspect** -- long side over short side.  Every page this app reads is
 *    between A4 and a till receipt; a 6:1 sliver is a *band* of the scene (the
 *    second screenshot), not a page.
 *  * **Edge steps** -- a sheet has a brightness step at its border, because it
 *    casts an edge.  At least two of the four sides must show one
 *    ([MIN_EDGE_STEPS], [EDGE_STEP]): a carpet fold has texture on both sides
 *    and no step.
 *
 * The gate is deliberately **only** used for live guidance, like
 * [LiveDocumentGuard]: a gallery image has already been cropped by the user or
 * another app, and refusing to read it because its interior is busy (a photo of
 * a printed magazine, say) would be wrong.  The still pipeline keeps its own
 * rules.
 */
object PaperGate {

    /** Why a quad was or was not accepted, with the numbers behind it. */
    data class Verdict(
        val ok: Boolean,
        val reason: String,
        val flatness: Float,
        val area: Float,
        val aspect: Float,
        val edgeSteps: Int,
        val contrast: Float
    ) {
        /** One line for the event log; the numbers are what make it diagnosable. */
        fun lineFa(): String =
            (if (ok) "برگه پذیرفته شد" else "کادر رد شد") +
                ": صافی=${"%.2f".format(flatness)}" +
                "، مساحت=${"%.0f".format(area * 100)}٪" +
                "، نسبت=${"%.2f".format(aspect)}" +
                "، لبه‌های واضح=$edgeSteps" +
                "، تفاوت روشنایی=${"%.0f".format(contrast)}" +
                (if (ok) "" else " — $reason")
    }

    /** Interior samples inside this luma band count as "the same tone". */
    private const val FLAT_BAND = 18

    /** Share of interior samples that must be one tone. */
    private const val MIN_FLATNESS = 0.55f

    private const val MIN_AREA = 0.05f
    private const val MAX_AREA = 0.93f

    /** Long/short side.  A4 is 1.41; a landscape A4 is the same number. */
    private const val MAX_ASPECT = 2.8f
    private const val MIN_ASPECT = 0.36f

    /** Mean luma difference across a side that counts as a visible edge. */
    private const val EDGE_STEP = 12f
    private const val MIN_EDGE_STEPS = 2

    private const val INTERIOR_U = 22
    private const val INTERIOR_V = 30
    private const val EDGE_SAMPLES = 24

    fun inspect(g: Gray, quad: DocumentDetector.Quad): Verdict = inspect(
        g,
        floatArrayOf(
            quad.x[0], quad.y[0], quad.x[1], quad.y[1],
            quad.x[2], quad.y[2], quad.x[3], quad.y[3]
        )
    )

    /**
     * @param corners eight floats, TL TR BR BL, in [g]'s pixel coordinates
     */
    fun inspect(g: Gray, corners: FloatArray): Verdict {
        if (corners.size < 8) return reject("کادر چهار گوشه ندارد", 0f, 0f, 0f, 0, 0f)
        val area = runCatching { areaFraction(g, corners) }.getOrDefault(0f)
        if (area < MIN_AREA) return reject("کادر کوچک‌تر از آن است که برگه باشد", 0f, area, 0f, 0, 0f)
        if (area > MAX_AREA) return reject("کادر تمام کادر دوربین را گرفته (زمینه، نه برگه)", 0f, area, 0f, 0, 0f)

        val aspect = runCatching { aspectRatio(corners) }.getOrDefault(0f)
        if (aspect > MAX_ASPECT || aspect < MIN_ASPECT) {
            return reject("کادر مثل یک نوار باریک است، نه یک برگه", 0f, area, aspect, 0, 0f)
        }

        val samples = interiorSamples(g, corners)
        if (samples.isEmpty()) return reject("داخل کادر خوانده نشد", 0f, area, aspect, 0, 0f)
        val median = medianOf(samples)
        val flat = samples.count { abs(it.toInt() - median) <= FLAT_BAND }.toFloat() / samples.size
        val steps = edgeSteps(g, corners)
        val contrast = contrastOf(g, corners)

        val ok = flat >= MIN_FLATNESS && steps >= MIN_EDGE_STEPS
        val reason = when {
            ok -> ""
            flat < MIN_FLATNESS -> "داخل کادر یک‌دست نیست (بافت زمینه، نه کاغذ)"
            else -> "لبهٔ برگه در برابر زمینه دیده نمی‌شود"
        }
        return Verdict(
            ok = ok, reason = reason, flatness = flat, area = area,
            aspect = aspect, edgeSteps = steps, contrast = contrast
        )
    }

    private fun reject(
        why: String,
        flat: Float,
        area: Float,
        aspect: Float,
        steps: Int,
        contrast: Float
    ) = Verdict(false, why, flat, area, aspect, steps, contrast)

    /** Bilinear point on the quad; u runs left→right, v top→bottom. */
    private fun point(c: FloatArray, u: Float, v: Float): FloatArray {
        val tx = c[0] + (c[2] - c[0]) * u
        val ty = c[1] + (c[3] - c[1]) * u
        val bx = c[6] + (c[4] - c[6]) * u
        val by = c[7] + (c[5] - c[7]) * u
        return floatArrayOf(tx + (bx - tx) * v, ty + (by - ty) * v)
    }

    private fun sampleAt(g: Gray, x: Float, y: Float): Int? {
        val xi = x.toInt()
        val yi = y.toInt()
        if (xi < 0 || yi < 0 || xi >= g.w || yi >= g.h) return null
        return g.data[yi * g.w + xi].toInt() and 0xFF
    }

    private fun areaFraction(g: Gray, c: FloatArray): Float {
        var a = 0.0
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            a += c[i * 2].toDouble() * c[j * 2 + 1] - c[j * 2].toDouble() * c[i * 2 + 1]
        }
        return (abs(a) / 2.0 / (g.w.toDouble() * g.h)).toFloat()
    }

    private fun aspectRatio(c: FloatArray): Float {
        fun len(i: Int, j: Int) = kotlin.math.hypot(
            (c[j * 2] - c[i * 2]).toDouble(),
            (c[j * 2 + 1] - c[i * 2 + 1]).toDouble()
        ).toFloat()
        val w = (len(0, 1) + len(3, 2)) / 2f
        val h = (len(0, 3) + len(1, 2)) / 2f
        if (w <= 0f || h <= 0f) return 0f
        return max(w, h) / min(w, h)
    }

    /** Luma samples from the quad's interior, shrunk slightly to avoid the edge. */
    private fun interiorSamples(g: Gray, c: FloatArray): IntArray {
        val out = IntArray(INTERIOR_U * INTERIOR_V)
        var n = 0
        for (j in 0 until INTERIOR_V) {
            val v = 0.06f + 0.88f * j / (INTERIOR_V - 1)
            for (i in 0 until INTERIOR_U) {
                val u = 0.06f + 0.88f * i / (INTERIOR_U - 1)
                val p = point(c, u, v)
                sampleAt(g, p[0], p[1])?.let { out[n++] = it }
            }
        }
        return out.copyOf(n)
    }

    private fun medianOf(samples: IntArray): Int {
        val sorted = samples.copyOf()
        sorted.sort()
        return sorted[sorted.size / 2]
    }

    /**
     * How many of the four sides show a luma step against the outside.
     *
     * A page casts an edge; the two sides that are edge-on to the light may show
     * almost none, which is why the bar is two and not four.
     */
    private fun edgeSteps(g: Gray, c: FloatArray): Int {
        var count = 0
        // 0 = top, 1 = right, 2 = bottom, 3 = left
        for (side in 0 until 4) {
            var sum = 0f
            var n = 0
            for (k in 0 until EDGE_SAMPLES) {
                val t = 0.06f + 0.88f * k / (EDGE_SAMPLES - 1)
                val (uIn, vIn, uOut, vOut) = when (side) {
                    0 -> listOf(t, 0.04f, t, -0.04f)
                    1 -> listOf(0.96f, t, 1.04f, t)
                    2 -> listOf(t, 0.96f, t, 1.04f)
                    else -> listOf(0.04f, t, -0.04f, t)
                }
                val pin = point(c, uIn, vIn)
                val pout = point(c, uOut, vOut)
                val a = sampleAt(g, pin[0], pin[1]) ?: continue
                val b = sampleAt(g, pout[0], pout[1]) ?: continue
                sum += abs(a - b).toFloat()
                n++
            }
            if (n >= EDGE_SAMPLES / 2 && sum / n >= EDGE_STEP) count++
        }
        return count
    }

    /** Median interior luma minus median luma just outside the quad. */
    private fun contrastOf(g: Gray, c: FloatArray): Float {
        val inner = interiorSamples(g, c)
        if (inner.isEmpty()) return 0f
        val outer = ArrayList<Int>(EDGE_SAMPLES * 4)
        for (side in 0 until 4) {
            for (k in 0 until EDGE_SAMPLES) {
                val t = 0.06f + 0.88f * k / (EDGE_SAMPLES - 1)
                val (u, v) = when (side) {
                    0 -> t to -0.05f
                    1 -> 1.05f to t
                    2 -> t to 1.05f
                    else -> -0.05f to t
                }
                val p = point(c, u, v)
                sampleAt(g, p[0], p[1])?.let { outer.add(it) }
            }
        }
        if (outer.isEmpty()) return 0f
        return medianOf(inner).toFloat() - medianOf(outer.toIntArray()).toFloat()
    }
}
