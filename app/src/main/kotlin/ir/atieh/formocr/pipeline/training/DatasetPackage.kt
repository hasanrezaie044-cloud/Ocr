package ir.atieh.formocr.pipeline.training

import java.io.File
import java.util.zip.ZipFile
import java.security.MessageDigest

/**
 * What a zip file actually is, decided before anybody tries to install it.
 *
 * ## The bug this file exists to end
 *
 * 1.13.1 had one import path: «نصب مدل». A dataset exported by the very same app
 * was handed to it, the installer unpacked all 65 PNGs, found no `.onnx`, and
 * threw `IllegalStateException: No .onnx file found in package`. The user was
 * told that a trainable dataset was a broken model; nothing in the flow told
 * them that training was the missing step, because the app had no dataset lane
 * at all.
 *
 * The two packages are different things and are now named as such:
 *
 * | package | marker | goes to |
 * |---|---|---|
 * | dataset | `manifest.json` with `schema`/`target` **and** `samples.jsonl` | dataset lane (`DatasetReport`) |
 * | model | a `.onnx` entry (+ optional `charset.txt`, `model_card.json`) | ONNX installer |
 *
 * Detection is by *content*, never by file name: a dataset zip and a model zip
 * are both `*.zip`, and users rename files.
 *
 * ## What "validated" means here
 *
 * Everything the trainer would otherwise discover on a laptop, twenty minutes
 * into a run, is checked on the phone and reported in Persian: the manifest
 * parses, `samples.jsonl` parses, every row points at a PNG that is really in
 * the zip, the transcript survives the same normaliser the trainer uses, the
 * split values are the three the trainer understands, no document appears in
 * two splits, and there is enough data to train at all.
 *
 * Pure JVM code (java.util.zip, no Android): the tests run in the unit-test job.
 */
object DatasetPackage {

    /** The trainer's own floors (`tools/training/train_text.py`). */
    const val MIN_TRAIN = 30
    const val MIN_VALIDATION = 5

    private val SPLITS = setOf("train", "validation", "test")

    enum class Kind { DATASET, MODEL, UNKNOWN }

    data class Row(
        val id: String,
        val file: String?,
        val text: String,
        val category: String,
        val group: String,
        val split: String
    )

    data class Counts(
        val train: Int,
        val validation: Int,
        val test: Int,
        val rejected: Int,
        val duplicates: Int
    )

    /**
     * The full verdict on a dataset zip.
     *
     * [problems] are hard failures (the trainer would refuse this file);
     * [warnings] are things that reduce what the numbers can prove. The split is
     * the same one the training centre already makes between "blocked" and
     * "small", and the UI shows both without hiding either.
     */
    data class Report(
        val file: String,
        val target: String,
        val targets: Map<String, Int>,
        val counts: Counts,
        val categories: Map<String, Int>,
        val splits: Map<String, Counts>,
        val groups: Int,
        val imagesPresent: Int,
        val imagesMissing: Int,
        val problems: List<String>,
        val warnings: List<String>,
        val manifest: Map<String, Any?>,
        val appVersion: String?
    ) {
        /** The trainer will accept this file. */
        val trainable: Boolean get() = problems.isEmpty()

        /** Trainable, but too small for the numbers to be evidence. */
        val small: Boolean
            get() = trainable && (counts.train < MIN_TRAIN || counts.validation < MIN_VALIDATION)

        /** One line for the log. */
        fun summaryFa(): String = buildString {
            append("هدف $target")
            append(" · آموزش ").append(counts.train)
            append(" · اعتبارسنجی ").append(counts.validation)
            append(" · آزمون ").append(counts.test)
            append(" · برگه ").append(groups)
            append(" · تصویر ").append(imagesPresent)
            if (imagesMissing > 0) append(" · تصویر گم‌شده ").append(imagesMissing)
        }
    }

    // ------------------------------------------------------------- detection

