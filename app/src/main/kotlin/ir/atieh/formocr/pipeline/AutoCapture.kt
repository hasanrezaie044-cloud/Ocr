package ir.atieh.formocr.pipeline

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * The decision to press the shutter without the user pressing it.
 *
 * This is a *decision engine*, not a camera: it takes one sample per analysed
 * frame — the four corners, the frame's sharpness, its brightness and its
 * motion — and answers a single question with a reason attached.  Keeping it
 * free of Android types is what makes every rule below testable on the JVM,
 * which matters because "auto capture" that fires on a blurry, half-visible
 * page is worse than no auto capture at all: the user only finds out after the
 * document has been read and the numbers are wrong.
 *
 * The rules, in the order they are applied:
 *
 *  1. **No corners, no capture.** A frame without a quadrilateral is `NO_DOCUMENT`.
 *  2. **Movement.** The mean corner displacement of this frame against the
 *     previous one, as a fraction of the quadrilateral's own diagonal, must be
 *     under [Config.maxCornerMove]; the area must not change by more than
 *     [Config.maxAreaChange].  Either failing resets the stability streak.
 *  3. **Sharpness.** [Config.minSharpness] is a variance of the Laplacian on the
 *     analysis frame (640x480), the same measurement `ScanQuality` reports.
 *  4. **Exposure.** Mean grey below [Config.minMean] or above
 *     [Config.maxMean], or more than [Config.maxDarkFraction] of the frame
 *     below the dark threshold, is a reject with its own reason.
 *  5. **Stability is temporal.** [Config.stableFrames] consecutive acceptable
 *     frames are required, then a [Config.countdownMs] countdown during which
 *     the same conditions must keep holding; only then is `shouldCapture` true.
 *  6. **One capture per approach.** After firing, a [Config.cooldownMs] window
 *     refuses further captures, and the streak is reset — so a stationary page
 *     cannot produce a burst.
 *  7. **Frames that stop arriving** for longer than [Config.maxGapMs] reset the
 *     streak; a stalled camera must not leave a stale "stable" streak that fires
 *     the moment the next frame lands.
 */
class AutoCapture(val config: Config = Config()) {

    data class Config(
        /** Consecutive acceptable frames before the countdown starts. */
        val stableFrames: Int = 3,
        /** Mean corner movement allowed per frame, as a fraction of the diagonal. */
        val maxCornerMove: Float = 0.020f,
        /**
         * The same movement, in analysis-frame pixels (`< 10` in the 2026-12-13
         * specification).
         *
         * Both limits apply: the fraction keeps the rule scale-free for a big
         * page, the pixel cap keeps a *small* page from being waved through --
         * 2 % of a short diagonal is fewer pixels than the detector's own
         * frame-to-frame noise, and that is how a box can look stable while it
         * is still sliding.
         */
        val maxCornerMovePx: Float = 10f,
        /** The page must fill at least this share of the frame (> 40 %). */
        val minAreaShare: Float = 0.40f,
        /** Allowed change of the quadrilateral's area, as a fraction. */
        val maxAreaChange: Float = 0.12f,
        /** Laplacian variance on the 640x480 analysis frame. */
        val minSharpness: Double = 55.0,
        val minMean: Double = 55.0,
        val maxMean: Double = 238.0,
        val maxDarkFraction: Double = 0.55,
        /**
         * How long the frame must stay good before the shutter fires.
         *
         * 1.5 s is the 2026-12-13 specification and was measured on a handheld
         * phone: shorter and a page still settling from being placed is
         * captured, longer and the user starts pressing the button.
         */
        val countdownMs: Long = 1500L,
        /** Refusal window after a capture. */
        val cooldownMs: Long = 2500L,
        /** Frame gap that means the camera stopped feeding us. */
        val maxGapMs: Long = 500L
    )

    /** Why auto capture is *not* firing. `null` with [Status.ready] means "now". */
    enum class Blocker { NO_DOCUMENT, SMALL, MOVING, BLURRY, TOO_DARK, TOO_BRIGHT, COUNTDOWN, COOLDOWN }

    data class Status(
        val ready: Boolean,
        val shouldCapture: Boolean,
        val blocker: Blocker?,
        val stableFrames: Int,
        val countdownRemainingMs: Long,
        /** The measurement behind [blocker], for the log and the on-screen hint. */
        val detail: String
    )

    private var lastQuad: FloatArray? = null
    private var lastNow: Long = 0L
    private var streak = 0
    private var stableSince: Long = -1L
    private var cooldownUntil: Long = 0L
    private var fired = false

    /** Forget everything: called when the screen leaves, or auto capture is turned off. */
    fun reset() {
        lastQuad = null
        lastNow = 0L
        streak = 0
        stableSince = -1L
        cooldownUntil = 0L
        fired = false
    }

