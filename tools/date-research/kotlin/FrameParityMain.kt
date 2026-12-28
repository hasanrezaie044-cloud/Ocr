package ir.atieh.formocr.research

import java.util.Base64

/** Test-only bidirectional bridge: native resize remains in Python/OpenCV. */
fun main() {
    val input = System.`in`.bufferedReader()
    val encoder = Base64.getEncoder()
    val decoder = Base64.getDecoder()
    while (true) {
        val line = input.readLine() ?: break
        val fields = line.split('\t')
        require(fields[0] == "IMAGE")
        val frame = BinaryGlyphFrame.prepare(fields[1].toInt(), fields[2].toInt(), decoder.decode(fields[3])) { pixels, w, h, rw, rh ->
            println("RESIZE\t$w\t$h\t$rw\t$rh\t${encoder.encodeToString(pixels)}")
            System.out.flush()
            decoder.decode(input.readLine() ?: error("resize bridge closed"))
        }
        println("FRAME\t${frame?.let { encoder.encodeToString(it) } ?: "NULL"}")
        System.out.flush()
    }
}
