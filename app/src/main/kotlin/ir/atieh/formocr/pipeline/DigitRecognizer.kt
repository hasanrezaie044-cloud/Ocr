package ir.atieh.formocr.pipeline

import android.content.Context
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.exp

/**
 * Printed Persian digit recognition.
 *
 * The numeric cells use Persian-Indic digits (۰۱۲۳۴۵۶۷۸۹). This class runs a
 * small CRNN trained specifically for these cells (see
 * `tools/training/train_final.py`), which reads each whole cell with a CTC head.
 *
 * The model is optional at runtime.  When [available] is false the pipeline
 * still runs, but numeric cells are reported as UNREADABLE rather than guessed.
 * That matters: the specification forbids silently inventing values.
 */
class DigitRecognizer(context: Context) {

    companion object {
        const val MODEL_ASSET = "models/digits_crnn.onnx"
        const val INPUT_H = 32
        const val INPUT_W = 128
        /** Channel count of the CTC head: blank + 10 digit classes. */
        const val N_CLASSES = 11
    }

    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null
    private var loadError: String? = null

    val available: Boolean get() = session != null
    val error: String? get() = loadError

    init {
        try {
            val modelFile = File(context.filesDir, "digits_crnn.onnx")
            if (!modelFile.exists() || modelFile.length() == 0L) {
                copyAsset(context, MODEL_ASSET, modelFile)
            }
            env = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(2)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            }
            session = env!!.createSession(modelFile.absolutePath, opts)
        } catch (t: Throwable) {
            loadError = t.message ?: t.javaClass.simpleName
            session = null
        }
    }

    private fun copyAsset(context: Context, asset: String, dst: File) {
        context.assets.open(asset).use { input ->
            dst.outputStream().use { out -> input.copyTo(out, 64 * 1024) }
        }
    }

    /** A single digit-string reading. */
    data class Reading(
        val text: String,
        val confidence: Float,
        val perCharConfidence: FloatArray,
        val decoderDisagreed: Boolean = false
    )

    /**
     * Recognise the digit string inside one prepared cell.
     *
     * @param ink 32x128 float array (row-major) of *ink* intensities in [0,1],
     *            where higher means more ink. This is produced by
     *            [CellPreparer.toModelInput].
     */
    fun recognize(ink: FloatArray): Reading? = runModel(ink, numeric = false)

    /** Prefix-beam decode numeric cells while leaving date reads on greedy CTC. */
    fun recognizeNumeric(ink: FloatArray): Reading? = runModel(ink, numeric = true)

    private fun runModel(ink: FloatArray, numeric: Boolean): Reading? {
        val s = session ?: return null
        require(ink.size == INPUT_H * INPUT_W) { "expected ${INPUT_H * INPUT_W} floats" }
        val shape = longArrayOf(1, 1, INPUT_H.toLong(), INPUT_W.toLong())
        OnnxTensor.createTensor(env, FloatBuffer.wrap(ink), shape).use { tensor ->
            s.run(mapOf("input" to tensor)).use { result ->
                @Suppress("UNCHECKED_CAST")
                val logits = result.get(0).value as Array<Array<FloatArray>>
                val frames = logits[0]
                val greedy = ctcGreedy(frames)
                if (!numeric) return greedy
                val beam = CtcDecoder.prefixBeam(frames) ?: return null
                // Beam confidence is not independently calibrated; cap it by
                // the existing per-character score rather than increasing trust.
                return beam.toReading(decoderDisagreed = greedy?.text != beam.text)
                    .copy(confidence = minOf(beam.confidence, greedy?.confidence ?: 0f))
            }
        }
    }

    private fun CtcDecoder.Decoded.toReading(decoderDisagreed: Boolean = false) =
        Reading(text, confidence, perCharConfidence, decoderDisagreed)

    private fun ctcGreedy(frames: Array<FloatArray>): Reading? {
        if (frames.isEmpty()) return null
        val text = StringBuilder()
        val confidences = ArrayList<Float>()
        var previous = -1
        for (frame in frames) {
            var best = 0
            for (i in 1 until frame.size) if (frame[i] > frame[best]) best = i
            val probability = softmaxAt(frame, best)
            if (best != previous && best != 0) {
                text.append(('۰'.code + best - 1).toChar())
                confidences.add(probability)
            }
            previous = best
        }
        if (text.isEmpty()) return null
        val perChar = confidences.toFloatArray()
        return Reading(text.toString(), perChar.average().toFloat(), perChar)
    }

    private fun softmaxAt(logits: FloatArray, index: Int): Float {
        var max = Float.NEGATIVE_INFINITY
        for (value in logits) if (value > max) max = value
        var sum = 0.0
        for (value in logits) sum += exp((value - max).toDouble())
        return (exp((logits[index] - max).toDouble()) / sum).toFloat()
    }

    fun close() {
        try {
            session?.close()
        } catch (_: Throwable) {
        }
        session = null
    }
}
