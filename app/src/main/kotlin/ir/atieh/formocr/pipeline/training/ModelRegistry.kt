package ir.atieh.formocr.pipeline.training

import java.io.File

/** Lifecycle of a model file on the device. */
enum class ModelStatus(val key: String, val labelFa: String) {
    /** Loaded and evaluated, not used for recognition yet. */
    TRIAL("trial", "آزمایشی"),

    /** The model the recogniser actually uses. */
    PRODUCTION("production", "در حال استفاده"),

    /** A former production model, kept so it can be restored. */
    ARCHIVED("archived", "بایگانی")
}

/**
 * Everything the app knows about one trained model.
 *
 * [metrics] holds the evaluation numbers produced by the training run
 * (`cer`, `wer`, `digits_exact`, `dates_exact`, `amounts_exact`, `text_exact`,
 * `test_samples`), and it is the *only* input to the promotion decision.  A
 * model is promoted because a number says so, never because it is newer.
 */
data class ModelCard(
    val id: String,
    val name: String,
    val category: ModelCategory,
    val version: String,
    val trainedAt: Long,
    val sampleCount: Int,
    val metrics: Map<String, Double>,
    /** File name inside the registry directory (not a path, not a Uri). */
    val file: String,
    /** Charset file for text models: one token per line, index 0 = blank. */
    val charsetFile: String? = null,
    val status: ModelStatus = ModelStatus.TRIAL,
    val notes: String? = null
) {
    val cer: Double? get() = metrics["cer"]
    val wer: Double? get() = metrics["wer"]
    val testSamples: Int get() = metrics["test_samples"]?.toInt() ?: 0

    fun toJson(): Map<String, Any?> = Json.obj(
        "id" to id,
        "name" to name,
        "category" to category.key,
        "version" to version,
        "trained_at" to trainedAt,
        "samples" to sampleCount,
        "metrics" to metrics,
        "file" to file,
        "charset" to charsetFile,
        "status" to status.key,
        "notes" to notes
    )

    companion object {
        fun fromJson(o: Map<*, *>): ModelCard? {
            val id = o.str("id") ?: return null
            val file = o.str("file") ?: return null
            val category = ModelCategory.of(o.str("category")) ?: return null
            val metrics = HashMap<String, Double>()
            o.obj("metrics").forEach { (k, v) ->
                val d = (v as? Number)?.toDouble()
                if (k != null && d != null) metrics[k.toString()] = d
            }
            return ModelCard(
                id = id,
                name = o.str("name") ?: id,
                category = category,
                version = o.str("version") ?: "0",
                trainedAt = o.long("trained_at") ?: 0L,
                sampleCount = o.int("samples") ?: 0,
                metrics = metrics,
                file = file,
                charsetFile = o.str("charset"),
                status = ModelStatus.entries.firstOrNull { it.key == o.str("status") } ?: ModelStatus.TRIAL,
                notes = o.str("notes")
            )
        }
    }
}

/** All installed models, newest first per category. */
data class RegistryState(val models: List<ModelCard> = emptyList()) {

    fun production(category: ModelCategory): ModelCard? =
        models.firstOrNull { it.category == category && it.status == ModelStatus.PRODUCTION }

    fun trial(category: ModelCategory): ModelCard? =
        models.filter { it.category == category && it.status == ModelStatus.TRIAL }
            .maxByOrNull { it.trainedAt }

    fun history(category: ModelCategory): List<ModelCard> =
        models.filter { it.category == category }.sortedByDescending { it.trainedAt }

    fun with(card: ModelCard): RegistryState {
        val out = models.filterNot { it.id == card.id }.toMutableList()
        out += card
        return RegistryState(out)
    }

    fun without(id: String): RegistryState = RegistryState(models.filterNot { it.id == id })

    fun toJson(): Map<String, Any?> = Json.obj(
        "schema" to 1,
        "models" to models.sortedBy { it.trainedAt }.map { it.toJson() }
    )

