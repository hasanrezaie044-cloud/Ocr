package ir.atieh.formocr.pipeline

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import org.json.JSONArray
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.ceil

/** PP-OCRv5 Arabic/Persian recognition model, exported to ONNX.
 * This is a line recognizer, not a document or table detector. OCR receives
 * already extracted grayscale cells. Numeric and date models remain separate.
 */
class PaddleTextRecognizer(context: Context) : AutoCloseable, ir.atieh.formocr.pipeline.LineReader {
    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null
    private var chars: List<String> = emptyList()
    var error: String? = null
        private set
    override val available: Boolean get() = session != null

    override val label: String get() = "PaddleOCR v5"

    init {
        try {
            env = OrtEnvironment.getEnvironment()
            val asset = "models/paddle_arabic_ppocrv5.onnx"
            val model = File(context.filesDir, "paddle_arabic_ppocrv5.onnx")
            // Size alone cannot distinguish a stale/corrupt file with the same length.
            val modelSha256 = "6d406e284ce53d45ca9e333662a8ac8c2e89856eb56daf648384abde0f2a3add"
            val installed = VerifiedAssetFile.ensure(model, 8026578L, modelSha256) {
                context.assets.open(asset)
            }
            AppLog.add("Paddle bundled model SHA-256 verified: $modelSha256; cacheReplaced=$installed")
            val json = context.assets.open("models/paddle_arabic_ppocrv5_chars.json").bufferedReader().use { it.readText() }
            val array = JSONArray(json)
            chars = listOf("") + (0 until array.length()).map { array.getString(it) } + " "
            val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(2) }
            try { session = env!!.createSession(model.absolutePath, options) } finally { options.close() }
        } catch (t: Throwable) {
            if (t is java.util.concurrent.CancellationException) throw t
            error = t.message ?: t.javaClass.simpleName
            session = null
        }
    }

    override fun readLine(cell: Gray): String? = readScored(cell)?.text

    /**
     * The same decode, plus the share of frames the network was actually sure
     * about.
     *
     * The CTC head emits a softmax per frame; the argmax is what becomes a
     * character, and the height of that maximum is the only evidence the model
     * gives that the shapes it is looking at were letters rather than table
     * rulings.  Averaged over the frames that produced a character (blank frames
     * are the absence of ink, not a reading), it is what lets the caller throw
     * away "S md" instead of exporting it.
     */
    override fun readScored(cell: Gray): LineReader.Scored? = ir.atieh.formocr.safety.EvidenceCapture.line("paddle-ppocrv5",cell) { readScoredEvidenceBody(cell) }
    private fun readScoredEvidenceBody(cell: Gray): LineReader.Scored? {
        val s = session ?: return null
        return try {
            // Paddle's RecResizeImg: height 48, aspect-preserving width up to
            // 320, then right-pad with zeros after normalising to [-1,1].
            val prepared = maskBorderRules(cell)
            val h = 48
            val w = 320
            val resizedWidth = ceil(h.toDouble() * prepared.w / prepared.h).toInt().coerceIn(1, w)
            val resized = ImageOps.cropResize(prepared, 0, 0, prepared.w, prepared.h, resizedWidth, h)
            val pixels = FloatArray(3 * h * w)
            for (y in 0 until h) for (x in 0 until resizedWidth) {
                val v = resized[x, y] / 127.5f - 1f
                for (channel in 0..2) pixels[channel * h * w + y * w + x] = v
            }
            OnnxTensor.createTensor(env ?: return null, FloatBuffer.wrap(pixels), longArrayOf(1, 3, h.toLong(), w.toLong())).use { input ->
                s.run(mapOf(s.inputNames.first() to input)).use { output ->
                    @Suppress("UNCHECKED_CAST")
                    val frames = (output[0].value as Array<Array<FloatArray>>)[0]
                    val visual = StringBuilder()
                    var previous = -1
                    var posteriorSum = 0.0
                    var scored = 0
                    for (frame in frames) {
                        if (frame.size != chars.size) return null
                        var best = 0
                        for (i in 1 until frame.size) if (frame[i] > frame[best]) best = i
                        if (best != 0 && best != previous) {
                            visual.append(chars[best])
                            posteriorSum += frame[best]
                            scored++
                        }
                        previous = best
                    }
                    ir.atieh.formocr.safety.EvidenceCapture.text("paddle-ppocrv5","CTC_VISUAL_BEFORE_REORDER_TRIM",cell,visual.toString(),if(scored==0)null else (posteriorSum/scored).toFloat().coerceIn(0f,1f),"sha256=6d406e284ce53d45ca9e333662a8ac8c2e89856eb56daf648384abde0f2a3add")
                    val text = reverseArabic(visual.toString()).trim()
                    if (text.isEmpty()) null
                    else LineReader.Scored(
                        text,
                        // No non-blank frame means no claim either way.
                        if (scored == 0) null else (posteriorSum / scored).toFloat().coerceIn(0f, 1f)
                    )
                }
            }
        } catch (t: Throwable) {
            AppLog.add("خواندن متن PaddleOCR ناموفق", t)
            null
        }
    }

    /**
     * Border-rule masking + ink-bbox crop, ported from the measured Python
     * experiment (`.cache/paddle/experiment.py`): ruling lines that hug the
     * cell border are erased before the ink bounding box is found, then the
     * grayscale crop is padded back to white.  On the 284-cell handwritten
     * benchmark this raised exact matches 132 → 150; binarising the crop
     * instead regressed, so the cut keeps its original grayscale.
     */
    internal fun maskBorderRules(cell: Gray): Gray {
        val w = cell.w
        val h = cell.h
        val img = cell.copy()
        // Horizontal rules near the top/bottom edge: a row that is >45% ink.
        for (y in 0 until h) {
            if (y < h * 0.15 || y > h * 0.85) {
                var ink = 0
                for (x in 0 until w) if (img[x, y] < 130) ink++
                if (ink > w * 0.45) for (x in 0 until w) img[x, y] = 255
            }
        }
        // Vertical rules near the left/right edge: a column >60% ink.
        for (x in 0 until w) {
            if (x < w * 0.08 || x > w * 0.92) {
                var ink = 0
                for (y in 0 until h) if (img[x, y] < 130) ink++
                if (ink > h * 0.6) for (y in 0 until h) img[x, y] = 255
            }
        }
        // Ink bounding box on the masked image; too little ink → keep input.
        val threshold = ImageOps.otsu(img)
        var minX = w
        var maxX = -1
        var minY = h
        var maxY = -1
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (img[x, y] < threshold) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < 0 || maxX - minX < 3) return cell
        val x0 = (minX - 3).coerceAtLeast(0)
        val x1 = (maxX + 4).coerceAtMost(w)
        val y0 = (minY - 3).coerceAtLeast(0)
        val y1 = (maxY + 4).coerceAtMost(h)
        // Cut the masked grayscale, then pad white: 6 px left/right, 3 top/bottom.
        val cw = x1 - x0
        val ch = y1 - y0
        val out = Gray.of(cw + 12, ch + 6, fill = 255)
        for (y in 0 until ch) {
            for (x in 0 until cw) out[x + 6, y + 3] = img[x0 + x, y0 + y]
        }
        return out
    }

    /** PaddleOCR's Arabic CTC decoding reverses RTL characters, keeping ASCII runs intact. */
    internal fun reverseArabic(text: String): String {
        val parts = ArrayList<String>()
        val run = StringBuilder()
        fun flush() { if (run.isNotEmpty()) { parts.add(run.toString()); run.setLength(0) } }
        for (c in text) {
            if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in " :*./%+-") run.append(c)
            else { flush(); parts.add(c.toString()) }
        }
        flush()
        return parts.asReversed().joinToString("")
    }

    override fun close() { session?.close(); session = null }
}
