package ir.atieh.formocr.pipeline

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Presentation-only vertical mesh from measured horizontal rules; never redraws ink.
 * Run after the existing page perspective warp. Non-ruled/ambiguous pages abstain.
 * Does not repair folds, missing pixels, or arbitrary book curvature.
 */
object ScanDewarp {
    data class Result(val page: Gray, val applied: Boolean, val rules: Int, val reason: String)
    private const val BANDS = 17

    fun apply(page: Gray): Result {
        fun unchanged(reason: String, rules: Int = 0) = Result(page, false, rules, reason)
        if (page.w < 240 || page.h < 300) return unchanged("تصویر کوچک است")
        // Bounded detector; the actual inverse warp always samples the full resolution.
        val small = ImageOps.downscale(page, 1000)
        val w = small.w; val h = small.h
        // A rectified sheet still has unprinted margins. Requiring a rule in
        // the outer 4% sampled the desk/paper margin and rejected valid tables.
        // Require evidence across the interior 84%, retaining all image pixels.
        val xs = DoubleArray(BANDS) { (0.08 + 0.84 * it / (BANDS - 1)) * (w - 1) }
        val half = max(4, w / 40)
        val scores = Array(BANDS) { DoubleArray(h) }
        for (b in 0 until BANDS) {
            val x0 = (xs[b].toInt() - half).coerceAtLeast(0)
            val x1 = (xs[b].toInt() + half).coerceAtMost(w - 1)
            for (y in 2 until h - 2) {
                var contrast = 0.0
                for (x in x0..x1) {
                    val background = max(small[x, y - 2], small[x, y + 2])
                    contrast += (background - small[x, y]).coerceAtLeast(0)
                }
                scores[b][y] = contrast / (x1 - x0 + 1)
            }
        }
        val mid = BANDS / 2
        val seeds = (3 until h - 3).filter { y ->
            scores[mid][y] >= 22 && scores[mid][y] >= scores[mid][y - 1] && scores[mid][y] > scores[mid][y + 1]
        }.sortedByDescending { scores[mid][it] }
        val tracks = mutableListOf<DoubleArray>()
        val separation = max(6, h / 160)
        val step = max(3, h / 100)
        for (seed in seeds) {
            if (tracks.any { abs(it[mid] - seed) < separation }) continue
            val track = DoubleArray(BANDS); track[mid] = seed.toDouble()
            var valid = true
            for (direction in listOf(-1, 1)) {
                var b = mid + direction
                while (b in 0 until BANDS) {
                    val prev = track[b - direction].roundToInt()
                    val best = (max(3, prev - step)..min(h - 4, prev + step)).maxByOrNull { y ->
                        scores[b][y] - 1.5 * abs(y - prev)
                    } ?: prev
                    if (scores[b][best] < 22) { valid = false; break }
                    track[b] = best.toDouble()
                    b += direction
                }
                if (!valid) break
            }
            // Thick/anti-aliased rules can offer two different centre-band seeds
            // that converge onto the same rule elsewhere. Keep the stronger track.
            if (valid && tracks.none { other ->
                    track.indices.any { abs(track[it] - other[it]) < max(4, h / 160) }
                }) tracks += track
            if (tracks.size >= 100) break
        }
        tracks.sortBy { it.average() }
        if (tracks.size < 6) return unchanged("خطوط پیوستهٔ کافی پیدا نشد", tracks.size)
        if (tracks.last().average() - tracks.first().average() < h * 0.50)
            return unchanged("پوشش خطوط کافی نیست", tracks.size)
        // No crossing, duplicated tracks, strong local compression or zig-zag paths.
        for (i in tracks.indices) {
            val t = tracks[i]
            for (b in 1 until BANDS - 1) if (abs(t[b - 1] - 2 * t[b] + t[b + 1]) > max(3.0, h * 0.005))
                return unchanged("مسیر خطوط نامطمئن است", tracks.size)
            if (i > 0) {
                val previous = tracks[i - 1]
                val gap = t.average() - previous.average()
                for (b in 0 until BANDS) if (t[b] - previous[b] < max(4.0, gap * 0.55) || t[b] - previous[b] > gap * 1.65)
                    return unchanged("فاصلهٔ خطوط نامطمئن است", tracks.size)
            }
        }
        val displacement = tracks.maxOf { t -> t.maxOf { abs(it - t.average()) } }
        if (displacement < 1.2) return unchanged("خطوط از قبل صاف هستند", tracks.size)
        if (displacement > h * 0.06) return unchanged("خمیدگی بیش از محدودهٔ ایمن است", tracks.size)
        // Fixed top/bottom anchors retain every margin and the final row.
        if (tracks.first().minOrNull()!! < 5 || tracks.last().maxOrNull()!! > h - 6)
            return unchanged("خطوط به لبه نزدیک هستند", tracks.size)
        val scaleX = (page.w - 1).toDouble() / (w - 1)
        val scaleY = (page.h - 1).toDouble() / (h - 1)
        val anchors = listOf(DoubleArray(BANDS)) + tracks + listOf(DoubleArray(BANDS) { (h - 1).toDouble() })
        val targets = anchors.map { it.average() * scaleY }
        val out = Gray.of(page.w, page.h)
        for (x in 0 until page.w) {
            val sx = x / scaleX
            var band = 0
            while (band < BANDS - 2 && sx > xs[band + 1]) band++
            val blend = ((sx - xs[band]) / (xs[band + 1] - xs[band])).coerceIn(0.0, 1.0)
            val sourceYs = anchors.map { (it[band] * (1 - blend) + it[band + 1] * blend) * scaleY }
            var row = 0
            for (y in 0 until page.h) {
                while (row < targets.lastIndex - 1 && y > targets[row + 1]) row++
                val fraction = (y - targets[row]) / (targets[row + 1] - targets[row])
                val sourceY = (sourceYs[row] * (1 - fraction) + sourceYs[row + 1] * fraction).coerceIn(0.0, (page.h - 1).toDouble())
                val y0 = floor(sourceY).toInt(); val y1 = min(page.h - 1, y0 + 1)
                val f = sourceY - y0
                out[x, y] = (page[x, y0] * (1 - f) + page[x, y1] * f).roundToInt()
            }
        }
        return Result(out, true, tracks.size, "صاف‌سازی اسکن با خطوط اندازه‌گیری‌شده")
    }
}

/** Only scanner presentation calls this. Engines retain their existing source. */
object ScanPresentation {
    fun render(page: Gray, mode: ScanMode): Gray {
        if (mode == ScanMode.ORIGINAL || mode == ScanMode.GRAYSCALE) return page
        val geometry = ScanDewarp.apply(page)
        AppLog.add("صاف‌سازی اسکن: ${geometry.reason}؛ خطوط=${geometry.rules}؛ اعمال=${geometry.applied}")
        return when (mode) {
            ScanMode.SMART, ScanMode.MAGIC_COLOR, ScanMode.DOCUMENT, ScanMode.AUTO -> ScanPaperTone.apply(geometry.page)
            else -> Enhancer.present(geometry.page, mode)
        }
    }
}
