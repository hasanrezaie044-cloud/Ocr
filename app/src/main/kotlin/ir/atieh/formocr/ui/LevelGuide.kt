package ir.atieh.formocr.ui

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * How far the phone is from being square to the page.
 *
 * The grid detector is extremely sensitive to tilt -- measured on the reference
 * scans, one degree of roll takes a 38-row table down to 32 rows, and two
 * degrees takes it to 12.  Nothing in the old UI told the user that, so the
 * natural thing to do was point and shoot, and the app would then fail with
 * "grid not found" on a photo that looked perfectly fine to the person holding
 * it.
 *
 * So the camera measures the one thing that actually decides whether the scan
 * will work, and says so before the shutter is pressed:
 *
 *  * [roll]   rotation about the camera axis, in degrees.  This is the number
 *             the detector cares about: it is exactly the page tilt that ruins
 *             the row lattice.
 *  * [pitch]  front-to-back lean.  Too much and the page is being viewed at an
 *             angle, which a rotation cannot undo.
 *
 * A phone is held in portrait with the screen facing up, so "square to a
 * vertical page" is the device-Z axis pointing at the page.  Reading roll from
 * that orientation rather than from raw accelerometer axes keeps the sign
 * convention matchable to the image the camera actually produces.
 */
data class LevelState(
    val roll: Float = 0f,
    val pitch: Float = 0f,
    val available: Boolean = false
) {
    /**
     * The threshold the UI turns green at.
     *
     * 1.5 degrees, not 3: the measured cliff is around one degree, so a
     * generous guide would tell the user "good" for photos that are about to
     * fail.  Being slightly strict here costs a second of adjustment; being
     * generous costs a wasted scan.
     */
    val isLevel: Boolean
        get() = available && abs(roll) <= LEVEL_TOLERANCE && abs(pitch) <= PITCH_TOLERANCE

    /** Close enough to encourage, not close enough to promise. */
    val isNearlyLevel: Boolean
        get() = available && abs(roll) <= LEVEL_TOLERANCE * 2.5f && abs(pitch) <= PITCH_TOLERANCE * 2f

    /**
     * Short Persian instruction for the current state.
     *
     * @param documentVisible whether a page has been found in this frame.  The
     *   2026-12-13 screenshots show why this parameter exists: the phone was
     *   level over an empty stretch of floor and the screen said «آماده است —
     *   الان عکس بگیرید».  Being level is about the *phone*; it says nothing
     *   about whether there is anything in front of it, and only the detector
     *   can answer that.
     */
    fun hintFa(documentVisible: Boolean = true): String = when {
        !available -> "برای راهنمای صاف‌بودن، گوشی را کمی حرکت دهید"
        !documentVisible -> "در جست‌وجوی برگه… آن را کامل داخل کادر بگیرید"
        isLevel -> "آماده است — الان عکس بگیرید"
        abs(pitch) > PITCH_TOLERANCE ->
            if (pitch > 0) "گوشی را کمی به عقب بخوابانید (از بالا نگاه نکنید)"
            else "گوشی را کمی جلو بیاورید (از پایین نگاه نکنید)"
        roll > LEVEL_TOLERANCE -> "گوشی را کمی در جهت ساعت بچرخانید"
        roll < -LEVEL_TOLERANCE -> "گوشی را کمی خلاف ساعت بچرخانید"
        else -> "نزدیک است…"
    }

    /** Backwards-compatible alias: "is the phone level", with no document claim. */
    val hintFa: String get() = hintFa(documentVisible = true)

    companion object {
        /** Maximum roll, in degrees, before the guide stops calling it level. */
        const val LEVEL_TOLERANCE = 1.5f
        /** Maximum front-to-back lean, in degrees. */
        const val PITCH_TOLERANCE = 8f
    }
}

/**
 * Observes the orientation sensors and exposes the current [LevelState].
 *
 * Uses the rotation-vector sensor, which is a fused orientation the platform
 * derives from accelerometer + magnetometer + gyroscope.  Falling back to the
 * raw accelerometer would work for pitch but not for roll — gravity alone cannot
 * distinguish "phone rotated in the page plane" from "phone rotated about
 * gravity", which is exactly the distinction the grid detector depends on.
 */
