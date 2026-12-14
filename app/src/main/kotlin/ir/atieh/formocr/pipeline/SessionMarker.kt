package ir.atieh.formocr.pipeline

import java.io.File

/** Detects unclean foreground exits, including native crashes, OOM and OS kills.
 * Background process termination is normal and must not be labelled a crash. */
internal class SessionMarker(private val file: File) {
    fun begin(): Boolean {
        val interrupted = file.exists()
        file.parentFile?.mkdirs()
        file.writeText("active")
        return interrupted
    }
    fun end() { file.delete() }
}
