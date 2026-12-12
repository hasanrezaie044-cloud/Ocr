package ir.atieh.formocr.pipeline

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Names the frame that froze the interface.
 *
 * The 1.5.3 report ends like this: the camera screen is open, the preview keeps
 * drawing, the shutter does nothing, and the only way out is to kill the
 * process.  Nothing was recorded, for a structural reason — a blocked main
 * thread cannot write its own obituary.  A crash handler does not help (nothing
 * threw) and an OutOfMemoryError does not match (37 MB of a 512 MB heap).
 *
 * A *second* thread can still see the first one.  This guard posts a heartbeat
 * to the main looper every 400 ms; when a beat is overdue by [STALL_MS] the main
 * thread is not merely busy, it is blocked, and the watchdog writes the stack of
 * every thread into `anr-log.txt` — the main thread first, because that is the
 * answer.  The next copied diagnostics report then contains the exact frame that
 * froze the app, which is the one thing nine rounds of guessing could not supply.
 *
 * Rules it lives by:
 *
 *  * it only runs while an activity is visible ([setForeground]) — a backgrounded
 *    process is *supposed* to have a quiet main thread, and reporting that would
 *    bury the real stall under noise;
 *  * it never blocks the main thread, never throws, and never writes more than
 *    [MAX_BYTES]; a diagnostic that can itself hang is worse than none;
 *  * it reports at most once per [QUIET_MS] so one long freeze does not fill the
 *    file with the same stack.
 */
object MainThreadGuard {

    private const val FILE = "anr-log.txt"
    private const val MAX_BYTES = 192 * 1024L
    private const val KEEP_BYTES = 128 * 1024L

    /** How often the main thread is expected to prove it is alive. */
    private const val BEAT_MS = 400L

    /** Silence this long means blocked, not busy: a frame taking 2.5 s is a bug. */
    private const val STALL_MS = 2_500L

    /** Never write the same freeze more than once in this window. */
    private const val QUIET_MS = 20_000L

    private val stamp = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val full = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    @Volatile
    private var dir: File? = null

    @Volatile
    private var beat = 0L

    @Volatile
    private var running = false

    @Volatile
    private var foreground = false

    private val handler: Handler by lazy { Handler(Looper.getMainLooper()) }

    private val heartbeat = object : Runnable {
        override fun run() {
            beat = SystemClock.elapsedRealtime()
            handler.postDelayed(this, BEAT_MS)
        }
    }

    /** Call once from the Application; [dir] is app-private storage. */
    fun start(dir: File) {
        if (running) return
        this.dir = dir
        running = true
        beat = SystemClock.elapsedRealtime()
        handler.post(heartbeat)
        Thread({
            var lastReport = 0L
            while (running) {
                val slept = try {
                    Thread.sleep(250)
                    true
                } catch (_: InterruptedException) {
                    false
                } catch (_: Throwable) {
                    true
                }
                if (!slept) break
                try {
                    val last = beat
                    val now = SystemClock.elapsedRealtime()
                    if (!foreground) {
                        // Not our business while nothing is on screen; also
                        // keeps the beat from looking overdue after a resume.
                        lastReport = 0L
                        continue
                    }
                    if (now - last >= STALL_MS && now - lastReport >= QUIET_MS) {
                        lastReport = now
                        record(now - last)
                    }
                } catch (_: Throwable) {
                    // A watchdog that dies on its own failure is useless.
                }
            }
        }, "main-thread-guard").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY
        }.start()
    }

    /** Visible activity or not — see the class comment. */
    fun setForeground(value: Boolean) {
        foreground = value
        if (value) beat = SystemClock.elapsedRealtime()
    }

    // ------------------------------------------------------------- writing

    private fun record(stalledMs: Long) {
        val d = dir ?: return
        val text = runCatching { dump(stalledMs) }.getOrElse { return }
        val f = File(d, FILE)
        runCatching {
            if (f.length() > MAX_BYTES) {
                val bytes = f.readBytes()
                f.writeBytes(bytes.copyOfRange(maxOf(0, bytes.size - KEEP_BYTES.toInt()), bytes.size))
            }
            java.io.FileOutputStream(f, true).use { it.write(text.toByteArray(Charsets.UTF_8)) }
        }
        // One line in the rolling log so the freeze is visible even when the
        // person only copies the «گزارش رویدادها» section.
        AppLog.add(
            "رابط کاربری ${stalledMs / 1000}.${(stalledMs % 1000) / 100}s پاسخ نداد؛ " +
                "پشتهٔ همهٔ رشته‌ها در anr-log.txt"
        )
    }

    private fun dump(stalledMs: Long): String {
        val sb = StringBuilder()
        sb.append("==== ").append(full.format(Date()))
            .append("  رابط کاربری ").append(stalledMs).append("ms پاسخ نداد ====\n")
        val traces = Thread.getAllStackTraces()
        val main = traces.entries.firstOrNull { it.key.name == "main" }
        sb.append("--- main ---\n")
        if (main == null) {
            sb.append("(رشتهٔ main پیدا نشد)\n")
        } else {
            sb.append(main.key.state).append(' ').append(main.key.priority).append('\n')
            main.value.forEach { frame -> sb.append("    at ").append(frame).append('\n') }
        }
        sb.append("--- دیگر رشته‌ها (سه فریم اول) ---\n")
        traces.entries
            .filter { it.key.name != "main" && it.key.name != "main-thread-guard" }
            .sortedBy { it.key.name }
            .forEach { (t, frames) ->
                sb.append(t.name).append(" [").append(t.state).append("] ")
                sb.append(frames.take(3).joinToString(" < "))
                sb.append('\n')
            }
        sb.append("==== پایان ====\n\n")
        return sb.toString()
    }

    // -------------------------------------------------------- diagnostics UI

    /** Tail of the stall log, for the copyable diagnostics report. */
    /** Deletes the stall trail; the diagnostics screen offers this with a confirm. */
    fun clear() {
        runCatching { dir?.let { java.io.File(it, FILE).delete() } }
    }

    fun recent(maxBytes: Int = 12 * 1024): String = runCatching {
        val d = dir ?: return "(نگهبان رابط کاربری شروع نشده است)"
        val f = File(d, FILE)
        if (!f.exists() || f.length() == 0L) return "(هیچ قفل‌شدنی ثبت نشده)"
        val bytes = f.readBytes()
        if (bytes.size <= maxBytes) return String(bytes, Charsets.UTF_8)
        var start = bytes.size - maxBytes
        while (start < bytes.size && bytes[start] != '\n'.code.toByte()) start++
        String(bytes, start, bytes.size - start, Charsets.UTF_8)
    }.getOrElse { "(خواندن anr-log ناموفق: ${it.message})" }
}
