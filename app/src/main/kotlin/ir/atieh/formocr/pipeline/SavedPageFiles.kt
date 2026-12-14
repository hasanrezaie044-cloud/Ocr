package ir.atieh.formocr.pipeline

import java.io.File

/** Permanent pages first; legacy relative paths are supported, never outside filesDir. */
internal object SavedPageFiles {
    fun resolve(root: File, path: String): File? {
        if (path.isBlank()) return null
        val base = root.canonicalFile
        val candidates = listOf(File(File(base, "pages"), path), File(base, path), File(path))
        return candidates.map { it.canonicalFile }.firstOrNull {
            it.path.startsWith(base.path + File.separator) && it.isFile && it.canRead() && it.length() > 0L
        }
    }
}
