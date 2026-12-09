package ir.atieh.formocr.pipeline

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Crash evidence that survives the process dying.
 *
 * [AppLog] is memory-only on purpose — until now.  That one decision made
 * every crash report from the field start at "the engines load, then nothing":
 * the exception that killed the process was never written anywhere, because
 * the buffer holding it died with the process.
 *
 * This object closes that gap without weakening the privacy promise (nothing
 * leaves the app's private storage and no network is involved):
 *
 *  * [install] swaps in a default uncaught-exception handler which appends the
 *    full stack trace to `crash-log.txt` and writes a one-line summary to
 *    `last-crash.txt`, then delegates to the previous handler — the process
 *    still dies, the crash still reaches logcat, and nothing is swallowed;
 *  * [record] does the same for *caught* failures the pipeline deliberately
 *    survives (a processing exception that becomes an error banner) — the user
 *    sees the banner, the stack lands in the file, and the next copied report
 *    names the exact frame;
 *  * [recent] and [lastCrashSummary] are what the diagnostics screen reads.
 *
 * All files live in `filesDir` (app-private, cleared on uninstall).  Both are
 * bounded so a looping failure cannot fill the disk.
 */
object CrashLog {

    /** Full crash/exception stacks, rolling. */
    private const val FILE = "crash-log.txt"

    /** One-line summary of the newest crash, or absent when clean. */
    private const val LAST = "last-crash.txt"

    /** Rolling diagnostics the app appends a line at a time. */
    private const val DIAG = "diagnostics.log"

    private const val MAX_BYTES = 256 * 1024L
    private const val KEEP_BYTES = 192 * 1024L

    private val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
    private val lock = Any()
    private var filesDir: File? = null

    /** True once [install] has wired the process-wide handler. */
    @Volatile
    var installed: Boolean = false
        private set

    // ------------------------------------------------------------- plumbing

    fun install(context: Context) {
        if (installed) return
        val dir = context.filesDir.also { filesDir = it }
        AppLog.init(dir)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, t ->
            runCatching { recordInternal("FATAL روی ${thread.name}", t) }
            // Never mask the crash: reproduce the previous handler's job.
            runCatching { previous?.uncaughtException(thread, t) }
                .onFailure { android.util.Log.w("Formocr", "uncaught handler chain failed", t) }
        }
        // A marker in the rolling log means a copied report shows where this
        // session begins — otherwise two sessions stitched into one copy look
        // like one endless session.
        AppLog.add("---- شروع نشست ${stamp.format(Date())} ----")
        lastCrashSummary()?.let { crashed ->
            AppLog.add("آخرین خروج غیرعادی مربوط به نشست قبلی بود: $crashed")
        }
        installed = true
    }

    /** Record a *caught* failure with its stack. Safe to call anywhere. */
    fun record(tag: String, t: Throwable) {
        runCatching { recordInternal(tag, t) }
    }

    private fun recordInternal(tag: String, t: Throwable) {
        synchronized(lock) {
            val dir = filesDir ?: return
            val sw = java.io.StringWriter()
            t.printStackTrace(java.io.PrintWriter(sw))
            val header = "${stamp.format(Date())}  $tag: ${t.javaClass.name}: ${t.message ?: "(no message)"}\n"
            appendBounded(File(dir, FILE), header + sw.toString())
            val top = t.stackTrace.firstOrNull()?.toString() ?: "(بدون فریم)"
            val oneLine = "${stamp.format(Date())} — ${t.javaClass.simpleName}: ${t.message ?: ""} @ $top"
            File(dir, LAST).writeText(oneLine)
            // A short trail in the rolling log; the full stack is in FILE.
            AppLog.add("$tag: ${t.javaClass.simpleName}: ${t.message ?: "(no message)"} — پشته در crash-log.txt")
        }
    }

    // ------------------------------------------------------- diagnostics UI

    /** One-line description of the latest crash, or null when the last exit was clean. */
    fun lastCrashSummary(): String? = runCatching {
        val dir = filesDir ?: return null
        val f = File(dir, LAST)
        if (f.exists() && f.length() > 0) f.readText().trim() else null
    }.getOrNull()

    /** Tail of the rolling crash/exception log (most recent last). */
    fun recent(maxBytes: Int = 24 * 1024): String = runCatching {
        val dir = filesDir ?: return ""
        val f = File(dir, FILE)
        if (!f.exists()) return "(هیچ خرابی‌ای ثبت نشده)"
        val len = f.length()
        if (len <= maxBytes) f.readText()
        else {
            java.io.RandomAccessFile(f, "r").use { raf ->
                raf.seek(len - maxBytes)
                // Skip to the next newline so the copy starts at a line edge.
                var b = raf.read()
                while (b != -1 && b != '\n'.code) b = raf.read()
                raf.readBytes().toString(Charsets.UTF_8)
            }
        }
    }.getOrElse { "(خواندن crash-log ناموفق: ${it.message})" }

    /** Clear recorded crashes (keeps the rolling diagnostics). */
    fun clear() {
        synchronized(lock) {
            val dir = filesDir ?: return
            File(dir, FILE).delete()
            File(dir, LAST).delete()
        }
        AppLog.add("گزارش خرابی ثبت‌شده پاک شد")
    }

    // ---------------------------------------------------------------- files

    /**
     * Append [text] to [file], keeping the result under [MAX_BYTES] by dropping
     * the oldest half when it overflows.  Called with the lock held.
     */
    private fun appendBounded(file: File, text: String) {
        try {
            if (file.length() + text.length > MAX_BYTES) {
                val dropTo = file.length() - KEEP_BYTES
                if (dropTo > 0) {
                    val bytes = file.readBytes()
                    val tail = bytes.copyOfRange(minOf(bytes.size - 1, dropTo.toInt()), bytes.size)
                    file.writeBytes(tail)
                } else {
                    file.writeBytes(ByteArray(0))
                }
            }
            FileOutputStream(file, /* append = */ true).use { it.write(text.toByteArray(Charsets.UTF_8)) }
        } catch (_: Throwable) {
            // Logging must never take the app down; the crash handler in
            // particular runs inside a dying process.
        }
    }
}
