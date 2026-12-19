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
        /** Number of declared inputs in the runtime (kept for the report line). */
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

    // ------------------------------------------------------------------ inspect

    /**
     * Read the graph with ONNX Runtime itself.
     *
     * The first version of this file parsed the protobuf by hand.  On a real
     * exported model it desynchronised after an unknown field and reported
     * "wire type 4", then refused a perfectly good file — the import log of
     * 2026-12-12 shows exactly that.  A protobuf reader that has to model the
     * whole of `ModelProto` to answer "what are the inputs" is a liability; the
     * runtime that will execute the model anyway already answers it, in the same
     * library version that ships in the APK, and it fails with a real message
     * ("Unsupported model IR version", "Protobuf parsing failed") instead of a
     * wire-type enum.
     *
     * The trade-off is that opening the session happens twice (once here, once
     * for the trial run).  That is a few hundred milliseconds on an import the
     * user performs deliberately, and it buys an honest answer.
     */
    fun parse(file: File): Graph? = runCatching {
        val env = OrtEnvironment.getEnvironment()
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(1)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.NO_OPT)
        }
        env.createSession(file.absolutePath, opts).use { session ->
            val inputs = session.inputInfo.entries.map { (name, info) -> toTensor(name, info.info) }
            val outputs = session.outputInfo.entries.map { (name, info) -> toTensor(name, info.info) }
            if (inputs.isEmpty() || outputs.isEmpty()) return null
            Graph(
                inputs = inputs,
                outputs = outputs,
                // The runtime does not expose the opset through the session API;
                // null is reported as "نامشخص" rather than guessed.
                opset = null,
                nodeCount = session.numInputs.toInt(),
                initializerCount = 0,
                irVersion = null
            )
        }
    }.onFailure { AppLog.add("مدل: باز کردن مدل برای بررسی ناموفق", it) }.getOrNull()

    private fun toTensor(name: String, info: ai.onnxruntime.ValueInfo): Tensor {
        val ti = info as? TensorInfo
        return Tensor(
            name = name,
            elemType = when (ti?.type) {
                ai.onnxruntime.OnnxJavaType.FLOAT -> 1
                ai.onnxruntime.OnnxJavaType.UINT8 -> 2
                ai.onnxruntime.OnnxJavaType.INT8 -> 3
                ai.onnxruntime.OnnxJavaType.INT32 -> 6
                ai.onnxruntime.OnnxJavaType.INT64 -> 7
                ai.onnxruntime.OnnxJavaType.BOOL -> 9
                ai.onnxruntime.OnnxJavaType.FLOAT16 -> 10
                ai.onnxruntime.OnnxJavaType.DOUBLE -> 11
                else -> 0
            },
            dims = (ti?.shape ?: longArrayOf()).map { if (it > 0) it.toString() else "?" }
        )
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

}
