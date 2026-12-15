package ir.atieh.formocr.pipeline

import kotlin.math.*

/** Recognition-only repair of duplicate projection peaks; no missing rule is invented. */
internal object PrintedRuleEvidence {
    fun fullFormWindow(bounds: IntArray, pageWidth: Int): IntArray? {
        if (bounds.size !in 12..21 || pageWidth < 200 ||
            bounds.any { it !in 0 until pageWidth } ||
            bounds.toList().zipWithNext().any { (a,b) -> b <= a }) return null
        val merged = mutableListOf<MutableList<Int>>()
        val gap = max(4,pageWidth/90)
        for (x in bounds) {
            if (merged.isNotEmpty() && x-merged.last().first() <= gap) merged.last().add(x)
            else merged.add(mutableListOf(x))
        }
        val measured = merged.map { it[it.size/2] }
        if (measured.size !in 12..14) return null
        val matches = mutableListOf<IntArray>()
        for (start in 0..measured.size-12) {
            val window = measured.subList(start,start+12)
            val span = window.last()-window.first()
            if (span < pageWidth*.60) continue
            val ratios = (0..10).map { i ->
                (window[i+1]-window[i]).toDouble()/span*FormTemplate.TOTAL_UNITS/FormTemplate.COLUMN_UNITS[i]
            }
            // Independent of row pitch. Conservative semantic-width validation.
            if (ratios.all { it in .82..1.18 } && ratios.map { (it-1)*(it-1) }.average() < .0064) {
                matches.add(window.toIntArray())
            }
        }
        return matches.singleOrNull()
    }

    fun hasDuplicateSlivers(bounds: IntArray, pageWidth: Int): Boolean =
        bounds.toList().zipWithNext().count { (a,b) -> b-a <= max(4,pageWidth/90) } >= 2
}