    /**
     * Reads only the zip's central directory: no entry is inflated.
     *
     * That matters: a 3 MB dataset with 400 PNGs should not be unpacked just to
     * tell the user that it is not a model.
     */
    fun sniff(file: File): Kind = runCatching {
        ZipFile(file).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toList()
            val hasOnnx = names.any { it.endsWith(".onnx", ignoreCase = true) }
            val hasManifest = names.any { it == "manifest.json" || it.endsWith("/manifest.json") }
            val hasJsonl = names.any { it == "samples.jsonl" || it.endsWith("/samples.jsonl") }
            when {
                hasOnnx -> Kind.MODEL
                hasManifest && hasJsonl -> Kind.DATASET
                // A dataset whose manifest is corrupt is still a dataset: the
                // samples file is the fingerprint of the exporter's format.
                hasJsonl && names.any { it.startsWith("samples/") } -> Kind.DATASET
                else -> Kind.UNKNOWN
            }
        }
    }.getOrDefault(Kind.UNKNOWN)

    /** Entry names in the zip, for the "what was in the package" log line. */
    fun entryNames(file: File, limit: Int = 12): List<String> = runCatching {
        ZipFile(file).use { zip -> zip.entries().asSequence().map { it.name }.take(limit).toList() }
    }.getOrDefault(emptyList())

    // ------------------------------------------------------------ extraction

    /**
     * A zip entry name that is safe to write flat into [into], or null.
     *
     * An entry name is attacker-controlled input: `..` would write outside the
     * temporary directory, and an absolute name would land anywhere the app can
     * write.  This mirrors `ModelUpdater.unpack` — flatten, refuse `..`, refuse
     * absolute names, and then require the canonical parent to *be* [into] — so
     * zip-slip is refused as a class rather than by one remembered check.
     */
    fun safeEntryName(raw: String, into: File): String? {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
        if (base.isBlank() || base == "." || base == "..") return null
        if (base.contains("..") || base.startsWith("/")) return null
        val target = File(into, base).canonicalFile
        return if (target.parentFile == into.canonicalFile) base else null
    }

    // --------------------------------------------------------------- reading

    fun read(file: File): Report {
        val problems = ArrayList<String>()
        val warnings = ArrayList<String>()
        var manifest: Map<String, Any?> = emptyMap()
        var rows = emptyList<Map<String, Any?>>()
        val entries = LinkedHashMap<String, ByteArray>()

        runCatching {
            ZipFile(file).use { zip ->
                val names = zip.entries().asSequence().filter { !it.isDirectory }.map { it.name }.toList()
                val manifestName = names.firstOrNull { it == "manifest.json" || it.endsWith("/manifest.json") }
                val jsonlName = names.firstOrNull { it == "samples.jsonl" || it.endsWith("/samples.jsonl") }
                if (manifestName == null) {
                    problems += "manifest.json در بسته نیست؛ این بستهٔ بستهٔ برون‌بری برنامه نیست."
                } else {
                    val text = zip.getInputStream(zip.getEntry(manifestName)).use {
                        it.readBytes().toString(Charsets.UTF_8)
                    }
                    manifest = runCatching { Json.parseObjectOrEmpty(text) }.getOrElse { e ->
                        problems += "manifest.json خوانده نشد: ${e.message ?: "ساختار نامعتبر"}"
                        emptyMap()
                    }
                }
                if (jsonlName == null) {
                    problems += "samples.jsonl در بسته نیست؛ بدون آن هیچ نمونه‌ای قابل شمارش نیست."
                } else {
                    val text = zip.getInputStream(zip.getEntry(jsonlName)).use {
                        it.readBytes().toString(Charsets.UTF_8)
                    }
                    // Not line-splitting: see Json.parseMany.  An export from
                    // 1.13.1 has one object spread over many lines, an export
                    // from 1.15.0 has one per line, and both must load.
                    rows = runCatching {
                        Json.parseMany(text).mapNotNull { it as? Map<String, Any?> }
                    }.getOrElse { t ->
                        problems += "samples.jsonl خوانده نشد: ${t.message ?: "ساختار نامعتبر"}"
                        emptyList()
                    }
                    if (rows.isEmpty()) problems += "samples.jsonl خالی است."
                }
                // Only the images the rows actually reference are read: a zip can
                // carry leftovers, and inflating them would be wasted work.
                val wanted = rows.mapNotNull { it.str("file") }.toSet()
                for (name in names) {
                    if (name in wanted) {
                        entries[name] = zip.getInputStream(zip.getEntry(name)).use { it.readBytes() }
                    }
                }
            }
        }.onFailure { t ->
            problems += "بستهٔ زیپ باز نشد: ${t.message ?: t.javaClass.simpleName}"
        }

        val samples = rows.map { r ->
            Row(
                id = (r["id"] ?: "").toString(),
                file = r.str("file"),
                text = r.str("text") ?: r.str("raw_text") ?: "",
                category = r.str("category") ?: "text",
                group = r.str("group") ?: r.str("group_id") ?: "unknown",
                split = r.str("split") ?: ""
            )
        }

        // ---- per-row validation -------------------------------------------
        var missingImages = 0
        var presentImages = 0
        val bySplit = HashMap<String, MutableList<Row>>().apply {
            SPLITS.forEach { put(it, ArrayList()) }
        }
        val groupSides = HashMap<String, MutableSet<String>>()
        val byImageHash = HashMap<String, String>()
        val byTextKey = HashSet<String>()
        var duplicates = 0
        var emptyText = 0
        var badCategory = 0

        for (s in samples) {
            val category = SampleCategory.of(s.category)
            if (category.key != s.category) badCategory++
            val check = PersianNormalizer.check(s.text, category)
            if (!check.ok) {
                emptyText++
                continue
            }
            val file = s.file
            if (file == null) {
                missingImages++
                continue
            }
            val bytes = entries[file]
            if (bytes == null || bytes.isEmpty()) {
                missingImages++
                continue
            }
            if (!isPng(bytes)) {
                warnings += "فایل ${file} واقعاً PNG نیست."
            }
            presentImages++
            val digest = sha256(bytes)
            val seen = byImageHash.putIfAbsent(digest, s.id)
            if (seen != null) {
                duplicates++
                continue
            }
            val key = s.group + "\u0000" + category.key + "\u0000" + check.canonical
            if (!byTextKey.add(key)) {
                duplicates++
                continue
            }
            if (s.split !in SPLITS) continue          // counted as a problem below
            bySplit[s.split]?.add(s)
            groupSides.getOrPut(s.group) { HashSet() }.add(s.split)
        }

        val badSplits = samples.count { it.split !in SPLITS }
        if (badSplits > 0) {
            problems += "بخش نامعتبر در ${badSplits} نمونه: مقدار split باید train، validation یا test باشد."
        }
        if (nonEmpty(problems) && samples.isEmpty()) return emptyReport(file, manifest, problems, warnings)

        val leaking = groupSides.filterValues { it.size > 1 }.keys
        if (leaking.isNotEmpty()) {
            problems += "برگه(های) ${leaking.take(3).joinToString("، ")} هم در آموزش و هم در آزمون آمده‌اند؛ " +
                "این کار عدد آزمون را دروغ می‌کند و آموزش‌دهنده بسته را رد می‌کند."
        }
        if (missingImages > 0) {
            problems += "$missingImages نمونه به تصویری اشاره می‌کند که در بسته نیست."
        }
        if (emptyText > 0) {
            warnings += "$emptyText نمونه متن خالی یا نامعتبر داشت و شمرده نشد."
        }
        if (badCategory > 0) {
            warnings += "$badCategory نمونه دستهٔ ناشناخته داشت و به «متن» نسبت داده شد."
        }

        val counts = Counts(
            train = bySplit["train"]?.size ?: 0,
            validation = bySplit["validation"]?.size ?: 0,
            test = bySplit["test"]?.size ?: 0,
            rejected = manifest.obj("counts").int("rejected") ?: 0,
            duplicates = duplicates
        )
        if (counts.train < MIN_TRAIN) {
            problems += "دادهٔ آموزش کافی نیست: ${counts.train} نمونه (کمینه $MIN_TRAIN). " +
                "در برنامه چند خانهٔ دیگر را برچسب بزنید و مجموعه را دوباره برون‌بری کنید."
        }
        if (counts.validation < MIN_VALIDATION) {
            problems += "دادهٔ اعتبارسنجی کافی نیست: ${counts.validation} نمونه (کمینه $MIN_VALIDATION)."
        }
        if (counts.test == 0) {
            warnings += "بخش آزمون خالی است؛ آموزش‌دهنده CER را روی اعتبارسنجی گزارش می‌کند " +
                "و دروازهٔ ارتقا مدل را نمی‌پذیرد."
        }

        // manifest counters vs what is really inside
        val declared = manifest.obj("counts")
        val declaredTrain = declared.int("train")
        if (declaredTrain != null && declaredTrain != counts.train) {
            warnings += "manifest می‌گوید ${declaredTrain} نمونهٔ آموزش، ولی در بسته ${counts.train} است."
        }

        val categories = bySplit.values.flatten().groupingBy { it.category }.eachCount()
        // Per-model counts: a category trains either the text model or the digit
        // model (PersianNormalizer owns that mapping), and the trainer needs to
        // know how much data each of the two would actually get.
        val targets = HashMap<String, Int>()
        for ((category, count) in categories) {
            val key = targetOf(category)
            targets[key] = (targets[key] ?: 0) + count
        }
        val declaredTarget = manifest.str("target") ?: "text"
        val declaredTargets = manifest.obj("targets")
        if (declaredTargets.isNotEmpty()) {
            for ((k, v) in declaredTargets) {
                val declaredCount = (v as? Number)?.toInt() ?: continue
                val real = targets[k] ?: 0
                if (declaredCount != real) {
                    warnings += "manifest برای هدف $k عدد ${declaredCount} می‌گوید، بسته ${real} دارد."
                }
            }
        }
        if ((targets[declaredTarget] ?: 0) == 0 && counts.train + counts.validation > 0) {
            warnings += "هدف اعلام‌شدهٔ بسته ($declaredTarget) هیچ نمونه‌ای ندارد؛ " +
                "آموزش‌دهنده باید با target دیگری اجرا شود."
        }

        val groups = bySplit.values.flatten().map { it.group }.distinct().size
        return Report(
            file = file.name,
            target = declaredTarget,
            targets = targets,
            counts = counts,
            categories = categories,
            splits = SPLITS.associateWith { split ->
                val rowsOfSplit = bySplit[split].orEmpty()
                Counts(
                    train = if (split == "train") rowsOfSplit.size else 0,
                    validation = if (split == "validation") rowsOfSplit.size else 0,
                    test = if (split == "test") rowsOfSplit.size else 0,
                    rejected = 0,
                    duplicates = 0
                )
            },
            groups = groups,
            imagesPresent = presentImages,
            imagesMissing = missingImages,
            problems = problems,
            warnings = warnings,
            manifest = manifest,
            appVersion = manifest.str("app_version")
        )
    }

    private fun emptyReport(
        file: File,
        manifest: Map<String, Any?>,
        problems: List<String>,
        warnings: List<String>
    ): Report = Report(
        file = file.name,
        target = manifest.str("target") ?: "text",
        targets = emptyMap(),
        counts = Counts(0, 0, 0, 0, 0),
        categories = emptyMap(),
        splits = emptyMap(),
        groups = 0,
        imagesPresent = 0,
        imagesMissing = 0,
        problems = problems,
        warnings = warnings,
        manifest = manifest,
        appVersion = manifest.str("app_version")
    )

    private fun nonEmpty(list: List<String>): Boolean = list.isNotEmpty()

    /** Which model a category trains (`PersianNormalizer`'s `target`). */
    fun targetOf(category: String): String =
        SampleCategory.of(category).target.key

    private fun isPng(bytes: ByteArray): Boolean =
        bytes.size > 8 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