    /**
     * One analysed frame.
     *
     * @param now            monotonic-ish milliseconds (elapsedRealtime is right)
     * @param quad           8 floats TL,TR,BR,BL in analysis-frame pixels, or null
     * @param sharpness      Laplacian variance, as `ScanQuality` measures it
     * @param mean           mean grey of the analysis frame, 0..255
     * @param darkFraction   share of the frame below the dark threshold, 0..1
     */
    fun update(
        now: Long,
        quad: FloatArray?,
        sharpness: Double,
        mean: Double,
        darkFraction: Double,
        /**
         * Share of the frame the quad covers, 0..1.  Default 1 keeps every
         * existing caller honest: a caller that does not measure the area is
         * asked for a *smaller* page than anyone would photograph, never for a
         * larger one.
         */
        areaShare: Float = 1f
    ): Status {
        if (quad == null || quad.size != 8) return blocked(now, Blocker.NO_DOCUMENT, "کادری دیده نمی‌شود")

        // A stale streak is not evidence: frames stopped arriving.
        if (lastNow != 0L && now - lastNow > config.maxGapMs) {
            streak = 0
            stableSince = -1L
        }
        val previous = lastQuad
        lastQuad = quad.copyOf()
        lastNow = now

        if (now < cooldownUntil) {
            return blocked(now, Blocker.COOLDOWN, "${(cooldownUntil - now)}ms تا عکس بعدی")
        }

        // ---- the page is big enough to be read -----------------------------
        if (areaShare < config.minAreaShare) {
            streak = 0
            stableSince = -1L
            lastQuad = quad.copyOf()
            lastNow = now
            return blocked(
                now, Blocker.SMALL,
                "کادر ${"%.0f".format(areaShare * 100)}٪ از صفحه را گرفته (دست‌کم ${"%.0f".format(config.minAreaShare * 100)}٪)"
            )
        }

        // ---- movement ------------------------------------------------------
        val diag = diagonal(quad)
        if (diag <= 1f) return blocked(now, Blocker.NO_DOCUMENT, "کادر بی‌اندازه")
        if (previous != null && previous.size == 8) {
            val meanPx = meanCornerMove(previous, quad)
            val move = meanPx / diag
            val areaChange = abs(area(quad) - area(previous)) / max(1f, area(previous))
            if (move > config.maxCornerMove || meanPx > config.maxCornerMovePx ||
                areaChange > config.maxAreaChange
            ) {
                streak = 0
                stableSince = -1L
                return blocked(
                    now, Blocker.MOVING,
                    "جابه‌جایی=${"%.1f".format(meanPx)}px (${"%.3f".format(move)}) " +
                        "مساحت=${"%.2f".format(areaChange)}"
                )
            }
        } else {
            // First frame: nothing to compare against, so it cannot be stable.
            streak = 0
            stableSince = -1L
            return Status(false, false, Blocker.MOVING, 0, config.countdownMs, "فریم نخست")
        }

        // ---- quality -------------------------------------------------------
        if (sharpness < config.minSharpness) {
            streak = 0
            stableSince = -1L
            return blocked(now, Blocker.BLURRY, "وضوح=${"%.0f".format(sharpness)}")
        }
        if (mean < config.minMean || darkFraction > config.maxDarkFraction) {
            streak = 0
            stableSince = -1L
            return blocked(now, Blocker.TOO_DARK, "روشنایی=${"%.0f".format(mean)}")
        }
        if (mean > config.maxMean) {
            streak = 0
            stableSince = -1L
            return blocked(now, Blocker.TOO_BRIGHT, "روشنایی=${"%.0f".format(mean)}")
        }

        // ---- temporal stability -------------------------------------------
        streak++
        if (streak < config.stableFrames) {
            return Status(
                false, false, Blocker.MOVING, streak,
                config.countdownMs,
                "تثبیت $streak/${config.stableFrames}"
            )
        }
        if (stableSince < 0L) stableSince = now
        val elapsed = now - stableSince
        val remaining = (config.countdownMs - elapsed).coerceAtLeast(0L)
        if (remaining > 0L) {
            return Status(false, false, Blocker.COUNTDOWN, streak, remaining, "شمارش معکوس")
        }
        if (fired) {
            return blocked(now, Blocker.COOLDOWN, "عکس گرفته شد")
        }
        // Fire exactly once per stable approach.
        fired = true
        cooldownUntil = now + config.cooldownMs
        streak = 0
        stableSince = -1L
        return Status(true, true, null, 0, 0L, "آماده")
    }

    private fun blocked(now: Long, blocker: Blocker, detail: String): Status {
        if (blocker == Blocker.COOLDOWN && now >= cooldownUntil) fired = false
        return Status(false, false, blocker, streak, 0L, detail)
    }

    private fun diagonal(q: FloatArray): Float {
        val w = max(q[0], q[6]) - min(q[0], q[6])
        val h = max(q[1], q[7]) - min(q[1], q[7])
        return hypot(w, h)
    }

    private fun meanCornerMove(a: FloatArray, b: FloatArray): Float {
        var sum = 0f
        for (i in 0 until 4) {
            sum += hypot(b[i * 2] - a[i * 2], b[i * 2 + 1] - a[i * 2 + 1])
        }
        return sum / 4f
    }

    /** Shoelace area of the quadrilateral, always positive. */
    private fun area(q: FloatArray): Float {
        var a = 0f
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            a += q[i * 2] * q[j * 2 + 1] - q[j * 2] * q[i * 2 + 1]
        }
        return abs(a) / 2f
    }

    companion object {
        /** A neutral status for the initial composition. */
        fun idle(config: Config = Config()): Status =
            Status(false, false, Blocker.NO_DOCUMENT, 0, config.countdownMs, "خاموش")
    }
}
