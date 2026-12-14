package ir.atieh.formocr.pipeline

import kotlin.math.abs
import kotlin.math.roundToInt

/** No template row count is used to manufacture geometry. All insertions are inside measured spans. */
internal object RowRecovery {
    fun interpolate(lines: List<Int>): List<Int> {
        val ordered = lines.distinct().sorted()
        if(ordered.size < 4) return ordered
        val gaps = ordered.zipWithNext { a,b -> b-a }.filter { it >= 6 }.sorted()
        if(gaps.isEmpty()) return ordered
        val pitch = gaps[gaps.size / 2].toDouble()
        val result = mutableListOf(ordered.first())
        for((a,b) in ordered.zipWithNext()) {
            val gap = b-a
            val parts = (gap / pitch).roundToInt()
            if(gap > 1.5 * pitch && parts in 2..8 && abs(gap / parts - pitch) <= pitch * .25) {
                for(i in 1 until parts) result += a + (gap.toDouble() * i / parts).roundToInt()
            }
            result += b
        }
        return if(result.size <= 201) result else ordered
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