@Composable
fun rememberLevelState(): State<LevelState> {
    val context = LocalContext.current
    val state = remember { mutableStateOf(LevelState()) }

    DisposableEffect(Unit) {
        val manager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = manager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: manager?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)

        if (manager == null || sensor == null) {
            // No fused orientation sensor: say so rather than silently showing a
            // green guide that is not measuring anything.
            state.value = LevelState(available = false)
            return@DisposableEffect onDispose { }
        }

        val listener = object : SensorEventListener {
            private val rotation = FloatArray(9)
            private val orientation = FloatArray(3)

            override fun onSensorChanged(event: SensorEvent) {
                SensorManager.getRotationMatrixFromVector(rotation, event.values)
                SensorManager.getOrientation(rotation, orientation)
                // orientation = [azimuth, pitch, roll] in radians.
                //
                // `roll` here is rotation about the device Y axis (the long edge),
                // which for a phone held upright to photograph a page is the
                // in-plane rotation the user controls by twisting their wrist --
                // and the one the grid detector must be compensated for.
                val pitch = Math.toDegrees(orientation[1].toDouble()).toFloat()
                val roll = Math.toDegrees(orientation[2].toDouble()).toFloat()
                // Ignore anything absurd (phone flat on a table, screen up):
                // there is no sensible "level to the page" reading then, and a
                // bouncing number is worse than an honest "not ready".
                val flatOnTable = abs(pitch) > 80f
                state.value = if (flatOnTable) {
                    LevelState(roll = roll, pitch = pitch, available = false)
                } else {
                    LevelState(roll = roll, pitch = pitch, available = true)
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
        onDispose { manager.unregisterListener(listener) }
    }
    return state
}

/**
 * Estimate the roll of the printed table directly from a preview frame.
 *
 * This is a second, independent signal.  The orientation sensor says how the
 * *phone* is held; this says how the *paper* is lying, which also matters -- a
 * form photographed on a desk can be sitting crooked while the phone is
 * perfectly upright.
 *
 * The approach is deliberately cheap enough to run on every preview frame: it
 * works at a fixed small width, uses only the row-projection profile, and looks
 * for the single angle that makes the rows of ink sharpest.  It is the same
 * score the full detector uses (sum of squared projection), just at 240 px.
 */
object PaperAngle {

    /** Width the estimate runs at.  Small: this is a hint, not a measurement. */
    private const val WORK_WIDTH = 240

    /** Search range.  Beyond this the photo is not salvageable by rotation. */
    private const val MAX_DEG = 6.0
    private const val STEP_DEG = 0.5

    /**
     * @param luma  row-major greyscale, [w] x [h]
     * @return the table's roll in degrees (positive = clockwise), or null when
     *   the frame has too little structure to tell.
     */
    fun estimate(luma: ByteArray, w: Int, h: Int): Float? {
        if (w < 40 || h < 40 || luma.size != w * h) return null
        // Downscale by integer stride -- no resampling, so this stays cheap
        // enough for a preview callback.
        val stride = (w / WORK_WIDTH).coerceAtLeast(1)
        val sw = w / stride
        val sh = h / stride
        if (sw < 40 || sh < 40) return null

        var bestAngle = 0f
        var bestScore = -1.0
        var a = -MAX_DEG
        while (a <= MAX_DEG + 1e-9) {
            val score = scoreAt(luma, w, h, stride, sw, sh, a)
            if (score > bestScore) {
                bestScore = score
                bestAngle = a.toFloat()
            }
            a += STEP_DEG
        }
        // A flat frame (a blank wall, a dark room) has no structure and returns
        // an arbitrary winner; refusing is better than a confident wrong hint.
        return if (bestScore <= 0.0) null else bestAngle
    }

    /**
     * Sum of squared row projections after rotating by [deg].
     *
     * Level rules collapse each row of ink into one tall bin, so squaring the
     * profile rewards exactly that concentration, and a tilted set of rules
     * smears across many bins and scores lower.  A variance score cannot be
     * used: rotation is not area-preserving at the border, so variance grows
     * with any angle and the search would run to the limit -- the bug that was
     * making the app report "6.00 degrees" for every photo.
     */
    private fun scoreAt(
        luma: ByteArray, w: Int, h: Int,
        stride: Int, sw: Int, sh: Int, deg: Double
    ): Double {
        val rad = Math.toRadians(deg)
        val cos = Math.cos(rad)
        val sin = Math.sin(rad)
        val cx = sw / 2.0
        val cy = sh / 2.0
        val prof = DoubleArray(sh)
        for (y in 0 until sh) {
            val dy = y - cy
            var rowSum = 0.0
            for (x in 0 until sw) {
                val dx = x - cx
                val sx = (cos * dx - sin * dy + cx).toInt() * stride
                val sy = (sin * dx + cos * dy + cy).toInt() * stride
                if (sx < 0 || sy < 0 || sx >= w || sy >= h) continue
                val v = luma[sy * w + sx].toInt() and 0xFF
                // Ink is dark; the profile should count ink, not brightness.
                if (v < 140) rowSum += 1.0
            }
            prof[y] = rowSum
        }
        var s = 0.0
        for (v in prof) s += v * v
        return s
    }
}
