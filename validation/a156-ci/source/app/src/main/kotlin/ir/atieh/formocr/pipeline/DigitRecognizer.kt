package ir.atieh.formocr.pipeline

import android.content.Context
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.exp

/**
 * Hand-written Persian digit recognition.
 *
 * The numeric cells of the work form are written by hand in Persian-Indic
 * digits (۰۱۲۳۴۵۶۷۸۹).  General OCR engines handle this badly: they are trained
 * on printed text, and a single mis-read digit destroys a whole row.  This
 * class runs a small CRNN trained specifically for these cells (see
 * `tools/training/train_final.py`), which reads the whole digit string of a
 * cell at once with a CTC head.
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

    @Volatile
    var modelIdentity: String = "unavailable"
        private set
    @Volatile
    var modelLabel: String = "unavailable"
        private set

    val available: Boolean get() = session != null
    val error: String? get() = loadError

    init { reload(context) }

    /** Serialized with inference: never close a session used by a scan. */
    @Synchronized
    fun reload(context: Context) {
        val old = session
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
            val root = File(context.filesDir, ir.atieh.formocr.pipeline.training.ModelStore.DIR)
            val card = ir.atieh.formocr.pipeline.training.ModelStore.load(root)
                .production(ir.atieh.formocr.pipeline.training.ModelCategory.DIGITS)
            val selected = if (card != null &&
                ir.atieh.formocr.pipeline.training.PrivateDigitsExperiment.verified(card, root)) {
                File(root, card.file)
            } else modelFile
            session = try { env!!.createSession(selected.absolutePath, opts) } finally { opts.close() }
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            selected.inputStream().use { input ->
                val buffer = ByteArray(65536)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            val sha = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            val source = if (selected == modelFile) "bundled" else "registry"
            modelIdentity = "$source SHA-256=$sha path=${selected.absolutePath}"
            modelLabel = "crnn-ctc/onnx:$source:${sha.take(12)}"
            AppLog.add("خوانندهٔ عددی واقعی: $modelIdentity")
            loadError = null
            old?.close()
        } catch (t: Throwable) {
            loadError = t.message ?: t.javaClass.simpleName
            session = old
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
        val perCharConfidence: FloatArray
    )

    /**
     * Recognise the digit string inside one prepared cell.
     *
     * @param ink 32x128 float array (row-major) of *ink* intensities in [0,1],
     *            where higher means more ink. This is produced by
     *            [CellPreparer.toModelInput].
     */
    @Synchronized
    fun recognize(ink: FloatArray): Reading? {
        val r = recognizeEvidenceBody(ink)
        ir.atieh.formocr.safety.EvidenceCapture.emit("digit-crnn", "CTC_DECODED_BEFORE_PARSING",ir.atieh.formocr.safety.EvidenceCapture.floats(ink),r?.text,r?.confidence,modelIdentity+"; perChar="+r?.perCharConfidence?.joinToString(","))
        return r
    }
    private fun recognizeEvidenceBody(ink: FloatArray): Reading? {
        val s = session ?: return null
        require(ink.size == INPUT_H * INPUT_W) { "expected ${INPUT_H * INPUT_W} floats" }
        val shape = longArrayOf(1, 1, INPUT_H.toLong(), INPUT_W.toLong())
        OnnxTensor.createTensor(env, FloatBuffer.wrap(ink), shape).use { tensor ->
            s.run(mapOf("input" to tensor)).use { result ->
                @Suppress("UNCHECKED_CAST")
                val logits = result.get(0).value as Array<Array<FloatArray>>
                // logits: [1][T][N_CLASSES] -> greedy CTC decode
                val frames = logits[0]
                return ctcGreedy(frames)
            }
        }
    }

    private fun ctcGreedy(frames: Array<FloatArray>): Reading? {
        if (frames.isEmpty()) return null
        val sb = StringBuilder()
        val confs = ArrayList<Float>()
        var prev = -1
        for (f in frames) {
            var best = 0
            for (i in 1 until f.size) if (f[i] > f[best]) best = i
            val p = softmaxAt(f, best)
            if (best != prev && best != 0) {
                sb.append(('۰'.code + (best - 1)).toChar())
                confs.add(p)
            }
            prev = best
        }
        if (sb.isEmpty()) return null
        val arr = confs.toFloatArray()
        return Reading(sb.toString(), arr.average().toFloat(), arr)
    }

    private fun softmaxAt(logits: FloatArray, index: Int): Float {
        var max = Float.NEGATIVE_INFINITY
        for (v in logits) if (v > max) max = v
        var sum = 0.0
        for (v in logits) sum += exp((v - max).toDouble())
        return (exp((logits[index] - max).toDouble()) / sum).toFloat()
    }

    @Synchronized
    fun close() {
        try {
            session?.close()
        } catch (_: Throwable) {
        }
        session = null
    }
}
