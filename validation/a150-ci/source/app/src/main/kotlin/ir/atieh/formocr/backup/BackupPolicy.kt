package ir.atieh.formocr.backup

import java.io.File
import java.security.MessageDigest

/** Shared by writer and restore validator; archive paths are never trusted. */
internal object BackupPolicy {
    private val sensitive = Regex("(?i)(secret|token|password|credential|api[_-]?key|authorization|keystore)")
    fun safeKey(key: String) = !sensitive.containsMatchIn(key) && key !in setOf("tree_uri", "tree_uri_variant_v1", "last_daily", "last_daily_variant_v1")
    fun include(path: String): Boolean = path.split('/').none {
        sensitive.containsMatchIn(it) || it in setOf("cache", "code_cache", "backups", "backup_exports", "backup_state", "FormOCR_Backup")
    }
    fun target(root: File, path: String): File {
        require(path.isNotBlank() && !path.startsWith('/') && '\\' !in path &&
            path.split('/').none { it == ".." || it.isEmpty() }) { "Unsafe ZIP path" }
        val file = File(root, path).canonicalFile
        require(file.path.startsWith(root.canonicalPath + File.separator)) { "ZIP path escapes destination" }
        return file
    }
    fun hash(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    fun redact(text: String): String = text
        .replace(Regex("(?i)Bearer\\s+[^\\s\"']+"), "Bearer [REDACTED]")
        .replace(Regex("(?:gh[pousr]_[A-Za-z0-9_]+|github_pat_[A-Za-z0-9_]+)"), "[REDACTED]")
}
