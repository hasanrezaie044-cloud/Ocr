package ir.atieh.formocr.pipeline

import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class VerifiedAssetFileTest {
    private val bytes = byteArrayOf(1, 2, 3, 4)
    private fun hash(a: ByteArray) = MessageDigest.getInstance("SHA-256").digest(a)
        .joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun fixture(block: (File) -> Unit) {
        val root = Files.createTempDirectory("model-integrity-test").toFile()
        try { block(File(root, "model.onnx")) } finally { root.deleteRecursively() }
    }
    @Test fun sameSizeDifferentHashIsRepaired() = fixture { file ->
        file.writeBytes(byteArrayOf(9, 9, 9, 9))
        assertTrue(VerifiedAssetFile.ensure(file, 4, hash(bytes)) { ByteArrayInputStream(bytes) })
        assertArrayEquals(bytes, file.readBytes())
    }
    @Test fun healthyCacheDoesNotReopenSource() = fixture { file ->
        file.writeBytes(bytes)
        assertFalse(VerifiedAssetFile.ensure(file, 4, hash(bytes)) { error("unexpected source read") })
    }
    @Test fun invalidSourceDoesNotOverwriteTargetAndLeavesNoStage() = fixture { file ->
        val original = byteArrayOf(8, 8, 8, 8)
        for (bad in listOf(byteArrayOf(9, 9, 9, 9), byteArrayOf(1, 2), byteArrayOf(1, 2, 3, 4, 5))) {
            file.writeBytes(original)
            var refused = false
            try { VerifiedAssetFile.ensure(file, 4, hash(bytes)) { ByteArrayInputStream(bad) } }
            catch (e: IllegalStateException) { refused = true }
            assertTrue(refused)
            assertArrayEquals(original, file.readBytes())
            assertTrue(file.parentFile!!.listFiles()!!.none { it.name.startsWith(".verified-model-") })
        }
    }
    @Test fun absentAndTruncatedCacheAreInstalled() = fixture { file ->
        assertTrue(VerifiedAssetFile.ensure(file, 4, hash(bytes)) { ByteArrayInputStream(bytes) })
        file.writeBytes(byteArrayOf(1))
        assertTrue(VerifiedAssetFile.ensure(file, 4, hash(bytes)) { ByteArrayInputStream(bytes) })
        assertArrayEquals(bytes, file.readBytes())
    }
}
