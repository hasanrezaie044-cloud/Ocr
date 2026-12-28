package ir.atieh.formocr.research

import java.math.BigInteger

/** Portable part of the research preprocessing. Native INTER_LINEAR resize is injected.
 * Input: unsigned grayscale bytes, row-major. Output: white ink on black 32x32.
 * Exact-rational threshold/bounds/aspect/framing match the deterministic Python reference.
 * Native IPP/non-IPP Otsu floating ties are deliberately not inherited. No Android dependencies.
 */
object BinaryGlyphFrame {
    fun prepare(
        width: Int, height: Int, gray: ByteArray,
        resizeLinear: (ByteArray, Int, Int, Int, Int) -> ByteArray
    ): ByteArray? {
        require(width in 1..4096 && height in 1..4096)
        require(width.toLong() * height == gray.size.toLong())
        val histogram = IntArray(256)
        for (b in gray) histogram[b.toInt() and 255]++
        // Exact rational Otsu score comparison, earliest threshold on ties.
        // Native IPP and non-IPP implementations can differ at numerical ties.
        val total = gray.size.toLong()
        var sum = 0L
        for (i in histogram.indices) sum += i.toLong() * histogram[i]
        var countLow = 0L
        var sumLow = 0L
        var bestNumerator = BigInteger.ZERO
        var bestDenominator = BigInteger.ONE
        var threshold = 0
        for (t in 0..255) {
            countLow += histogram[t]
            sumLow += t.toLong() * histogram[t]
            val countHigh = total - countLow
            if (countLow == 0L || countHigh == 0L) continue
            val delta = BigInteger.valueOf(sumLow).multiply(BigInteger.valueOf(total))
                .subtract(BigInteger.valueOf(sum).multiply(BigInteger.valueOf(countLow)))
            val numerator = delta.multiply(delta)
            val denominator = BigInteger.valueOf(countLow).multiply(BigInteger.valueOf(countHigh))
            if (numerator.multiply(bestDenominator) > bestNumerator.multiply(denominator)) {
                bestNumerator = numerator
                bestDenominator = denominator
                threshold = t
            }
        }
        var left = width
        var right = -1
        var top = height
        var bottom = -1
        for (y in 0 until height) for (x in 0 until width) {
            if ((gray[y * width + x].toInt() and 255) <= threshold) {
                left = minOf(left, x); right = maxOf(right, x)
                top = minOf(top, y); bottom = maxOf(bottom, y)
            }
        }
        if (right < left) return null
        val w = right - left + 1
        val h = bottom - top + 1
        val ink = ByteArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            ink[y * w + x] = if ((gray[(top + y) * width + left + x].toInt() and 255) <= threshold) 255.toByte() else 0
        }
        val scale = 26.0 / maxOf(w, h)
        // Python round() uses ties-to-even, not Kotlin roundToInt().
        val resizedW = maxOf(1, Math.rint(w * scale).toInt())
        val resizedH = maxOf(1, Math.rint(h * scale).toInt())
        val resized = resizeLinear(ink, w, h, resizedW, resizedH)
        require(resized.size == resizedW * resizedH)
        val frame = ByteArray(32 * 32)
        val dx = (32 - resizedW) / 2
        val dy = (32 - resizedH) / 2
        for (y in 0 until resizedH) {
            System.arraycopy(resized, y * resizedW, frame, (dy + y) * 32 + dx, resizedW)
        }
        return frame
    }
}
