package ir.atieh.formocr.pipeline.training

import ir.atieh.formocr.pipeline.PersianText

/** Which side of an experiment a sample lands on. */
enum class SplitName(val key: String, val labelFa: String) {
    TRAIN("train", "آموزش"),
    VALIDATION("validation", "اعتبارسنجی"),
    TEST("test", "آزمون")
}

data class SplitConfig(
    /**
     * Sample count that is *recommended* per category before its numbers are
     * trustworthy.
     *
     * This used to be a hard floor: below fifty samples of a category the button
     * that starts training refused.  That rule was wrong for this app.  The user
     * photographs one 38×11 form and gets 65 verified cells from a single
     * document — real, varied, hard examples — and the old floor told them to go
     * find forty-nine more before anything could be measured.  Data collection
     * is now never blocked; the number is reported as a recommendation and a run
     * that is smaller than it carries an explicit warning that its test numbers
     * are indicative, not proof.
     */
    val minReadiness: Int = 50,
    /** Share of *documents* (not samples) held out for validation. */
    val validationShare: Double = 0.15,
    /** Share of documents held out for the final test. */
    val testShare: Double = 0.15,
    val seed: Long = 20260714L
)

/**
 * Turns collected samples into train/validation/test splits.
 *
 * Three rules do the actual work, and each exists because of a specific way a
 * naive split lies:
 *
 *  1. **Only verified samples are used.**  A correction that was never
 *     confirmed is not ground truth; training on it teaches the model a guess.
 *  2. **The split is by document group, never by sample.**  Thirty-eight cells
 *     cut from one photograph share a pen, a page, a pressure and a lighting;
 *     splitting them across train and test measures memorisation and reports it
 *     as accuracy.  Every sample of one document goes to one side.
 *  3. **Duplicates are dropped before counting.**  The same crop saved twice, or
 *     the same transcript from the same page, would weight one example twice and
 *     inflate the readiness numbers the UI shows.
 *
 * The result is deterministic: the same samples and the same [SplitConfig.seed]
 * produce the same split, so a run can be reproduced from its manifest.
 */
object DatasetBuilder {

    data class Rejected(val id: Long, val reason: String)

    data class Duplicate(val id: Long, val keptId: Long, val reason: String)

    data class SplitSample(
        val sample: TrainingSample,
        val split: SplitName,
        /** The transcript the trainer will use. */
        val canonical: String
    )

    /**
     * How much verified data one category has.
     *
     * [ok] keeps its old meaning — "recommended amount collected" — because the
     * UI shows it as a target.  It no longer gates anything: see [Result.ready].
     */
    data class Readiness(val category: SampleCategory, val count: Int, val needed: Int) {
        val ok: Boolean get() = count >= needed
        val recommended: Boolean get() = ok
    }

    data class Result(
        val train: List<SplitSample>,
        val validation: List<SplitSample>,
        val test: List<SplitSample>,
        val rejected: List<Rejected>,
        val duplicates: List<Duplicate>,
        /** Distinct documents that survived validation. */
        val groups: Int,
        val byCategory: Map<SampleCategory, Int>,
        val readiness: List<Readiness>,
        val warnings: List<String>
    ) {
        val usable: List<SplitSample> get() = train + validation + test

        /**
         * Whether an *experimental* run may start.
         *
         * One verified sample is enough to try.  Whether the result may be
         * promoted is a different question, answered by the gate against
         * measured comparison — never by this flag.
         */
        val ready: Boolean get() = usable.isNotEmpty()

        /** True when any category has fewer samples than the recommendation. */
        val small: Boolean get() = byCategory.values.any { it < 50 } || groups < 5
        fun count(split: SplitName): Int = usable.count { it.split == split }
        fun categoryCount(split: SplitName, category: SampleCategory): Int =
            usable.count { it.split == split && it.sample.category == category }
    }