    companion object {
        fun fromJson(text: String): RegistryState {
            val root = Json.parseObjectOrEmpty(text)
            val models = root.list("models").mapNotNull { item ->
                (item as? Map<*, *>)?.let { ModelCard.fromJson(it) }
            }
            return RegistryState(models)
        }
    }
}

/**
 * The rule that stops a worse model from becoming the product.
 *
 * A candidate must be **measurably better on the held-out test split** and must
 * not lose ground anywhere else.  Both halves matter: a text model that gains
 * two CER points while breaking date reading is not an improvement — dates are
 * the field the accountants actually rely on.
 */
object PromotionGate {

    data class Config(
        /** Relative CER improvement required (0.02 = two percent better). */
        val minCerGain: Double = 0.02,
        /** Largest absolute drop allowed in any accuracy metric. */
        val maxAccuracyDrop: Double = 0.01,
        /** Test samples behind the numbers; fewer than this proves nothing. */
        val minTestSamples: Int = 30,
        /**
         * A CER worse than this is not "a bit behind" -- it is a model that
         * cannot read.  Promoting it because it happens to be the first one
         * would ship a broken reader in place of a working one.
         */
        val maxCer: Double = 0.5,

        /** Smallest layout metric gain that counts as an improvement. */
        val minLayoutGain: Double = 0.005
    )

    data class Decision(val promote: Boolean, val reasonsFa: List<String>, val notesFa: List<String>)

    /** Held-out documents a layout card must have been measured on. */
    private const val MIN_LAYOUT_TEST_DOCUMENTS = 3

    /** Accuracy metrics, where bigger is better. */
    private val ACCURACY_KEYS = listOf("digits_exact", "dates_exact", "amounts_exact", "text_exact", "codes_exact")

    fun decide(
        candidate: ModelCard,
        baseline: ModelCard?,
        config: Config = Config()
    ): Decision {
        if (candidate.category == ModelCategory.LAYOUT) return decideLayout(candidate, baseline, config)
        val reasons = ArrayList<String>()
        val notes = ArrayList<String>()

        val testSamples = candidate.metrics["test_samples"]?.toInt() ?: 0
        if (testSamples < config.minTestSamples) {
            reasons += "دادهٔ آزمون کافی نیست (${testSamples} نمونه؛ حداقل ${config.minTestSamples})."
        }
        val measured = candidate.cer
        if (measured == null) {
            reasons += "CER مدل نامعلوم است؛ ارزیابی انجام نشده."
            return Decision(false, reasons, notes)
        }
        if (measured > config.maxCer) {
            reasons += "CER مدل ${fmt(measured)} از سقف قابل‌استفاده " +
                "(${fmt(config.maxCer)}) بدتر است؛ این مدل هنوز خواننده نیست."
        }
        if (reasons.isNotEmpty()) return Decision(false, reasons, notes)
        val cer: Double = measured

        if (baseline == null) {
            notes += "هیچ مدل فعالی برای این دسته نبود؛ این نخستین مدل است و به‌عنوان مبنای مقایسه ثبت می‌شود."
            return Decision(true, reasons, notes)
        }

        val baseCer = baseline.cer ?: 0.0
        val gain = if (baseCer <= 0.0) 0.0 else (baseCer - cer) / baseCer
        if (gain < config.minCerGain) {
            reasons += "بهبود CER کافی نیست: " +
                "مبنا ${fmt(baseCer)}، نامزد ${fmt(cer)} (بهبود ${fmt(gain * 100)}٪، " +
                "حد لازم ${fmt(config.minCerGain * 100)}٪)."
        }
        for (key in ACCURACY_KEYS) {
            val a = candidate.metrics[key] ?: continue
            val b = baseline.metrics[key] ?: continue
            if (a < b - config.maxAccuracyDrop) {
                reasons += "${label(key)} افت کرد: از ${fmt(b)} به ${fmt(a)}."
            }
        }
        val cWer = candidate.wer
        val bWer = baseline.wer
        if (cWer != null && bWer != null && cWer > bWer + config.maxAccuracyDrop) {
            reasons += "WER بدتر شد: از ${fmt(bWer)} به ${fmt(cWer)}."
        }
        if (reasons.isEmpty()) {
            notes += "CER از ${fmt(baseCer)} به ${fmt(cer)} رسید و هیچ سنجهٔ دیگری افت نکرد."
        }
        return Decision(reasons.isEmpty(), reasons, notes)
    }

