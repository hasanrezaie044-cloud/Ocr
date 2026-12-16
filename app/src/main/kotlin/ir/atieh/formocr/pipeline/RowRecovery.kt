package ir.atieh.formocr.pipeline

import kotlin.math.abs
import kotlin.math.roundToInt

/** No template row count is used to manufacture geometry. All insertions are inside measured spans. */
internal object RowRecovery {
    fun interpolate(lines: List<Int>, hasContent: (Int, Int) -> Boolean = { _, _ -> true }): List<Int> {
        val ordered = lines.distinct().sorted()
        if(ordered.size < 4 || ordered.size - 1 >= 40) return ordered
        val gaps = ordered.zipWithNext { a,b -> b-a }.filter { it >= 6 }.sorted()
        if(gaps.isEmpty()) return ordered
        val pitch = gaps[gaps.size / 2].toDouble()
        val result = mutableListOf(ordered.first())
        for((a,b) in ordered.zipWithNext()) {
            val gap = b-a
            val parts = (gap / pitch).roundToInt()
            if(gap > 1.5 * pitch && parts in 2..8 && abs(gap - parts * pitch) <= pitch * .25 &&
                result.size + parts + (ordered.size - ordered.indexOf(b) - 1) <= 41 &&
                (0 until parts).all { i -> hasContent(a + gap*i/parts, a + gap*(i+1)/parts) }) {
                for(i in 1 until parts) result += a + (gap.toDouble() * i / parts).roundToInt()
            }
            result += b
        }
        return if(result.size <= 201) result else ordered
    }
    /** Binary ink mask: ignore horizontal rules and margins around every vertical rule.
     * Multiple occupied scanlines and a minimum density reject isolated dust pixels. */
    fun hasCellContent(ink: Gray, rules: List<Int>, top: Int, bottom: Int): Boolean {
        if(rules.size < 2 || bottom <= top) return false
        val margin = maxOf(2, ((bottom-top)*.15).roundToInt())
        val xs = (rules.first().coerceAtLeast(0) until rules.last().coerceAtMost(ink.w))
            .filter { x -> rules.none { abs(it-x) <= margin } }
        if(xs.isEmpty()) return false
        var pixels = 0
        var occupied = 0
        var area = 0
        for(y in (top+margin).coerceAtLeast(0) until (bottom-margin).coerceAtMost(ink.h)) {
            val count = xs.count { x -> ink[x,y] != 0 }
            if(count > xs.size * .35) continue // horizontal rule, not cell contents
            area += xs.size
            pixels += count
            if(count >= 2) occupied++
        }
        return occupied >= 2 && pixels >= 6 && pixels >= area * .002
    }

    fun preservesMeasuredBand(boundaries: List<Int>, top: Int, bottom: Int, pitch: Double): Boolean {
        if (!pitch.isFinite() || pitch <= 0 || bottom <= top) return false
        val tolerance = maxOf(2.0,pitch*.08)
        return (bottom-top).toDouble() in (pitch*.65)..(pitch*1.35) &&
            boundaries.any { abs(it-top) <= tolerance } && boundaries.any { abs(it-bottom) <= tolerance }
    }

    fun trimTrailingWhitespace(lines: List<Int>, hasContent: (Int, Int) -> Boolean): List<Int> {
        val last = lines.zipWithNext().indexOfLast { (a,b) -> hasContent(a,b) }
        val empty = lines.size - 2 - last
        // Require consecutive empty bands; never turn a small detection into no table.
        return if(empty >= 2 && last >= 19) lines.take(last + 2) else lines
    }
    fun extend(lines: List<Int>, top: Int, bottom: Int, pageHeight: Int): List<Int> {
        if(lines.size < 3) return lines
        val gaps = lines.zipWithNext { a,b -> b-a }.sorted()
        val pitch = gaps[gaps.size/2].toDouble()
        if(pitch < 6 || gaps.any { abs(it-pitch) > .25*pitch }) return lines
        val result = lines.toMutableList()
        for((edge, anchor) in listOf(top to lines.first(), bottom to lines.last())) {
            val count = (abs(edge-anchor)/pitch).roundToInt()
            if(edge !in 1 until pageHeight || count !in 1..100 || abs(abs(edge-anchor)-count*pitch) > .30*pitch) continue
            val direction = if(edge < anchor) -1 else 1
            for(i in 1..count) result += (anchor + direction * abs(edge-anchor).toDouble() * i / count).roundToInt()
        }
        return result.distinct().sorted().takeIf { it.size <= 201 } ?: lines
    }
    fun accepted(dataRows: Int) = dataRows >= 20
    fun warning(rows: Int, expected: Int? = null): String? = when {
        rows < 38 -> "هشدار: فقط $rows ردیف شناسایی شد. ممکن است بخشی از جدول از دست رفته باشد."
        expected != null && rows != expected -> "تعداد ردیف‌ها با قالب معمول متفاوت است - لطفاً بازبینی کنید ($rows / $expected)"
        expected != null -> null
        rows != 40 -> "تعداد ردیف‌ها با قالب معمول متفاوت است - لطفاً بازبینی کنید ($rows ردیف)"
        else -> null
    }
}
