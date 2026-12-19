package ir.atieh.formocr.pipeline

import kotlin.math.exp
import kotlin.math.roundToInt

/** JVM-testable Gaussian-C reference; production OCR uses the OpenCV implementation. */
internal object GaussianAdaptiveThreshold {
    const val BLOCK_SIZE = 15
    const val C = 10.0

    // OpenCV's automatic sigma for a 15x15 Gaussian kernel.
    private val kernel = DoubleArray(BLOCK_SIZE) { i ->
        val distance = i - BLOCK_SIZE / 2
        exp(-distance * distance / (2.0 * 2.6 * 2.6))
    }.let { weights ->
        val total = weights.sum()
        FloatArray(weights.size) { (weights[it] / total).toFloat() }
    }

    fun isBinary(page: Gray): Boolean = page.w > 0 && page.h > 0 &&
        page.data.all { it == 0.toByte() || it == 255.toByte() }

    /** 0=ink, 255=paper. Replicated borders, local Gaussian mean minus C. */
    fun apply(page: Gray): Gray {
        require(page.w > 0 && page.h > 0)
        // Preserve already-binarized imports rather than thresholding away solid ink interiors.
        if (isBinary(page)) return page
        val out = Gray.of(page.w, page.h)
        val radius = BLOCK_SIZE / 2
        // Cache only the horizontal rows needed by the vertical pass.
        val cache = Array(BLOCK_SIZE) { FloatArray(page.w) }
        val cachedRow = IntArray(BLOCK_SIZE) { -1 }
        for (y in 0 until page.h) {
            for (k in 0 until BLOCK_SIZE) {
                val sourceY = (y + k - radius).coerceIn(0, page.h - 1)
                val slot = sourceY % BLOCK_SIZE
                if (cachedRow[slot] != sourceY) {
                    for (x in 0 until page.w) {
                        var mean = 0f
                        for (j in 0 until BLOCK_SIZE) {
                            val sourceX = (x + j - radius).coerceIn(0, page.w - 1)
                            mean += page[sourceX, sourceY] * kernel[j]
                        }
                        cache[slot][x] = mean
                    }
                    cachedRow[slot] = sourceY
                }
            }
            for (x in 0 until page.w) {
                var mean = 0f
                for (k in 0 until BLOCK_SIZE) {
                    val sourceY = (y + k - radius).coerceIn(0, page.h - 1)
                    mean += cache[sourceY % BLOCK_SIZE][x] * kernel[k]
                }
                out[x, y] = if (page[x, y] > mean.roundToInt() - C) 255 else 0
            }
        }
        return out
    }
}
