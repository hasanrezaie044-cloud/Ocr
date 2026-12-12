package ir.atieh.formocr.pipeline

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * What paper this is, said as precisely as the measurement allows and no more.
 *
 * A0 to A6 are the *same shape*: the whole point of the ISO A series is that
 * 210x297 and 297x420 and 420x594 all have the ratio 1:sqrt(2).  A single
 * uncalibrated camera frame therefore cannot tell A4 from A5 — claiming it could
 * would be the kind of confident nonsense this project exists to avoid.  So
 * [estimate] answers in two tiers:
 *
 *  * **ratio only** (what a camera gives): the *family* and every member of it
 *    that fits, with `needsChoice = true` and a confidence derived from how
 *    close the measured ratio is to the family's;
 *  * **a real length** ([Estimate] with `measuredLongMm`): one candidate, chosen
 *    by millimetres, with `needsChoice = false`.  That is only legitimate when
 *    something in the frame supplies scale — a calibrated camera at a known
 *    distance, a DPI-tagged import, or a page the user has already sized.
 *
 * The ratio used is the rectified page's, i.e. measured *after* perspective
 * correction, never the raw quadrilateral's (a page shot at an angle has a
 * different apparent ratio, which is how "A4" turns into "Letter").
 */
object PaperSize {

    enum class Family { A_SERIES, LETTER, LEGAL, RECEIPT, BUSINESS_CARD, CUSTOM }

    data class Spec(
        val id: String,
        val label: String,
        val widthMm: Double,
        val heightMm: Double,
        val family: Family
    ) {
        val shortMm: Double get() = min(widthMm, heightMm)
        val longMm: Double get() = max(widthMm, heightMm)
        val ratio: Double get() = longMm / shortMm
    }

    /** ISO A series, plus the sizes a scanner is actually asked for. */
    val ALL: List<Spec> = listOf(
        Spec("A0", "A0", 841.0, 1189.0, Family.A_SERIES),
        Spec("A1", "A1", 594.0, 841.0, Family.A_SERIES),
        Spec("A2", "A2", 420.0, 594.0, Family.A_SERIES),
        Spec("A3", "A3", 297.0, 420.0, Family.A_SERIES),
        Spec("A4", "A4", 210.0, 297.0, Family.A_SERIES),
        Spec("A5", "A5", 148.0, 210.0, Family.A_SERIES),
        Spec("A6", "A6", 105.0, 148.0, Family.A_SERIES),
        Spec("LETTER", "Letter", 215.9, 279.4, Family.LETTER),
        Spec("LEGAL", "Legal", 215.9, 355.6, Family.LEGAL),
        // A thermal receipt roll is not a fixed size; 80 mm wide and a
        // 200 mm tear-off is the common case and only the *ratio* is used.
        Spec("RECEIPT", "رسید", 80.0, 200.0, Family.RECEIPT),
        // ISO/IEC 7810 ID-1, the card every wallet carries.
        Spec("CARD", "کارت ویزیت", 53.98, 85.6, Family.BUSINESS_CARD),
        Spec("CUSTOM", "دلخواه", 0.0, 0.0, Family.CUSTOM)
    )

    data class Candidate(val spec: Spec, val landscape: Boolean, val errorPermille: Double)

    data class Estimate(
        val candidates: List<Candidate>,
        val family: Family,
        /** Measured long/short ratio, after perspective correction. */
        val ratio: Double,
        /** 0..1.  Above 0.5 means "this family is right", never "this size is right". */
        val confidence: Float,
        /** True when more than one size fits and only the user can choose. */
        val needsChoice: Boolean,
        /** The one size, when a real length was supplied. */
        val exact: Candidate?,
        val note: String
    )

    /** Tolerance on a ratio match: 3 % covers paper cutting and rectification. */
    private const val RATIO_TOLERANCE = 0.03

    fun byId(id: String): Spec? = ALL.firstOrNull { it.id.equals(id, ignoreCase = true) }

