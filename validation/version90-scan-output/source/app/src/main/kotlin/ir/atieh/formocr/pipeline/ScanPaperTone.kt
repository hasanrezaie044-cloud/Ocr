package ir.atieh.formocr.pipeline

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Scanner-only continuous-tone paper correction, not a recognition threshold.
 * Upper-percentile tile backgrounds avoid treating printed rules as illumination.
 * No despeckling or morphological operations: faint dots remain image evidence.
 */
object ScanPaperTone {
    fun apply(src: Gray): Gray {
        if (src.w < 2 || src.h < 2) return src.copy()
        val tile = max(24, min(src.w, src.h) / 16)
        val nx = (src.w + tile - 1) / tile
        val ny = (src.h + tile - 1) / tile
        val backgrounds = DoubleArray(nx * ny)
        for (ty in 0 until ny) for (tx in 0 until nx) {
            val histogram = IntArray(256)
            var count = 0
            for (y in ty * tile until min(src.h, (ty + 1) * tile) step 2)
                for (x in tx * tile until min(src.w, (tx + 1) * tile) step 2) {
                    histogram[src[x,y]]++; count++
                }
            var sum = 0; var percentile = 255
            for (v in 0..255) {
                sum += histogram[v]
                if (sum >= max(1, (count * 0.85).roundToInt())) { percentile = v; break }
            }
            backgrounds[ty * nx + tx] = percentile.toDouble()
        }
        val out = Gray.of(src.w, src.h)
        for (y in 0 until src.h) {
            val gy = (y.toDouble() / tile - 0.5).coerceIn(0.0, (ny - 1).toDouble())
            val y0 = floor(gy).toInt(); val y1 = min(ny - 1, y0 + 1); val fy = gy - y0
            for (x in 0 until src.w) {
                val gx = (x.toDouble() / tile - 0.5).coerceIn(0.0, (nx - 1).toDouble())
                val x0 = floor(gx).toInt(); val x1 = min(nx - 1, x0 + 1); val fx = gx - x0
                val top = backgrounds[y0 * nx + x0] * (1-fx) + backgrounds[y0 * nx + x1] * fx
                val bottom = backgrounds[y1 * nx + x0] * (1-fx) + backgrounds[y1 * nx + x1] * fx
                val bg = top * (1-fy) + bottom * fy
                // Do not amplify desk/very dark regions into artificial white paper.
                out[x,y] = if (bg < 64) src[x,y] else
                    (255 * (src[x,y] / bg).coerceIn(0.0, 1.0).pow(1.45)).roundToInt().coerceIn(0,255)
            }
        }
        return out
    }
}

/** One entry point for complete scan output, injected IO makes its contract testable. */
object ScanOutput {
    fun render(page: Gray, mode: ScanMode = ScanMode.SMART): Gray = ScanPresentation.render(page, mode)

    fun <T> export(readEvidence: () -> Gray, writeDerivative: (Gray) -> T,
                   mode: ScanMode = ScanMode.SMART): T {
        val evidence = readEvidence()
        val rendered = render(evidence, mode)
        return writeDerivative(rendered)
    }
}