    /**
     * Layout metrics, where bigger is better.
     *
     * Text metrics are deliberately absent: a layout model has no transcript to
     * compare, and a CER on a card that never read a character would be a
     * number about nothing.  Keeping the two families separate is the point of
     * the category.
     */
    private val LAYOUT_KEYS = listOf("layout_rows_f1", "layout_cols_f1", "layout_cells", "layout_tables")

    /**
     * The promotion rule for a structural model.
     *
     * It must beat the *measured geometry* — not merely train — on at least one
     * boundary metric, and it may not lose on any of the four.  The baseline is
     * the previous production card when one exists; otherwise the trainer's own
     * projection-peak numbers from the same held-out pages (`baseline_*` keys).
     * If neither is present the model cannot be promoted at all: "improved"
     * without a comparison is an opinion.
     */
    private fun decideLayout(candidate: ModelCard, baseline: ModelCard?, config: Config): Decision {
        val reasons = ArrayList<String>()
        val notes = ArrayList<String>()
        val missing = LAYOUT_KEYS.filter { candidate.metrics[it] == null }
        if (missing.isNotEmpty()) {
            reasons += "سنجهٔ ساختار جدول ناقص است (${missing.joinToString("، ")})."
            return Decision(false, reasons, notes)
        }
        val docs = candidate.metrics["test_documents"]?.toInt() ?: 0

        fun baseOf(key: String): Double? =
            baseline?.metrics?.get(key) ?: candidate.metrics["baseline_$key"]

        val baseRows = baseOf("layout_rows_f1")
        val baseCols = baseOf("layout_cols_f1")
        if (baseRows == null || baseCols == null) {
            reasons += "مبنای مقایسه اندازه‌گیری نشده؛ ارتقای مدل ساختار بدون مقایسه مجاز نیست."
            return Decision(false, reasons, notes)
        }
        if (docs < MIN_LAYOUT_TEST_DOCUMENTS) {
            reasons += "برگه‌های آزمون کافی نیست (${docs} برگه؛ حداقل ${MIN_LAYOUT_TEST_DOCUMENTS}) — " +
                "با این تعداد، بهتر بودن یک تصادف است."
        }
        val cand = LAYOUT_KEYS.associateWith { candidate.metrics.getValue(it) }
        val rowsGain = cand.getValue("layout_rows_f1") - baseRows
        val colsGain = cand.getValue("layout_cols_f1") - baseCols
        if (rowsGain < -config.maxAccuracyDrop) {
            reasons += "دقت مرز ردیف افت کرد: از ${fmt(baseRows)} به ${fmt(cand.getValue("layout_rows_f1"))}."
        }
        if (colsGain < -config.maxAccuracyDrop) {
            reasons += "دقت مرز ستون افت کرد: از ${fmt(baseCols)} به ${fmt(cand.getValue("layout_cols_f1"))}."
        }
        for (key in listOf("layout_cells", "layout_tables")) {
            val b = baseOf(key) ?: continue
            val a = cand.getValue(key)
            if (a < b - config.maxAccuracyDrop) {
                reasons += "${label(key)} افت کرد: از ${fmt(b)} به ${fmt(a)}."
            }
        }
        if (rowsGain < config.minLayoutGain && colsGain < config.minLayoutGain) {
            reasons += "بهبود کافی نیست: مرز ردیف ${signed(rowsGain)}، مرز ستون ${signed(colsGain)} " +
                "(حد لازم ${signed(config.minLayoutGain)} در یکی از دو)."
        }
        if (reasons.isEmpty()) {
            notes += "ساختار جدول بهتر شد: ردیف ${signed(rowsGain)}، ستون ${signed(colsGain)} " +
                "روی ${docs} برگهٔ آزمون، بدون افت در سنجه‌های دیگر."
        }
        if (docs in MIN_LAYOUT_TEST_DOCUMENTS..(MIN_LAYOUT_TEST_DOCUMENTS * 3)) {
            notes += "این اندازه کوچک است؛ نتیجه معتبر ولی کم‌نمونه است."
        }
        return Decision(reasons.isEmpty(), reasons, notes)
    }

