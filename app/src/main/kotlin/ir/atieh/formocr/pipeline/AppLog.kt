package ir.atieh.formocr.pipeline

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A small in-memory record of what the pipeline actually did.
 *
 * The app used to fail silently: a picture that could not be decoded, a
 * language model that would not load, a grid that was not found -- each became
 * either a generic Persian sentence or, worse, nothing at all.  That is
 * unfixable from a bug report, because the person holding the phone can only
 * describe the symptom.
 *
 * Every stage therefore appends a line here, and the diagnostics screen shows
 * the whole buffer with a copy button.  It is deliberately:
 *
 *  * **memory-first** -- the in-memory ring is what the diagnostics screen
 *    shows live; a rolling copy is appended to app-private storage (see
 *    [init]) purely so a crash can be diagnosed after the process died.
 *    Nothing is written outside the app's sandbox and no network is involved,
 *    which keeps the app's no-network promise intact;
 *  * **bounded** -- the oldest entries are dropped, in memory and on disk;
 *  * **never used for control flow** -- this is a witness, not a state machine.
 *
 * [init] is called once from the Application class before anything logs.
 * Until then the sink stays null and everything behaves as before
 * (memory-only).
 */
object AppLog {

    /**
     * Entries kept.  Raised from 400 after the capture path started logging
     * properly: a single press now records the camera state, the resolution,
     * the rotation, the timings and then the whole OCR chain, so a few captures
     * plus a live-preview trace filled 400 lines before the interesting part.
     * A trace the user has to trim by hand before sending it is a trace that
     * does not get sent.
     */
    private const val CAPACITY = 1200

    /** How much of the previous run's tail is restored into the ring. */
    private const val SEED_BYTES = 24 * 1024
    private const val SEED_LINES = 300

    private val entries = ArrayDeque<String>(CAPACITY)
    private val stamp = SimpleDateFormat("HH:mm:ss", Locale.US)

    /** Rolling on-disk mirror of [entries], or null until [init] runs. */
    private var sink: java.io.File? = null

    /** Rolling disk copy of the log; bounded to the last ~192 KB. */
    fun init(dir: java.io.File) {
        synchronized(lock) {
            val f = java.io.File(dir, "diagnostics.log")
            // Seed the in-memory ring from the previous run *before* this run
            // appends anything.
            //
            // The report that started this work ended with a frozen camera
            // screen and no events at all, because the ring lived in the
            // process the user had to kill.  The disk mirror had survived --
            // it just was never read back.  Now the first thing a report shows
            // is how the previous run died, and a later marker separates the
            // two.
            if (entries.isEmpty() && f.exists() && f.length() > 0L) {
                runCatching {
                    val bytes = f.readBytes()
                    val from = maxOf(0, bytes.size - SEED_BYTES)
                    // takeLast on a *Sequence* is an error-level deprecation in
                    // this Kotlin version; the list overload is the supported one.
                    val lines = String(bytes, from, bytes.size - from, Charsets.UTF_8)
                        .lineSequence()
                        .filter { it.isNotBlank() }
                        .toList()
                    lines.subList(maxOf(0, lines.size - SEED_LINES), lines.size)
                        .forEach { entries.addLast(it.trimEnd()) }
                    entries.addLast("---- اجرای قبلی ناگهانی تمام شد (بسته‌شدن اجباری یا کرش) ----")
                }
            }
            // Keep the previous session's tail when it is small, but never
            // let the file grow without bound across sessions.
            val maxKeep = 192 * 1024L
            if (f.length() > maxKeep) {
                runCatching {
                    val bytes = f.readBytes()
                    val tail = bytes.copyOfRange(minOf(bytes.size - 1, (f.length() - maxKeep).toInt()), bytes.size)
                    f.writeBytes(tail)
                }
            }
            sink = f
        }
    }

    /** Serialize access: the pipeline runs on several dispatchers. */
    private val lock = Any()

    fun add(message: String) {
        val line = "${stamp.format(Date())}  $message"
        synchronized(lock) {
            if (entries.size >= CAPACITY) entries.removeFirst()
            entries.addLast(line)
            appendToSink(line)
        }
    }

    /**
     * Convenience for an exception.  [t]'s first frames are appended inline so
     * even the memory-only snapshot (the Copy button) names *where* it broke;
     * the full stack goes to `crash-log.txt` via [CrashLog].
     */
    fun add(prefix: String, t: Throwable) {
        val head = buildString {
            t.stackTrace.take(3).forEach { append(" at $it") }
        }
        add("$prefix: ${t.javaClass.simpleName}: ${t.message ?: "(no message)"}$head")
    }

    fun add(prefix: String, detail: String) {
        add("$prefix: $detail")
    }

    fun add(prefix: String, message: String?, t: Throwable) {
        add("$prefix: $message -- ${t.javaClass.simpleName}: ${t.message ?: "(no message)"}")
    }

    /**
     * Timing marker.
     *
     * Every capture logs where its time went, because "the button does nothing"
     * and "the button works but the phone takes nine seconds" are the same
     * complaint from the outside and completely different to fix.  Returns the
     * timestamp so a caller can bracket a region and log the delta.
     */
    fun mark(): Long = android.os.SystemClock.elapsedRealtime()

    fun since(start: Long): String = "${android.os.SystemClock.elapsedRealtime() - start}ms"

    fun snapshot(): List<String> = synchronized(lock) { entries.toList() }

    /**
     * Clears the in-memory ring **and** the on-disk mirror.
     *
     * Clearing only memory was a real bug: the ring is seeded from
     * `diagnostics.log` on the next launch, so everything the user had just
     * deleted came back after a restart — the "reports clear themselves back"
     * report.  One marker line is written afterwards so the new log starts with
     * a visible boundary instead of looking truncated.
     */
    fun clearAll() {
        synchronized(lock) {
            entries.clear()
            val f = sink
            if (f != null) runCatching { f.writeBytes(ByteArray(0)) }
        }
        add("گزارش رویدادها پاک شد")
    }

    fun clear() = synchronized(lock) { entries.clear() }

    // --------------------------------------------------------------- disk

    /**
     * Append one line to the rolling disk copy.  Caller holds [lock].
     * Failures are swallowed: diagnostics must never crash the app.
     */
    private fun appendToSink(line: String) {
        val f = sink ?: return
        try {
            if (f.length() > 256 * 1024L) {
                val bytes = f.readBytes()
                val tail = bytes.copyOfRange(minOf(bytes.size - 1, bytes.size - 192 * 1024), bytes.size)
                f.writeBytes(tail)
            }
            java.io.FileOutputStream(f, /* append = */ true).use {
                it.write((line + "\n").toByteArray(Charsets.UTF_8))
            }
        } catch (_: Throwable) {
            // Logging must never take the app down.
        }
    }
}
