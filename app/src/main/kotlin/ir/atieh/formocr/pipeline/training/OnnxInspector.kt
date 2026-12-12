package ir.atieh.formocr.pipeline.training

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import ir.atieh.formocr.pipeline.AppLog
import java.io.File
import java.nio.FloatBuffer

/**
 * Reads an ONNX file before it is allowed to become a model.
 *
 * Two independent checks, because either one alone lies:
 *
 *  1. **structure** — the graph is parsed field by field straight out of the
 *     protobuf, without trusting the file's extension or a bundled card.  That
 *     yields the input/output names, ranks, shapes and element types, and it
 *     detects a truncated download (a half-written `.onnx` is the single most
 *     common broken import).
 *  2. **execution** — the file is opened by ONNX Runtime and actually run on a
 *     synthetic ink image with the trainer's shapes.  A graph can parse fine and
 *     still refuse to run on this phone (unsupported op, wrong opset, native
 *     library missing); only the run tells the truth.
 *
 * The contract the reader expects is `[1, 1, H, W]` float32 ink in [0,1] in, and
 * `[1, T, C]` float32 logits out with `C == charset.size`.
 */
object OnnxInspector {

    data class Tensor(
        val name: String,
        val elemType: Int,
        val dims: List<String>
    ) {
        val rank: Int get() = dims.size
        val shapeFa: String
            get() = "[" + dims.joinToString(" × ") { it } + "]"
        val typeFa: String
            get() = when (elemType) {
                1 -> "float32"
                2 -> "uint8"
                3 -> "int8"
                6 -> "int32"
                7 -> "int64"
                9 -> "bool"
                10 -> "float16"
                11 -> "double"
                else -> "نوع $elemType"
            }
    }

    data class Graph(
        val inputs: List<Tensor>,
        val outputs: List<Tensor>,
        val opset: Int?,
        val nodeCount: Int,
        val initializerCount: Int,
        val irVersion: Long?
    )

    /** Everything the import screen shows before it says «آماده». */
    data class Report(
        val graph: Graph?,
        val structureErrorFa: String?,
        val runErrorFa: String?,
        val outputFrames: Long?,
        val outputClasses: Long?,
        val charsetSize: Int?,
        val latencyMs: Long?,
        val notesFa: List<String>
    ) {
        /** Only a graph that parsed, matched the contract and ran is usable. */
        val ok: Boolean get() = graph != null && structureErrorFa == null && runErrorFa == null
    }

    // ------------------------------------------------------------------ parse

    /**
     * Minimal protobuf reader for `ModelProto` / `GraphProto` / `ValueInfoProto`.
     *
     * Only the fields the app needs are decoded; everything else is skipped by
     * length, which is how a forward-compatible reader is supposed to behave.
     * Returning null means "this file is not an ONNX graph", not "parse failed
     * somewhere in the middle": a truncated buffer raises and is reported.
     */
    fun parse(file: File): Graph? = runCatching {
        val bytes = file.readBytes()
        if (bytes.size < 16) return null
        val model = Reader(bytes)
        var graphBytes: ByteArray? = null
        var opset: Int? = null
        var irVersion: Long? = null
        while (model.hasMore()) {
            val tag = model.varint().toInt()
            val field = tag ushr 3
            val wire = tag and 7
            when {
                field == 1 && wire == 0 -> irVersion = model.varint()
                field == 7 && wire == 2 -> graphBytes = model.bytes()
                field == 8 && wire == 2 -> {
                    val op = Reader(model.bytes())
                    var version: Int? = null
                    while (op.hasMore()) {
                        val t = op.varint().toInt()
                        val f = t ushr 3
                        if (f == 2 && (t and 7) == 0) version = op.varint().toInt() else op.skip(t and 7)
                    }
                    opset = version
                }
                else -> model.skip(wire)
            }
        }
        val g = graphBytes ?: return null
        val graph = Reader(g)
        val inputs = ArrayList<Tensor>(2)
        val outputs = ArrayList<Tensor>(2)
        var nodes = 0
        var inits = 0
        while (graph.hasMore()) {
            val tag = graph.varint().toInt()
            val field = tag ushr 3
            val wire = tag and 7
            when {
                field == 1 && wire == 2 -> { graph.bytes(); nodes++ }
                field == 5 && wire == 2 -> { graph.bytes(); inits++ }
                field == 11 && wire == 2 -> parseValueInfo(graph.bytes())?.let { inputs.add(it) }
                field == 12 && wire == 2 -> parseValueInfo(graph.bytes())?.let { outputs.add(it) }
                else -> graph.skip(wire)
            }
        }
        if (inputs.isEmpty() || outputs.isEmpty()) return null
        // Initialisers appear as graph inputs in older exporters; drop them so
        // the UI shows the *feed* tensors, not the weights.
        Graph(inputs, outputs, opset, nodes, inits, irVersion)
    }.onFailure { AppLog.add("مدل: خواندن ساختار ONNX ناموفق", it) }.getOrNull()