    private fun signed(v: Double): String =
        (if (v >= 0) "+" else "") + ir.atieh.formocr.pipeline.PersianText.toPersianDigits(
            String.format(java.util.Locale.US, "%.3f", v)
        )

    private fun label(key: String): String = when (key) {
        "digits_exact" -> "دقت کامل ارقام"
        "dates_exact" -> "دقت تاریخ"
        "amounts_exact" -> "دقت مبلغ"
        "text_exact" -> "دقت متن"
        "codes_exact" -> "دقت کد"
        "layout_rows_f1" -> "دقت مرز ردیف"
        "layout_cols_f1" -> "دقت مرز ستون"
        "layout_cells" -> "دقت محلی‌سازی خانه"
        "layout_tables" -> "دقت یافتن جدول"
        else -> key
    }

    private fun fmt(v: Double): String =
        ir.atieh.formocr.pipeline.PersianText.toPersianDigits(
            String.format(java.util.Locale.US, "%.3f", v)
        )
}

/** Outcomes of the two registry operations a user can trigger. */
sealed class PromotionOutcome {
    data class Promoted(val state: RegistryState, val card: ModelCard) : PromotionOutcome()
    data class Blocked(val decision: PromotionGate.Decision) : PromotionOutcome()
}

sealed class RollbackOutcome {
    data class RolledBack(val state: RegistryState, val card: ModelCard) : RollbackOutcome()
    data class Nothing(val messageFa: String) : RollbackOutcome()
}

/**
 * Registry operations as pure functions over [RegistryState].
 *
 * Persistence (copying files, writing JSON) lives in [ModelStore]; keeping the
 * decisions here means the promotion rule and the rollback rule are unit-tested
 * without a device, a file system or an ONNX session.
 */
object RegistryOps {

    fun install(state: RegistryState, card: ModelCard): RegistryState = state.with(card)

    /**
     * Promotes [id] only if [PromotionGate] accepts it against the model that is
     * currently in production for the same category.  The replaced model is
     * archived, not deleted: that archive *is* the rollback.
     */
    fun promote(
        state: RegistryState,
        id: String,
        config: PromotionGate.Config = PromotionGate.Config()
    ): PromotionOutcome {
        val candidate = state.models.firstOrNull { it.id == id }
            ?: return PromotionOutcome.Blocked(
                PromotionGate.Decision(false, listOf("مدل پیدا نشد."), emptyList())
            )
        val baseline = state.production(candidate.category)
        if (baseline?.id == candidate.id) {
            return PromotionOutcome.Blocked(
                PromotionGate.Decision(false, listOf("این مدل همین حالا در حال استفاده است."), emptyList())
            )
        }
        val decision = PromotionGate.decide(candidate, baseline, config)
        if (!decision.promote) return PromotionOutcome.Blocked(decision)

        val updated = state.models.map { m ->
            when {
                m.id == candidate.id -> m.copy(status = ModelStatus.PRODUCTION)
                m.category == candidate.category && m.status == ModelStatus.PRODUCTION ->
                    m.copy(status = ModelStatus.ARCHIVED)
                else -> m
            }
        }
        val promoted = updated.first { it.id == candidate.id }
        return PromotionOutcome.Promoted(RegistryState(updated), promoted)
    }

