package ir.atieh.formocr.research

import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs

fun main(args: Array<String>) {
    val directory = File(args.single())
    val bytes = File(directory, "research-model.d23s").readBytes()
    val model = BinaryDateSvm.read(ByteArrayInputStream(bytes))
    var count = 0
    var worst = 0.0
    File(directory, "parity-vectors.tsv").forEachLine { line ->
        val fields = line.split('\t')
        val expected = fields[1].toDouble()
        val prediction = model.predict(fields[2].split(',').map { it.toFloat() }.toFloatArray())
        val error = abs(prediction.margin - expected)
        worst = maxOf(worst, error)
        check(error < 1e-10) { "${fields[0]}: margin error $error" }
        check(prediction.digit == if (expected > 0.0) '3' else '2')
        check(prediction.accepted(0.15) == (abs(expected) >= 0.15))
        count++
    }
    var rejects = 0
    fun reject(block: () -> Unit) {
        var failed = false
        try { block() } catch (e: IllegalArgumentException) { failed = true }
        catch (e: java.io.EOFException) { failed = true }
        check(failed) { "Malformed model/features unexpectedly accepted" }
        rejects++
    }
    reject { BinaryDateSvm.read(ByteArrayInputStream(bytes.copyOf(12))) }
    reject { BinaryDateSvm.read(ByteArrayInputStream(bytes + byteArrayOf(0))) }
    for ((offset, value) in listOf(0 to 0, 4 to 2, 8 to 513, 12 to 325)) {
        val corrupt = bytes.copyOf()
        ByteBuffer.wrap(corrupt).putInt(offset, value)
        reject { BinaryDateSvm.read(ByteArrayInputStream(corrupt)) }
    }
    val corrupt = bytes.copyOf()
    ByteBuffer.wrap(corrupt).putDouble(16, Double.NaN)
    reject { BinaryDateSvm.read(ByteArrayInputStream(corrupt)) }
    reject { model.predict(FloatArray(323)) }
    reject { model.predict(FloatArray(324) { Float.NaN }) }
    reject { model.predict(FloatArray(324)).accepted(0.0) }
    check(count > 0)
    println("PASS $count Kotlin/Python feature-inference cases; maximum margin error=$worst")
    println("PASS $rejects malformed-input/policy cases; NOT image parity or Android execution")
}
