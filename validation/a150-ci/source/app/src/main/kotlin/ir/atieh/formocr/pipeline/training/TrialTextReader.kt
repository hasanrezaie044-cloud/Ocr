package ir.atieh.formocr.pipeline.training

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import ir.atieh.formocr.pipeline.AppLog
import ir.atieh.formocr.pipeline.Gray
import ir.atieh.formocr.pipeline.ImageOps
import ir.atieh.formocr.pipeline.LineReader
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.ceil

/**
 * A text-line reader backed by a model the user trained and installed.
 *
 * This is the deployment half of the training system: `tools/training/train_text.py`
 * exports `model.onnx` + `charset.txt`, the training centre imports the zip, and
 * this class turns the file into a reader with the same contract as the bundled
 * PaddleOCR model.  When the registry says a text model is in production, the
 * pipeline uses it *instead of* Paddle — never alongside it, because two
 * recognition graphs resident at once is ~10 MB of weights and twice the Arena
 * pressure on a mid-range phone.
 *
 * Shapes are the trainer's: input `[1, 1, H, W]` of **ink** intensities in
 * [0, 1] (dark = 1), output `[1, T, C]` logits with greedy CTC decoding against
 * `charset.txt` (line 0 is the blank token).  Anything that does not match is
 * refused at load time with a Persian reason rather than producing noise.
 */
class TrialTextReader private constructor(
    private val env: OrtEnvironment,
    private val session: OrtSession,
    private val charset: List<String>,
    private val height: Int,
    private val width: Int,
    private val card: ModelCard,
    private val captureHash:String?,
    private var note: String? = null
) : LineReader, AutoCloseable {

    override val available: Boolean get() = true

    override val label: String get() = "مدل کاربر: ${card.name}"

    val description: String get() = "$label (${card.version})"

    /** Why the reader fell back, when it did. */
    val error: String? get() = note

    override fun readLine(cell: Gray): String? { val r=readLineEvidenceBody(cell);ir.atieh.formocr.safety.EvidenceCapture.text("user-text:${card.id}","RETURNED_BEFORE_FUSION",cell,r,null,"sha256=$captureHash; version=${card.version}");return r }
    private fun readLineEvidenceBody(cell: Gray): String? {
        if (cell.w < 4 || cell.h < 4) return null
        return try {
            // Same presentation as the trainer: aspect-preserving resize to the
            // model's height, then white padding to its width.  A different
            // aspect policy here would silently change what the model sees.
            val scale = height.toDouble() / cell.h
            val nw = ceil(cell.w * scale).toInt().coerceIn(1, width)
            val resized = ImageOps.cropResize(cell, 0, 0, cell.w, cell.h, nw, height)
            val pixels = FloatArray(height * width)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val v = if (x < nw) resized[x, y] else 255
                    pixels[y * width + x] = 1f - v / 255f      // ink = 1
                }
            }
            OnnxTensor.createTensor(
                env, FloatBuffer.wrap(pixels), longArrayOf(1, 1, height.toLong(), width.toLong())
            ).use { input ->
                session.run(mapOf(session.inputNames.first() to input)).use { out ->
                    @Suppress("UNCHECKED_CAST")
                    val frames = (out[0].value as Array<Array<FloatArray>>)[0]
                    decode(frames,cell)
                }
            }
        } catch (t: Throwable) {
            AppLog.add("خوانندهٔ مدل کاربر شکست خورد (${card.id})", t)
            null
        }
    }

    private fun decode(frames: Array<FloatArray>,cell:Gray): String? {
        val sb = StringBuilder()
        var previous = -1
        for (frame in frames) {
            var best = 0
            for (i in 1 until frame.size) if (frame[i] > frame[best]) best = i
            if (best != 0 && best != previous && best < charset.size) sb.append(charset[best])
            previous = best
        }
        ir.atieh.formocr.safety.EvidenceCapture.text("user-text:${card.id}","CTC_BEFORE_TRIM",cell,sb.toString(),null,"sha256=$captureHash; version=${card.version}")
        return sb.toString().trim().ifEmpty { null }
    }

    override fun close() {
        runCatching { session.close() }
    }

    companion object {

        /**
         * Opens the model the registry has in production for text, or null when
         * there is none (the app then keeps using its bundled recogniser).
         */
        fun open(context: Context): TrialTextReader? {
            val root = File(context.filesDir, ModelStore.DIR)
            val card = ModelStore.load(root).production(ModelCategory.TEXT) ?: return null
            val modelFile = ModelStore.fileOf(root, card)
            if (!modelFile.isFile) {
                AppLog.add("مدل متن فعال پیدا نشد روی دیسک: ${card.file}")
                return null
            }
            val charsetFile = card.charsetFile?.let { File(root, it) }
            if (charsetFile == null || !charsetFile.isFile) {
                AppLog.add("فایل نویسه‌های مدل متن پیدا نشد: ${card.charsetFile ?: "—"}")
                return null
            }
            return try {
                val charset = charsetFile.readLines().filter { it.isNotEmpty() || it == " " }
                if (charset.size < 3) {
                    AppLog.add("فایل نویسه‌های مدل متن تقریباً خالی است")
                    return null
                }
                val env = OrtEnvironment.getEnvironment()
                val opts = OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(2)
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                }
                val session = env.createSession(modelFile.absolutePath, opts)
                val input = session.inputInfo.entries.firstOrNull()?.value?.info as? ai.onnxruntime.TensorInfo
                val shape = input?.shape ?: longArrayOf(1, 1, 48, 320)
                val h = shape.getOrNull(2)?.toInt()?.takeIf { it > 0 } ?: 48
                val w = shape.getOrNull(3)?.toInt()?.takeIf { it > 0 } ?: 320
                AppLog.add("مدل متن کاربر بارگذاری شد: ${card.name} (${h}×${w}، ${charset.size} نویسه)")
                TrialTextReader(env, session, charset, h, w, card,runCatching { ir.atieh.formocr.safety.EvidenceCapture.bytes(modelFile.readBytes()) }.getOrNull())
            } catch (t: Throwable) {
                AppLog.add("بارگذاری مدل متن کاربر ناموفق بود؛ مدل همراه استفاده می‌شود", t)
                null
            }
        }
    }
}