    /**
     * @param ratio        long side / short side of the rectified page
     * @param measuredLongMm the long side in millimetres, when the caller has a
     *        real scale reference; pass null otherwise (a camera frame has none)
     */
    fun estimate(ratio: Double, measuredLongMm: Double? = null): Estimate {
        if (!ratio.isFinite() || ratio < 1.0) {
            return Estimate(emptyList(), Family.CUSTOM, ratio, 0f, true, null, "نسبت نامعتبر")
        }
        if (measuredLongMm != null && measuredLongMm > 0.0) {
            val best = ALL.filter { it.family != Family.CUSTOM }
                .minByOrNull { abs(it.longMm - measuredLongMm) }!!
            val err = abs(best.longMm - measuredLongMm) / best.longMm
            val candidate = Candidate(best, ratio < 1.0, err * 1000.0)
            return if (err <= 0.05) {
                Estimate(
                    listOf(candidate), best.family, ratio, (1.0 - err * 4).toFloat().coerceIn(0f, 1f),
                    false, candidate, "اندازهٔ میلی‌متری: ${"%.0f".format(measuredLongMm)}"
                )
            } else {
                Estimate(
                    listOf(candidate), Family.CUSTOM, ratio, 0.3f, true, null,
                    "طول اندازه‌گیری‌شده با هیچ اندازهٔ استانداردی نمی‌خواند"
                )
            }
        }

        val matches = ALL.filter { it.family != Family.CUSTOM }
            .map { spec ->
                Candidate(spec, false, abs(spec.ratio - ratio) / spec.ratio * 1000.0)
            }
            .filter { it.errorPermille <= RATIO_TOLERANCE * 1000.0 }
            .sortedBy { it.errorPermille }

        if (matches.isEmpty()) {
            return Estimate(
                emptyList(), Family.CUSTOM, ratio, 0.15f, true, null,
                "نسبت ${"%.3f".format(ratio)} به هیچ اندازهٔ استانداردی نزدیک نیست"
            )
        }
        // The family of the best match; every member of that family shares the
        // ratio, so all of them are listed and the user chooses.
        val family = matches.first().spec.family
        val sameFamily = matches.filter { it.spec.family == family }
        val deviation = sameFamily.minOf { it.errorPermille } / 1000.0
        val confidence = (1.0 - deviation / RATIO_TOLERANCE).coerceIn(0.0, 1.0).toFloat()
        // The A series is the case that must be explicit: seven sizes, one shape.
        val needsChoice = sameFamily.size > 1
        val note = if (needsChoice && family == Family.A_SERIES) {
            "خانوادهٔ A (نسبت ۱:√۲)؛ A0 تا A6 هم‌شکل‌اند و فقط با مرجع اندازه می‌شود " +
                "A4 را از A5 جدا کرد"
        } else if (needsChoice) {
            "چند اندازه با این نسبت سازگارند؛ انتخاب کاربر لازم است"
        } else {
            "یک اندازهٔ سازگار"
        }
        return Estimate(sameFamily.ifEmpty { matches }, family, ratio, confidence, needsChoice, null, note)
    }

    /**
     * The ratio of a detected quadrilateral, at the page's own aspect — the
     * cheap pre-rectification estimate used by the live overlay.
     *
     * Side lengths, not the bounding box: the bounding box of a page held at an
     * angle is `w cos + h sin`, which overestimates by up to 40 % at 25 degrees.
     */
    fun quadRatio(quad: FloatArray): Double {
        if (quad.size != 8) return 0.0
        fun side(a: Int, b: Int) = kotlin.math.hypot(
            (quad[b * 2] - quad[a * 2]).toDouble(),
            (quad[b * 2 + 1] - quad[a * 2 + 1]).toDouble()
        )
        val w = (side(0, 1) + side(3, 2)) / 2.0
        val h = (side(0, 3) + side(1, 2)) / 2.0
        if (w <= 1.0 || h <= 1.0) return 0.0
        return max(w, h) / min(w, h)
    }
}
