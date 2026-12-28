package ir.atieh.formocr.research

import java.io.DataInputStream
import java.io.InputStream
import kotlin.math.abs
import kotlin.math.exp

/** Research-only closed-set 2/3 classifier. No Android pipeline integration.
 * Margins are uncalibrated; a decision is not proof that the input is a 2 or 3.
 * Feature extraction must match the documented OpenCV HOG preprocessing.
 */
class BinaryDateSvm private constructor(
    private val vectors: Array<DoubleArray>,
    private val coefficients: DoubleArray,
    private val gamma: Double,
    private val bias: Double
) {
    data class Prediction(val digit: Char, val margin: Double) {
        fun accepted(minAbsMargin: Double): Boolean {
            require(minAbsMargin.isFinite() && minAbsMargin > 0.0)
            return abs(margin) >= minAbsMargin
        }
    }

    fun predict(features: FloatArray): Prediction {
        require(features.size == FEATURES) { "Expected $FEATURES HOG features" }
        require(features.all { it.isFinite() }) { "Nonfinite HOG feature" }
        var margin = bias
        for (i in vectors.indices) {
            var distance = 0.0
            for (j in features.indices) {
                val delta = vectors[i][j] - features[j].toDouble()
                distance += delta * delta
            }
            margin += coefficients[i] * exp(-gamma * distance)
        }
        check(margin.isFinite())
        return Prediction(if (margin > 0.0) '3' else '2', margin)
    }

    companion object {
        const val FEATURES = 324
        /** Big-endian, versioned numeric format; no executable serialization.
         * Does not close the caller-owned stream. Rejects trailing/truncated data.
         */
        fun read(input: InputStream): BinaryDateSvm {
            val data = DataInputStream(input)
            require(data.readInt() == 0x44323353) { "Bad D23S model magic" }
            require(data.readInt() == 1) { "Unsupported D23S version" }
            val count = data.readInt()
            require(count in 1..512) { "Invalid support-vector count" }
            require(data.readInt() == FEATURES) { "Unsupported HOG dimension" }
            val gamma = data.readDouble()
            val bias = data.readDouble()
            require(gamma.isFinite() && gamma > 0.0 && bias.isFinite())
            val coefficients = DoubleArray(count) { data.readDouble() }
            val vectors = Array(count) { DoubleArray(FEATURES) { data.readDouble() } }
            require(coefficients.all { it.isFinite() })
            require(vectors.all { row -> row.all { it.isFinite() } })
            require(data.read() == -1) { "Trailing model bytes" }
            return BinaryDateSvm(vectors, coefficients, gamma, bias)
        }
    }
}
