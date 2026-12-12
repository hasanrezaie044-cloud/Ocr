package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Auto capture must never fire on a single good frame.
 *
 * The engine is the part of the scanner that can ruin a document without the
 * user doing anything wrong: a capture taken while the page is moving, or while
 * the lens is still focusing, produces a blurred scan that reads as a recognition
 * failure later.  These tests pin every rejection path, the temporal stability
 * requirement, and the "one capture per approach" rule.
 */
class AutoCaptureTest {

    /** A 400x566 quad (A4-ish) in analysis-frame pixels. */
    private fun quad(dx: Float = 0f, dy: Float = 0f, scale: Float = 1f): FloatArray =
        floatArrayOf(
            100f + dx, 60f + dy,
            500f * scale + dx, 60f + dy,
            500f * scale + dx, 626f * scale + dy,
            100f + dx, 626f * scale + dy
        )

    private val good = AutoCapture.Config(stableFrames = 5, countdownMs = 900, cooldownMs = 2000)

    @Test
    fun `a single good frame never captures`() {
        val engine = AutoCapture(good)
        val s = engine.update(now = 0, quad = quad(), sharpness = 200.0, mean = 150.0, darkFraction = 0.1)
        assertFalse(s.shouldCapture)
        assertEquals(AutoCapture.Blocker.MOVING, s.blocker)
    }

    @Test
    fun `five stable frames plus the countdown give exactly one capture`() {
        val engine = AutoCapture(good)
        var t = 0L
        var fires = 0
        var last: AutoCapture.Status? = null
        // Frame 1 is the reference frame; five *consecutive* stable frames follow.
        repeat(9) {
            val s = engine.update(t, quad(), 200.0, 150.0, 0.1)
            if (s.shouldCapture) fires++
            last = s
            t += 100
        }
        assertTrue("after five stable frames and 900 ms the shutter fires", fires >= 1)
        assertEquals("and only once", 1, fires)
        // More frames in the cooldown window must not fire again.
        repeat(5) {
            val s = engine.update(t, quad(), 200.0, 150.0, 0.1)
            assertFalse("cooldown must refuse", s.shouldCapture)
            t += 100
        }
        assertEquals(AutoCapture.Blocker.COOLDOWN, last?.blocker ?: AutoCapture.Blocker.COOLDOWN)
    }

    @Test
    fun `movement resets the streak`() {
        val engine = AutoCapture(good)
        engine.update(0, quad(), 200.0, 150.0, 0.1)
        engine.update(100, quad(), 200.0, 150.0, 0.1)
        engine.update(200, quad(), 200.0, 150.0, 0.1)
        val moved = engine.update(300, quad(dx = 40f), 200.0, 150.0, 0.1)
        assertEquals(AutoCapture.Blocker.MOVING, moved.blocker)
        assertEquals("the streak starts again", 0, moved.stableFrames)
    }

    @Test
    fun `missing corners never capture`() {
        val engine = AutoCapture(good)
        repeat(10) {
            val s = engine.update(it * 100L, null, 200.0, 150.0, 0.1)
            assertFalse(s.shouldCapture)
            assertEquals(AutoCapture.Blocker.NO_DOCUMENT, s.blocker)
        }
    }

    @Test
    fun `a blurry frame is rejected with its sharpness`() {
        val engine = AutoCapture(good)
        engine.update(0, quad(), 20.0, 150.0, 0.1)
        val s = engine.update(100, quad(), 20.0, 150.0, 0.1)
        assertEquals(AutoCapture.Blocker.BLURRY, s.blocker)
    }

    @Test
    fun `dark and blown-out frames are told apart`() {
        val engine = AutoCapture(good)
        engine.update(0, quad(), 200.0, 20.0, 0.8)
        assertEquals(AutoCapture.Blocker.TOO_DARK, engine.update(100, quad(), 200.0, 20.0, 0.8).blocker)
        engine.reset()
        engine.update(0, quad(), 200.0, 250.0, 0.0)
        assertEquals(AutoCapture.Blocker.TOO_BRIGHT, engine.update(100, quad(), 200.0, 250.0, 0.0).blocker)
    }

    @Test
    fun `frames that stop arriving reset the streak`() {
        val engine = AutoCapture(good)
        engine.update(0, quad(), 200.0, 150.0, 0.1)
        engine.update(100, quad(), 200.0, 150.0, 0.1)
        engine.update(200, quad(), 200.0, 150.0, 0.1)
        // A 2 s gap: the camera stalled, so the old streak is not evidence.
        val s = engine.update(2200, quad(), 200.0, 150.0, 0.1)
        assertEquals("the streak restarts after a stall", 1, s.stableFrames)
        assertFalse(s.shouldCapture)
    }

    @Test
    fun `turning it off forgets everything`() {
        val engine = AutoCapture(good)
        repeat(6) { engine.update(it * 100L, quad(), 200.0, 150.0, 0.1) }
        engine.reset()
        val s = engine.update(2000, quad(), 200.0, 150.0, 0.1)
        assertFalse(s.shouldCapture)
        assertEquals("a fresh streak", 0, s.stableFrames)
    }
}
