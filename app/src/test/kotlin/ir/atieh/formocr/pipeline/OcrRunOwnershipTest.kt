package ir.atieh.formocr.pipeline

import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OcrRunOwnershipTest {
    @Test fun uniqueOwnersAndOldReleaseCannotReleaseNewRun() {
        val gate = OcrRunOwnership()
        val old = gate.acquire()!!
        assertNull(gate.acquire())
        gate.release(old)
        val next = gate.acquire()!!
        assertNotEquals(old.id, next.id)
        gate.release(old)
        assertTrue(gate.isCurrent(next))
        assertTrue(gate.isBusy())
    }

    @Test fun eachBatchPageGetsIdentityWithoutReleasingLease() {
        val gate = OcrRunOwnership(); val first = gate.acquire()!!
        val second = gate.advance(first)
        assertNotEquals(first.id, second.id)
        assertFalse(gate.isCurrent(first))
        gate.release(first)
        assertTrue(gate.isCurrent(second))
        assertNull(gate.acquire())
        gate.invalidate()
        try { gate.advance(second); fail("cancelled batch advanced") }
        catch (_: CancellationException) { }
    }

    @Test fun invalidationBlocksPublishingButRetainsNativeLease() {
        val gate = OcrRunOwnership(); val run = gate.acquire()!!
        assertTrue(gate.invalidate())
        assertFalse(gate.isCurrent(run))
        assertNull(gate.acquire())
        try { gate.requireCurrent(run); fail("stale run accepted") }
        catch (_: CancellationException) { }
        gate.release(run)
        assertNotNull(gate.acquire())
    }

    @Test fun cancellationPropagatesAndCannotPublishOrPersist() = runTest {
        val gate = OcrRunOwnership(); val run = gate.acquire()!!
        var published = false; var persisted = false; var cancelled = false
        val job = launch {
            try {
                awaitCancellation()
                @Suppress("UNREACHABLE_CODE")
                run { gate.requireCurrent(run); persisted = true; published = true }
            } catch (e: CancellationException) { cancelled = true; throw e }
            finally { gate.release(run) }
        }
        runCurrent()
        gate.invalidate(); job.cancelAndJoin()
        assertTrue(cancelled); assertTrue(job.isCancelled)
        assertFalse(published); assertFalse(persisted); assertFalse(gate.isBusy())
    }

    @Test fun lateNonCancellableWorkCannotCommitAfterInvalidation() = runTest {
        val gate = OcrRunOwnership(); val run = gate.acquire()!!
        val returned = CompletableDeferred<Unit>(); var committed = false
        val job = launch {
            try {
                withContext(NonCancellable) { returned.await() }
                gate.requireCurrent(run)
                committed = true
            } finally { gate.release(run) }
        }
        runCurrent(); gate.invalidate()
        assertNull(gate.acquire())
        returned.complete(Unit); job.join()
        assertTrue(job.isCancelled); assertFalse(committed)
        assertNotNull(gate.acquire())
    }
}
