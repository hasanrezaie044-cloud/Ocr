package ir.atieh.formocr.pipeline

import kotlin.math.abs

/**
 * Binary-first OCR policy. Preserve the rectified original as evidence and
 * prefer a separate adaptive-threshold copy for recognition. Edge energy and
 * clipping are diagnostic measurements, not reasons to reject binary ink.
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

    /**
     * [binarize] is injected so JVM tests stay native-free. The Android OCR
     * engine supplies OpenCvMagicColor.apply (Gaussian-C, block 15, C=10).
     */
    fun choose(
        page: Gray,
        binarize: (Gray) -> Gray = GaussianAdaptiveThreshold::apply
    ): Choice {
        val binary = binarize(page)
        require(binary.w == page.w && binary.h == page.h) { "OCR threshold changed page dimensions" }
        require(GaussianAdaptiveThreshold.isBinary(binary)) { "OCR threshold did not return a binary image" }
        fun measured(name: String, label: String, image: Gray, score: Double): Candidate {
            val source = ImageOps.downscale(page, 1400)
            val candidate = ImageOps.downscale(image, 1400)
            val originalEnergy = strokeEnergy(source)
            val originalInk = inkMass(source)
            return Candidate(
                name, label, image,
                if (originalEnergy < 1e-6) 1.0 else strokeEnergy(candidate) / originalEnergy,
                if (originalInk < 1e-9) 1.0 else inkMass(candidate) / originalInk,
                clipShare(candidate), spread(candidate), true, score, ""
            )
        }
        val original = measured("original", "اصلی (بدون بهبود)", page, 0.0)
        val chosen = measured("black_white", "سیاه و سفید (گوسی ۱۵، C=۱۰)", binary, 1.0)
        return Choice(binary, chosen.name, chosen.labelFa, listOf(original, chosen))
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