    fun build(
        samples: List<TrainingSample>,
        config: SplitConfig = SplitConfig(),
        /** Whether the crop file still exists; a missing file cannot be trained on. */
        hasImage: (TrainingSample) -> Boolean = { !it.imagePath.isNullOrBlank() }
    ): Result {
        val rejected = ArrayList<Rejected>()
        val duplicates = ArrayList<Duplicate>()
        val kept = ArrayList<Pair<TrainingSample, String>>()
        val byImage = HashMap<String, Long>()
        val byText = HashMap<String, Long>()

        for (s in samples.sortedBy { it.id }) {
            if (!s.verified) {
                rejected += Rejected(s.id, "تأییدنشده")
                continue
            }
            if (!hasImage(s)) {
                rejected += Rejected(s.id, "تصویر نمونه پیدا نشد")
                continue
            }
            val check = PersianNormalizer.check(s.text, s.category)
            if (!check.ok) {
                rejected += Rejected(s.id, check.problem ?: "نامعتبر")
                continue
            }
            // Same pixels: the same crop imported twice.
            if (s.contentHash.isNotBlank()) {
                val seen = byImage.putIfAbsent(s.contentHash, s.id)
                if (seen != null) {
                    duplicates += Duplicate(s.id, seen, "تصویر تکراری")
                    continue
                }
            }
            // Same transcript from the same document: a re-typed row.
            val textKey = s.groupId + "\u0000" + s.category.key + "\u0000" + check.canonical
            val seenText = byText.putIfAbsent(textKey, s.id)
            if (seenText != null) {
                duplicates += Duplicate(s.id, seenText, "متن تکراری در همان برگه")
                continue
            }
            kept += s to check.canonical
        }

        // ---- documents, not samples, are split -----------------------------
        val groups = kept.map { it.first.groupId }.distinct()
        val ordered = groups.sortedBy { stableOrder(it, config.seed) }
        val testGroups = HashSet<String>()
        val valGroups = HashSet<String>()
        if (ordered.size >= 3) {
            val testCount = maxOf(1, Math.round(ordered.size * config.testShare).toInt())
            val valCount = maxOf(1, Math.round(ordered.size * config.validationShare).toInt())
            // Always leave at least one document to train on.
            val useTest = minOf(testCount, ordered.size - 2).coerceAtLeast(1)
            val useVal = minOf(valCount, ordered.size - useTest - 1).coerceAtLeast(1)
            testGroups += ordered.takeLast(useTest)
            valGroups += ordered.dropLast(useTest).takeLast(useVal)
        }
        fun splitOf(groupId: String): SplitName = when (groupId) {
            in testGroups -> SplitName.TEST
            in valGroups -> SplitName.VALIDATION
            else -> SplitName.TRAIN
        }

        val splits = kept.map { (s, canonical) ->
            SplitSample(s, splitOf(s.groupId), canonical)
        }

        val warnings = ArrayList<String>()
        if (ordered.size < 3) {
            warnings += "برای جداکردن اعتبارسنجی و آزمون دست‌کم سه برگه (گروه) لازم است؛ " +
                "اکنون همهٔ نمونه‌ها در آموزش می‌مانند."
        }

        val byCategory = splits.groupingBy { it.sample.category }.eachCount()
        val readiness = SampleCategory.entries.map { c ->
            Readiness(c, byCategory[c] ?: 0, config.minReadiness)
        }
        // Small datasets are allowed to run; they are not allowed to look
        // certain.  The warning carries the real counts so nobody has to guess
        // whether a 0.97 was measured on 38 documents or on three.
        for ((category, count) in byCategory.toSortedMap(compareBy { it.key })) {
            if (count < config.minReadiness) {
                warnings += "دادهٔ «${category.labelFa}» کم است: " +
                    PersianText.toPersianDigits("$count") + " نمونه از " +
                    PersianText.toPersianDigits("${ordered.size}") + " برگه (پیشنهاد " +
                    PersianText.toPersianDigits("${config.minReadiness}") + "). اجرای آزمایشی آزاد است، " +
                    "ولی اعداد آزمون در این اندازه شاهد نیستند."
            }
        }
        if (ordered.size in 1..2 && splits.isNotEmpty()) {
            warnings += "با " + PersianText.toPersianDigits("${ordered.size}") +
                " برگه نمی‌توان آزمون مستقل ساخت؛ همهٔ نمونه‌ها در آموزش می‌مانند و هیچ عدد آزمونی " +
                "گزارش نمی‌شود."
        }
        for (mode in listOf(SplitName.VALIDATION, SplitName.TEST)) {
            val n = splits.count { it.split == mode }
            if (n == 0 && ordered.size >= 3) {
                warnings += "بخش ${mode.labelFa} خالی است؛ عددِ آن گزارش بی‌معنا خواهد بود."
            }
        }
        return Result(
            train = splits.filter { it.split == SplitName.TRAIN },
            validation = splits.filter { it.split == SplitName.VALIDATION },
            test = splits.filter { it.split == SplitName.TEST },
            rejected = rejected,
            duplicates = duplicates,
            groups = ordered.size,
            byCategory = byCategory,
            readiness = readiness,
            warnings = warnings
        )
    }

    /** Deterministic, seed-dependent order over group ids (no `Random` needed). */
    private fun stableOrder(groupId: String, seed: Long): Long {
        var h = seed xor 0x9E3779B97F4A7C15uL.toLong()
        for (c in groupId) {
            h = h xor c.code.toLong()
            h *= 0x100000001B3L
            h = h xor (h ushr 29)
        }
        return h
    }

    /** One-line summary for the diagnostics log and the UI. */
    fun describe(result: Result): String {
        val parts = ArrayList<String>()
        parts += "آموزش ${result.count(SplitName.TRAIN)}"
        parts += "اعتبارسنجی ${result.count(SplitName.VALIDATION)}"
        parts += "آزمون ${result.count(SplitName.TEST)}"
        parts += "گروه ${result.groups}"
        if (result.duplicates.isNotEmpty()) parts += "تکراری ${result.duplicates.size}"
        if (result.rejected.isNotEmpty()) parts += "ردشده ${result.rejected.size}"
        return parts.joinToString(" | ")
    }
}
