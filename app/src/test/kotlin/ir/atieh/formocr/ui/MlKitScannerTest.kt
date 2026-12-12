package ir.atieh.formocr.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * «مشکلی پیش آمد» is four different faults and one normal ending.
 *
 * The scanner screen used to reduce the launch result to `RESULT_OK`, which turned
 * every one of these into the same silence. These tests pin the mapping from what
 * the exception actually says to what the user is told, and — just as important —
 * pin that an unknown fault stays *unknown* instead of being dressed up as a
 * diagnosis.
 *
 * They use plain exceptions on purpose: no Play Services object is needed to
 * produce an exception whose message contains the status name, which is exactly
 * how the real one arrives.
 */
class MlKitScannerTest {

    private class Boom(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

    @Test
    fun `a missing Play Services is not a user cancel`() {
        val failure = classifyScannerFailure(Boom("com.google.android.gms.common.api.ApiException: 1: SERVICE_MISSING"))
        assertEquals(FailureKind.PLAY_SERVICES_MISSING, failure.kind)
        assertTrue(failure.messageFa().contains("Google Play"))
    }

    @Test
    fun `an outdated Play Services asks for an update`() {
        val failure = classifyScannerFailure(Boom("2: SERVICE_VERSION_UPDATE_REQUIRED"))
        assertEquals(FailureKind.PLAY_SERVICES_OUTDATED, failure.kind)
    }

    @Test
    fun `a disabled Play Services is distinguished from a missing one`() {
        val failure = classifyScannerFailure(Boom("3: SERVICE_DISABLED"))
        assertEquals(FailureKind.PLAY_SERVICES_DISABLED, failure.kind)
    }

    @Test
    fun `a failed module download is reported as such, with its cause chain`() {
        val failure = classifyScannerFailure(
            Boom("could not start scan", Boom("ML Kit module download failed: hash mismatch"))
        )
        assertEquals(FailureKind.MODULE_DOWNLOAD_FAILED, failure.kind)
        assertTrue(failure.logLine().contains("MODULE_DOWNLOAD_FAILED"))
        assertTrue(failure.kind.needsNetwork)
    }

    @Test
    fun `no space is its own message`() {
        val failure = classifyScannerFailure(Boom("No space left on device"))
        assertEquals(FailureKind.NO_DISK_SPACE, failure.kind)
    }

    @Test
    fun `an unremarkable exception stays unknown and says so`() {
        val failure = classifyScannerFailure(IllegalStateException("something odd"))
        assertEquals(FailureKind.UNKNOWN, failure.kind)
        assertNull(failure.statusCode)
        assertTrue(failure.messageFa().contains("دوربین خود برنامه"))
    }

    @Test
    fun `logging a failure never throws, whatever the exception looks like`() {
        // A classifier that crashes while reporting a crash is worse than the
        // crash: this is the path that runs inside the failure callback.
        for (t in listOf(null, RuntimeException(), Boom("x", Boom("y")), StackOverflowError().let { Boom("boom", it) })) {
            val failure = classifyScannerFailure(t)
            val line = failure.logLine()
            assertTrue(line.isNotBlank())
        }
    }
}
