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
 *  * **in memory only** -- nothing is written to disk and nothing leaves the
 *    device, which keeps the app's no-network promise intact;
 *  * **bounded** -- the oldest entries are dropped, so a long session cannot
 *    grow without limit;
 *  * **never used for control flow** -- this is a witness, not a state machine.
 */
object AppLog {

    private const val CAPACITY = 400

    private val entries = ArrayDeque<String>(CAPACITY)
    private val stamp = SimpleDateFormat("HH:mm:ss", Locale.US)

    /** Serialize access: the pipeline runs on several dispatchers. */
    private val lock = Any()

    fun add(message: String) {
        val line = "${stamp.format(Date())}  $message"
        synchronized(lock) {
            if (entries.size >= CAPACITY) entries.removeFirst()
            entries.addLast(line)
        }
    }

    /** Convenience for an exception: type and message, never a bare stack dump. */
    fun add(prefix: String, t: Throwable) {
        add("$prefix: ${t.javaClass.simpleName}: ${t.message ?: "(no message)"}")
    }

    fun add(prefix: String, detail: String) {
        add("$prefix: $detail")
    }

    fun add(prefix: String, message: String?, t: Throwable) {
        add("$prefix: $message -- ${t.javaClass.simpleName}: ${t.message ?: "(no message)"}")
    }

    fun snapshot(): List<String> = synchronized(lock) { entries.toList() }

    fun clear() = synchronized(lock) { entries.clear() }
}
