package ir.atieh.formocr.pipeline

import kotlin.math.roundToInt

/** Decode at or above the working edge, then uniformly reduce once. Never upscale a decode.
 * Reserve at most a third of the heap for two ARGB decode/transform buffers plus
 * an additional working buffer. The rest remains available to UI/native OCR. */
internal object ScannerDecodePlan {
    data class Plan(val sample: Int, val width: Int, val height: Int, val peakBytes: Long)

    fun compute(width: Int, height: Int, heap: Long, limit: Int = 3200): Plan {
        require(width > 0 && height > 0 && heap > 0 && limit > 0)
        val edge = maxOf(width, height)
        var sample = 1
        // The old ceil-to-power-of-two policy turned 3840 into 1920, losing
        // detail before the warp. Stay above the requested edge when possible.
        while (edge.toLong() / (sample.toLong() * 2) >= limit) sample *= 2
        val budget = heap / 3
        fun plan(): Plan {
            val w = ((width.toLong() + sample - 1) / sample).toInt().coerceAtLeast(1)
            val h = ((height.toLong() + sample - 1) / sample).toInt().coerceAtLeast(1)
            val scale = minOf(1.0, limit.toDouble() / maxOf(w, h))
            val tw = (w * scale).roundToInt().coerceAtLeast(1)
            val th = (h * scale).roundToInt().coerceAtLeast(1)
            return Plan(sample, tw, th, 8L * w * h + 4L * tw * th)
        }
        var result = plan()
        while (result.peakBytes > budget && sample < edge && sample <= Int.MAX_VALUE / 2) {
            sample *= 2
            result = plan()
        }
        return result
    }
}