    /** Restores the most recent archived model of [category]. */
    fun rollback(state: RegistryState, category: ModelCategory): RollbackOutcome {
        val previous = state.models
            .filter { it.category == category && it.status == ModelStatus.ARCHIVED }
            .maxByOrNull { it.trainedAt }
            ?: return RollbackOutcome.Nothing("نسخهٔ قبلی‌ای برای بازگشت وجود ندارد.")
        val updated = state.models.map { m ->
            when {
                m.id == previous.id -> m.copy(status = ModelStatus.PRODUCTION)
                m.category == category && m.status == ModelStatus.PRODUCTION ->
                    m.copy(status = ModelStatus.ARCHIVED)
                else -> m
            }
        }
        return RollbackOutcome.RolledBack(RegistryState(updated), previous.copy(status = ModelStatus.PRODUCTION))
    }

    /** Removes a trial model (production models must be rolled back first). */
    fun discard(state: RegistryState, id: String): RegistryState? {
        val card = state.models.firstOrNull { it.id == id } ?: return null
        if (card.status == ModelStatus.PRODUCTION) return null
        return state.without(id)
    }
}

/** File side of the registry: one directory, one JSON index, model files. */
object ModelStore {

    const val DIR = "ocr_models"
    const val INDEX = "registry.json"

    fun indexFile(root: File): File = File(root, INDEX)

    fun load(root: File): RegistryState {
        val f = indexFile(root)
        if (!f.isFile) return RegistryState()
        return RegistryState.fromJson(runCatching { f.readText() }.getOrElse { "" })
    }

    fun save(root: File, state: RegistryState) {
        root.mkdirs()
        val tmp = File(root, "$INDEX.tmp")
        tmp.writeText(Json.write(state.toJson()))
        if (!tmp.renameTo(indexFile(root))) {
            tmp.copyTo(indexFile(root), overwrite = true)
            tmp.delete()
        }
    }

    fun fileOf(root: File, card: ModelCard): File = File(root, card.file)

    /**
     * Parses a `model_card.json` produced by the Python trainer.
     *
     * The trainer writes the metrics it measured; nothing here recomputes or
     * "improves" them.  A missing card or a broken one still yields a card, so
     * an imported file is listed as a trial model with no metrics rather than
     * disappearing silently — a model nobody can see is a model nobody can
     * evaluate.
     */
    fun fromCardText(text: String, fallbackName: String, now: Long = System.currentTimeMillis()): ModelCard {
        val parsed = Json.parseObjectOrEmpty(text)
        ModelCard.fromJson(parsed)?.let { return it }
        val name = parsed.str("name") ?: fallbackName
        val stamp = now
        return ModelCard(
            id = parsed.str("id") ?: ("local-" + stamp),
            name = name,
            category = ModelCategory.of(parsed.str("category")) ?: ModelCategory.TEXT,
            version = parsed.str("version") ?: "0",
            trainedAt = parsed.long("trained_at") ?: stamp,
            sampleCount = parsed.int("samples") ?: 0,
            metrics = emptyMap(),
            file = parsed.str("file") ?: "$fallbackName.onnx",
            charsetFile = parsed.str("charset"),
            notes = "کارت مدل خوانده نشد یا سنجه‌ای نداشت."
        )
    }

    /** Copies [onnx] and [charset] into the registry, returning the new state. */
    fun install(
        root: File,
        state: RegistryState,
        card: ModelCard,
        onnx: File,
        charset: File? = null
    ): RegistryState {
        root.mkdirs()
        val target = File(root, card.file)
        if (onnx.absolutePath != target.absolutePath) onnx.copyTo(target, overwrite = true)
        if (charset != null && card.charsetFile != null) {
            val cs = File(root, card.charsetFile)
            if (charset.absolutePath != cs.absolutePath) charset.copyTo(cs, overwrite = true)
        }
        val next = RegistryOps.install(state, card)
        save(root, next)
        return next
    }

    fun update(root: File, state: RegistryState): RegistryState {
        save(root, state)
        return state
    }
}