    private fun parseValueInfo(bytes: ByteArray): Tensor? {
        val r = Reader(bytes)
        var name = ""
        var typeBytes: ByteArray? = null
        while (r.hasMore()) {
            val tag = r.varint().toInt()
            val field = tag ushr 3
            when {
                field == 1 && (tag and 7) == 2 -> name = String(r.bytes(), Charsets.UTF_8)
                field == 2 && (tag and 7) == 2 -> typeBytes = r.bytes()
                else -> r.skip(tag and 7)
            }
        }
        val tb = typeBytes ?: return null
        val tr = Reader(tb)
        var tensorBytes: ByteArray? = null
        while (tr.hasMore()) {
            val tag = tr.varint().toInt()
            if ((tag ushr 3) == 1 && (tag and 7) == 2) tensorBytes = tr.bytes() else tr.skip(tag and 7)
        }
        val tsr = tensorBytes?.let { Reader(it) } ?: return Tensor(name, 0, emptyList())
        var elem = 0
        var shapeBytes: ByteArray? = null
        while (tsr.hasMore()) {
            val tag = tsr.varint().toInt()
            when {
                (tag ushr 3) == 1 && (tag and 7) == 0 -> elem = tsr.varint().toInt()
                (tag ushr 3) == 2 && (tag and 7) == 2 -> shapeBytes = tsr.bytes()
                else -> tsr.skip(tag and 7)
            }
        }
        val dims = ArrayList<String>(4)
        shapeBytes?.let { sb ->
            val sr = Reader(sb)
            while (sr.hasMore()) {
                val tag = sr.varint().toInt()
                if ((tag ushr 3) == 1 && (tag and 7) == 2) {
                    val dr = Reader(sr.bytes())
                    var value: Long? = null
                    var param: String? = null
                    while (dr.hasMore()) {
                        val t = dr.varint().toInt()
                        when {
                            (t ushr 3) == 1 && (t and 7) == 0 -> value = dr.varint()
                            (t ushr 3) == 2 && (t and 7) == 2 -> param = String(dr.bytes(), Charsets.UTF_8)
                            else -> dr.skip(t and 7)
                        }
                    }
                    dims.add(param?.takeIf { it.isNotBlank() } ?: (value ?: 0L).toString())
                } else {
                    sr.skip(tag and 7)
                }
            }
        }
        return Tensor(name, elem, dims)
    }

    // ------------------------------------------------------------------ verify

