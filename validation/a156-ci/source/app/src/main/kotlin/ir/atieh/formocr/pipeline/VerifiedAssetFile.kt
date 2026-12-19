package ir.atieh.formocr.pipeline

import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Verify bundled model identity, not just byte count, before opening a session.
 * A same-sized stale/corrupt cache must never silently become the active model.
 * Staging is on the same filesystem; failed verification never touches the target.
 */
internal object VerifiedAssetFile {
    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }

    private fun matches(file: File, bytes: Long, sha256: String): Boolean {
        if (!file.isFile || file.length() != bytes) return false
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                hash.update(buffer, 0, n)
            }
        }
        return hex(hash.digest()) == sha256
    }

    /** Returns true only when a verified replacement was installed.
     * No non-atomic overwrite fallback: unsupported atomic moves fail closed.
     * Synchronizes concurrent in-process initializations of this asset helper.
     */
    @Synchronized
    fun ensure(target: File, bytes: Long, sha256: String, openAsset: () -> InputStream): Boolean {
        require(bytes > 0 && sha256.length == 64 && sha256.all { it in "0123456789abcdef" })
        if (matches(target, bytes, sha256)) return false
        val parent = requireNotNull(target.absoluteFile.parentFile)
        check(parent.isDirectory || parent.mkdirs()) { "Cannot create model cache directory" }
        val stage = File.createTempFile(".verified-model-", ".tmp", parent)
        try {
            val hash = MessageDigest.getInstance("SHA-256")
            var copied = 0L
            FileOutputStream(stage).use { output ->
                openAsset().use { input ->
                    val buffer = ByteArray(65536)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        check(n.toLong() <= bytes - copied) { "Bundled model exceeds expected size" }
                        copied += n
                        hash.update(buffer, 0, n)
                        output.write(buffer, 0, n)
                    }
                }
                output.fd.sync()
            }
            check(copied == bytes && hex(hash.digest()) == sha256) { "Bundled model integrity mismatch" }
            Files.move(stage.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING)
            return true
        } finally {
            stage.delete()
        }
    }
}
