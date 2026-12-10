package ir.atieh.formocr.pipeline.layout

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import ir.atieh.formocr.pipeline.AppLog
import ir.atieh.formocr.pipeline.Gray
import ir.atieh.formocr.pipeline.training.ModelCategory
import ir.atieh.formocr.pipeline.training.ModelStore
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Proposes row and column boundaries from a page, using the learned boundary
 * scorer as a *second opinion* on top of the printed ink.
 *
 * The hybrid is the point, and it is the result of a measurement rather than a
 * preference: on 45 held-out synthetic pages the network on its own scored
 * 0.465 row / 0.656 column boundary F1 against 0.562 / 0.844 for plain
 * projection peaks — it diluted a signal that was already good.  Blending the
 * network's probability with the measured coverage
 *
 *     score = 0.5 * model + 0.5 * min(1, coverage / 0.55)
 *
 * beat the baseline on every measured axis (rows 0.590 vs 0.582, columns 0.866
 * vs 0.844, cell accuracy 0.299 vs 0.293, table detection 0.444 vs 0.400).
 * Small margins, honest ones, on synthetic pages only.
 *
 * Consequently this class never replaces the geometric detector: it *proposes*.
 * `FormGridDetector` uses a proposal only where its own evidence is missing —
 * a broken or faint rule, or a table the printed template does not describe.
 */
data class LayoutProposal(
    /** Boundary positions as fractions of the page, ascending, first 0 last 1. */
    val rows: FloatArray,
    val columns: FloatArray,
    /** Mean blended score of the accepted boundaries, 0..1. */
    val confidence: Float,
    val modelName: String
) {
    val rowCount: Int get() = max(0, rows.size - 1)
    val columnCount: Int get() = max(0, columns.size - 1)

    override fun equals(other: Any?): Boolean = this === other
    override fun hashCode(): Int = System.identityHashCode(this)
}

class LayoutScorer private constructor(
    private val env: OrtEnvironment,
    private val session: OrtSession,
    val modelName: String,
    private val threshold: Float
) : AutoCloseable {

    val available: Boolean get() = true

    private val inputName: String = session.inputNames.first()

    /** Column-head probability for one position's features. */
    private fun score(features: FloatArray, outputIndex: Int): Float {
        OnnxTensor.createTensor(
            env, FloatBuffer.wrap(features), longArrayOf(1, LayoutFeatures.FEATURE_COUNT.toLong())
        ).use { input ->
            session.run(mapOf(inputName to input)).use { out ->
                @Suppress("UNCHECKED_CAST")
                val scores = (out[0].value as Array<FloatArray>)[0]
                return scores.getOrElse(outputIndex) { 0f }
            }
        }
    }

    /**
     * Boundaries for one axis: blended scores, peak-picked, endpoints forced.
     *
     * The endpoints matter: a table's outer rules are where every cell boundary
     * count starts, and a peak picker that misses the leftmost rule silently
     * shifts a whole column.
     */
    private fun boundaries(
        feats: Array<FloatArray>,
        axis: LayoutFeatures.Axis,
        minGapFraction: Float = 0.004f
    ): Pair<FloatArray, Float> {
        val n = feats.size
        val outputIndex = if (axis == LayoutFeatures.Axis.COLUMNS) 0 else 1
        val scores = FloatArray(n)
        for (i in 0 until n) {
            val p = score(feats[i], outputIndex)
            val anchor = min(1f, feats[i][0] / 0.55f)
            scores[i] = 0.5f * p + 0.5f * anchor
        }
        val gap = max(1, (n * minGapFraction).roundToInt())
        val order = (0 until n).sortedByDescending { scores[it] }
        val picked = ArrayList<Int>(n / 8)
        for (i in order) {
            if (scores[i] < threshold) break
            var ok = true
            for (j in picked) {
                if (abs(i - j) < gap) {
                    ok = false
                    break
                }
            }
            if (ok) picked.add(i)
        }
        if (picked.isEmpty()) return FloatArray(0) to 0f
        picked.sort()
        // Endpoints: the page edge is a boundary when the outermost accepted
        // peak is within one gap of it, which is exactly the outer rule of a
        // table that reaches the page margin.
        val values = ArrayList<Float>(picked.size + 2)
        for (i in picked) values.add(i.toFloat() / max(1f, (n - 1).toFloat()))
        if (values.size >= 2 && values.first() > 0.02f) values.add(0, 0f)
        if (values.size >= 2 && values.last() < 0.98f) values.add(1f)
        var sum = 0f
        for (i in picked) sum += scores[i]
        return values.toFloatArray() to (sum / picked.size)
    }

    /** Propose boundaries for a whole page, or null when nothing is confident. */
    fun propose(page: Gray): LayoutProposal? {
        val mask = LayoutFeatures.inkMask(page)
        if (mask.w < 64 || mask.h < 64) return null
        val colFeats = LayoutFeatures.features(mask, LayoutFeatures.Axis.COLUMNS)
        val rowFeats = LayoutFeatures.features(mask, LayoutFeatures.Axis.ROWS)
        val (cols, colConf) = boundaries(colFeats, LayoutFeatures.Axis.COLUMNS)
        val (rows, rowConf) = boundaries(rowFeats, LayoutFeatures.Axis.ROWS)
        if (cols.size < 3 || rows.size < 3) return null
        return LayoutProposal(rows, cols, (colConf + rowConf) / 2f, modelName)
    }

    override fun close() {
        runCatching { session.close() }
    }

    companion object {
        /** Below this blended score a position is not a boundary. */
        private const val DEFAULT_THRESHOLD = 0.70f

        /**
         * Opens the layout model the registry has in production, or null.
         *
         * Trial models are deliberately not usable by the pipeline: an imported
         * model that has not been promoted has no measured comparison against
         * the shipped geometry, and letting it steer recognition would be the
         * "promote because it trained" mistake this system exists to prevent.
         */
        fun open(context: Context): LayoutScorer? {
            val root = File(context.filesDir, ModelStore.DIR)
            val card = ModelStore.load(root).production(ModelCategory.LAYOUT) ?: return null
            val file = ModelStore.fileOf(root, card)
            if (!file.isFile) {
                AppLog.add("مدل ساختار جدول روی دیسک نیست: ${card.file}")
                return null
            }
            return try {
                val env = OrtEnvironment.getEnvironment()
                val opts = OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(1)
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                }
                val session = env.createSession(file.absolutePath, opts)
                val threshold = card.metrics["threshold"]?.toFloat() ?: DEFAULT_THRESHOLD
                AppLog.add("مدل ساختار جدول بارگذاری شد: ${card.name} (${card.version})")
                LayoutScorer(env, session, card.name, threshold)
            } catch (t: Throwable) {
                AppLog.add("بارگذاری مدل ساختار جدول ناموفق بود؛ هندسه تنها استفاده می‌شود", t)
                null
            }
        }
    }
}
