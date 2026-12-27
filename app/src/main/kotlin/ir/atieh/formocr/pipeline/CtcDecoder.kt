package ir.atieh.formocr.pipeline

import kotlin.math.exp
import kotlin.math.ln

/**
 * CTC decoding for the digit model. Numeric cells use prefix beam search;
 * single-character date reads retain the established greedy path.
 */
internal object CtcDecoder {

    data class Decoded(
        val text: String,
        val confidence: Float,
        val perCharConfidence: FloatArray
    )

    private data class Beam(val blank: Double, val nonBlank: Double) {
        val score: Double get() = logAdd(blank, nonBlank)
    }

    fun prefixBeam(
        frames: Array<FloatArray>,
        beamWidth: Int = DEFAULT_BEAM_WIDTH
    ): Decoded? {
        require(beamWidth > 0) { "beam width must be positive" }
        if (frames.isEmpty() || frames.any { it.size != DigitRecognizer.N_CLASSES }) return null

        val logProbabilities = frames.map(::logSoftmax)
        var beams = mapOf(emptyList<Int>() to Beam(blank = 0.0, nonBlank = NEGATIVE_INFINITY))

        for (frame in logProbabilities) {
            val next = HashMap<List<Int>, Beam>()

            fun add(prefix: List<Int>, blank: Double? = null, nonBlank: Double? = null) {
                val old = next[prefix] ?: Beam(NEGATIVE_INFINITY, NEGATIVE_INFINITY)
                next[prefix] = Beam(
                    blank = if (blank == null) old.blank else logAdd(old.blank, blank),
                    nonBlank = if (nonBlank == null) old.nonBlank else logAdd(old.nonBlank, nonBlank)
                )
            }

            for ((prefix, beam) in beams) {
                val total = beam.score
                add(prefix, blank = total + frame[0])
                for (symbol in 1 until DigitRecognizer.N_CLASSES) {
                    if (prefix.lastOrNull() == symbol) {
                        add(prefix, nonBlank = beam.nonBlank + frame[symbol])
                        add(prefix + symbol, nonBlank = beam.blank + frame[symbol])
                    } else {
                        add(prefix + symbol, nonBlank = total + frame[symbol])
                    }
                }
            }

            beams = next.entries
                .sortedByDescending { it.value.score }
                .take(beamWidth)
                .associate { it.key to it.value }
        }

        val best = beams.maxByOrNull { it.value.score }?.key ?: return null
        if (best.isEmpty()) return null
        val confidences = alignedConfidences(best, logProbabilities) ?: return null
        val text = buildString(best.size) {
            for (symbol in best) append(('۰'.code + symbol - 1).toChar())
        }
        return Decoded(text, confidences.average().toFloat(), confidences)
    }

    private fun alignedConfidences(
        symbols: List<Int>,
        logProbabilities: List<DoubleArray>
    ): FloatArray? {
        val states = IntArray(symbols.size * 2 + 1)
        for (i in symbols.indices) states[i * 2 + 1] = symbols[i]
        if (logProbabilities.size < symbols.size) return null

        val back = Array(logProbabilities.size) { IntArray(states.size) { -1 } }
        var previous = DoubleArray(states.size) { NEGATIVE_INFINITY }
        previous[0] = logProbabilities[0][0]
        if (states.size > 1) previous[1] = logProbabilities[0][states[1]]

        for (time in 1 until logProbabilities.size) {
            val current = DoubleArray(states.size) { NEGATIVE_INFINITY }
            for (state in states.indices) {
                var bestScore = previous[state]
                var bestFrom = state
                if (state > 0 && previous[state - 1] > bestScore) {
                    bestScore = previous[state - 1]
                    bestFrom = state - 1
                }
                if (state > 1 && states[state] != 0 && states[state] != states[state - 2] &&
                    previous[state - 2] > bestScore
                ) {
                    bestScore = previous[state - 2]
                    bestFrom = state - 2
                }
                if (bestScore != NEGATIVE_INFINITY) {
                    current[state] = bestScore + logProbabilities[time][states[state]]
                    back[time][state] = bestFrom
                }
            }
            previous = current
        }

        var state = states.lastIndex
        if (state > 0 && previous[state - 1] > previous[state]) state--
        if (previous[state] == NEGATIVE_INFINITY) return null

        val path = IntArray(logProbabilities.size)
        path[path.lastIndex] = state
        for (time in path.lastIndex downTo 1) {
            state = back[time][state]
            if (state < 0) return null
            path[time - 1] = state
        }

        val confidences = FloatArray(symbols.size)
        val found = BooleanArray(symbols.size)
        for (time in path.indices) {
            val symbolState = path[time]
            if (symbolState % 2 == 1) {
                val digit = symbolState / 2
                val probability = exp(logProbabilities[time][states[symbolState]]).toFloat()
                if (!found[digit] || probability > confidences[digit]) {
                    confidences[digit] = probability
                    found[digit] = true
                }
            }
        }
        if (found.any { !it }) return null
        return confidences
    }

    private fun logSoftmax(values: FloatArray): DoubleArray {
        val max = values.maxOrNull()!!.toDouble()
        var sum = 0.0
        for (value in values) sum += exp(value - max)
        val normalizer = max + ln(sum)
        return DoubleArray(values.size) { values[it] - normalizer }
    }

    private fun logAdd(a: Double, b: Double): Double {
        if (a == NEGATIVE_INFINITY) return b
        if (b == NEGATIVE_INFINITY) return a
        val max = maxOf(a, b)
        return max + ln(exp(a - max) + exp(b - max))
    }

    const val DEFAULT_BEAM_WIDTH = 10
    private const val NEGATIVE_INFINITY = Double.NEGATIVE_INFINITY
}
