package ir.atieh.formocr.pipeline

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Repair only close duplicate peaks supported by ONE persistent printed stroke.
 * Never add a boundary, infer a template or collapse two distinct printed rules. */
internal object RuledColumnEvidence {
    fun refine(bounds: IntArray, rows: IntArray, page: Gray): IntArray {
        if (bounds.size < 3 || rows.size < 5 || bounds.any { it !in 0 until page.w } ||
            rows.any { it !in 0 until page.h } ||
            bounds.toList().zipWithNext().any { (a,b) -> b <= a } ||
            rows.toList().zipWithNext().any { (a,b) -> b <= a }) return bounds
        val widths = bounds.toList().zipWithNext { a,b -> b-a }.sorted()
        val limit = min(max(3, page.w / 100), (widths[widths.size/2] * .15).roundToInt())
        val result = mutableListOf<Int>()
        var i = 0
        while (i < bounds.size) {
            var end = i
            while (end + 1 < bounds.size && bounds[end+1]-bounds[i] <= limit) end++
            // Never move the outer frame or edit an unambiguous boundary.
            if (end == i || i == 0 || end == bounds.lastIndex) {
                result.addAll(bounds.slice(i..end)); i=end+1; continue
            }
            val candidates = (bounds[i]-2..bounds[end]+2).filter { it in 1 until page.w-1 }
                .map { it to support(it, rows, page) }
            val peak = candidates.maxOfOrNull { it.second } ?: 0.0
            val strong = candidates.filter { it.second >= max(.65, peak-.04) }.map { it.first }
            // Two separated maxima represent two rules or ambiguity, not a duplicate.
            if (peak >= .7 && strong.isNotEmpty() && strong.last()-strong.first() <= max(3, limit/3)) {
                result += strong[strong.size/2]
            } else result.addAll(bounds.slice(i..end))
            i=end+1
        }
        return result.toIntArray()
    }

    private fun support(x: Int, rows: IntArray, page: Gray): Double {
        val top=rows.first(); val bottom=rows.last(); val middle=(top+bottom)/2.0
        var best=0.0
        for (slope in listOf(-.006,-.003,0.0,.003,.006)) {
            val hits=IntArray(4); val counts=IntArray(4)
            for (r in 0 until rows.lastIndex) {
                val margin=max(3,(rows[r+1]-rows[r])/6)
                for (y in rows[r]+margin until rows[r+1]-margin step 3) {
                    val xx=x+((y-middle)*slope).roundToInt()
                    if (xx !in 1 until page.w-1) continue
                    val band=min(3,(y-top)*4/max(1,bottom-top))
                    counts[band]++
                    if ((xx-1..xx+1).any { page[it,y] < 160 }) hits[band]++
                }
            }
            if (counts.all { it >= 2 }) {
                val weakest=counts.indices.minOf { hits[it].toDouble()/counts[it] }
                best=max(best,weakest)
            }
        }
        return best
    }
}