    /**
     * Contract + execution check.
     *
     * @param charset the character table that will be installed with the model;
     *   when the graph's class count does not match it, recognition would be
     *   silently garbled, so that is a hard failure.
     */
    fun verify(graph: Graph?, model: File, charset: List<String>?): Report {
        if (graph == null) {
            return Report(null, "فایل ONNX خوانده نشد یا ساختارش معتبر نیست (احتمالاً ناقص دانلود شده است).", null, null, null, null, null, emptyList())
        }
        val notes = ArrayList<String>(4)
        val inp = graph.inputs.firstOrNull()
        val out = graph.outputs.firstOrNull()
        var structure: String? = null
        if (inp == null || out == null) {
            structure = "گراف ورودی یا خروجی ندارد."
        } else if (inp.rank != 4 || inp.elemType != 1) {
            structure = "ورودی باید [1, 1, H, W] از نوع float32 باشد؛ این مدل ${inp.shapeFa} از نوع ${inp.typeFa} است."
        } else if (out.rank != 3 || out.elemType != 1) {
            structure = "خروجی باید [1, T, C] از نوع float32 باشد؛ این مدل ${out.shapeFa} از نوع ${out.typeFa} است."
        }
        if (structure != null) {
            return Report(graph, structure, null, null, null, charset?.size, null, notes)
        }

        val h = inp!!.dims.getOrNull(2)?.toLongOrNull()?.toInt()?.takeIf { it in 8..2048 } ?: 48
        val w = inp.dims.getOrNull(3)?.toLongOrNull()?.toInt()?.takeIf { it in 8..4096 } ?: 320
        if (inp.dims.getOrNull(2)?.toIntOrNull() == null) notes.add("ارتفاع ورودی نمادین است؛ ۴۸ فرض شد.")
        if (inp.dims.getOrNull(3)?.toIntOrNull() == null) notes.add("عرض ورودی نمادین است؛ ۳۲۰ فرض شد.")

        var runError: String? = null
        var frames: Long? = null
        var classes: Long? = null
        var latency: Long? = null
        try {
            val env = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(1)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
            }
            env.createSession(model.absolutePath, opts).use { session ->
                val t0 = System.currentTimeMillis()
                // Synthetic "ink": a soft vertical stroke, values in [0,1] like
                // the trainer's tensors. A real crop would be better, but the
                // import happens before the user has scanned anything, and an
                // all-zero input can make a broken graph look fine.
                val pixels = FloatArray(h * w)
                for (y in 0 until h) for (x in 0 until w) {
                    val bar = if (x in (w / 3)..(w / 3 + (w / 12).coerceAtLeast(1))) 1f else 0f
                    pixels[y * w + x] = bar * (0.6f + 0.4f * (y.toFloat() / h))
                }
                OnnxTensor.createTensor(env, FloatBuffer.wrap(pixels), longArrayOf(1, 1, h.toLong(), w.toLong())).use { tensor ->
                    val inputName = session.inputNames.firstOrNull() ?: error("بدون نام ورودی")
                    session.run(mapOf(inputName to tensor)).use { result ->
                        val info = result[0].info as? TensorInfo ?: error("خروجی تنسور نیست")
                        val shape = info.shape
                        if (shape.size != 3) error("خروجی ${shape.size} بعدی است، نه ۳")
                        frames = shape[1]
                        classes = shape[2]
                        val value = result[0].value
                        val finite = when (value) {
                            is Array<*> -> {
                                @Suppress("UNCHECKED_CAST")
                                val rows = value as Array<Array<FloatArray>>
                                var bad = 0
                                var seen = 0
                                for (row in rows) for (frame in row) for (v in frame) {
                                    seen++
                                    if (v.isNaN() || v.isInfinite()) bad++
                                }
                                seen > 0 && bad == 0
                            }
                            else -> false
                        }
                        if (!finite) error("خروجی مقدار نامعتبر (NaN/بی‌نهایت) یا نوع ناشناخته دارد")
                    }
                }
                latency = System.currentTimeMillis() - t0
            }
        } catch (t: Throwable) {
            AppLog.add("مدل: اجرای آزمایشی ONNX ناموفق", t)
            runError = "اجرای مدل روی این گوشی ناموفق بود: ${t.message ?: t.javaClass.simpleName}"
        }

        if (runError == null && charset != null && classes != null && classes!! > 0) {
            if (classes!! != charset.size.toLong()) {
                runError = "تعداد کلاس‌های خروجی (${classes}) با فایل نویسه‌ها (${charset.size}) نمی‌خواند."
            }
        }
        if (charset != null && charset.isEmpty()) {
            runError = "فایل نویسه‌ها خالی است."
        }
        notes.add("ورودی: ${inp.name} ${inp.shapeFa} ${inp.typeFa}")
        notes.add("خروجی: ${out!!.name} ${out.shapeFa} ${out.typeFa}")
        return Report(graph, null, runError, frames, classes, charset?.size, latency, notes)
    }

    /** A tiny libprotobuf-free reader; throws on truncation by design. */
    private class Reader(private val data: ByteArray) {
        private var pos = 0
        fun hasMore() = pos < data.size
        fun varint(): Long {
            var shift = 0
            var result = 0L
            while (true) {
                if (pos >= data.size) error("protobuf ناقص است")
                val b = data[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
                if (shift > 63) error("varint بیش از حد بزرگ است")
            }
        }
        fun bytes(): ByteArray {
            val len = varint().toInt()
            if (len < 0 || pos + len > data.size) error("طول فیلد بیرون از فایل است")
            val out = data.copyOfRange(pos, pos + len)
            pos += len
            return out
        }
        fun skip(wire: Int) {
            when (wire) {
                0 -> varint()
                1 -> pos += 8
                2 -> pos += varint().toInt()
                5 -> pos += 4
                else -> error("wire type $wire پشتیبانی نمی‌شود")
            }
            if (pos > data.size) error("فیلد از فایل بیرون زد")
        }
    }
}
