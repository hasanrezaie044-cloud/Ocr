package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Base64

/** Shared executable contract with tools/training/test_android_preparation.py. */
class AndroidPreparationParityTest {
    @Test fun exportedTensorsMatchVersionedPythonContract() {
        val resource = javaClass.getResourceAsStream("/android_preparation_cases.tsv")!!
        resource.bufferedReader().useLines { lines ->
            lines.forEach { line ->
                val p = line.split('\t')
                val cell = Gray(p[1].toInt(), p[2].toInt(), Base64.getDecoder().decode(p[3]))
                val before = cell.data.copyOf()
                val tensor = CellPreparer.toModelInput(cell)
                val hash = if (tensor == null) "null" else {
                    val bytes = ByteBuffer.allocate(tensor.size * 4).also { b -> tensor.forEach { b.putFloat(it) } }.array()
                    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
                }
                assertEquals(p[0], p[4], hash)
                assertEquals(p[0], before.toList(), cell.data.toList())
            }
        }
    }
}
