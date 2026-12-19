package ir.atieh.formocr.pipeline

import kotlinx.coroutines.CancellationException

/** Cancellation invalidates publication immediately but keeps the native-session lease
 * until the old job unwinds. A token can only release its own lease. */
class OcrRunOwnership {
    data class Run internal constructor(val id: Long)
    private var sequence = 0L
    private var owner: Run? = null
    private var cancelled = false

    @Synchronized fun acquire(): Run? {
        if (owner != null) return null
        return Run(++sequence).also { owner = it; cancelled = false }
    }
    /** Next page in an owned batch gets a new identity without opening the lease. */
    @Synchronized fun advance(run: Run): Run {
        requireCurrent(run)
        return Run(++sequence).also { owner = it }
    }
    @Synchronized fun isCurrent(run: Run): Boolean = owner == run && !cancelled
    @Synchronized fun requireCurrent(run: Run) {
        if (!isCurrent(run)) throw CancellationException("Obsolete OCR run ${run.id}")
    }
    @Synchronized fun invalidate(): Boolean {
        val present = owner != null
        cancelled = true
        return present
    }
    @Synchronized fun release(run: Run) {
        if (owner == run) { owner = null; cancelled = false }
    }
    @Synchronized fun isBusy(): Boolean = owner != null
}
