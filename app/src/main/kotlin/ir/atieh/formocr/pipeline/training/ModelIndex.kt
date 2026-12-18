package ir.atieh.formocr.pipeline.training

import java.io.File
import java.security.MessageDigest

/**
 * The model catalogue the app checks for updates.
 *
 * Published by `.github/workflows/ocr-model-publish.yml` as the release asset
 * `model_index.json` on the `models-latest` tag.  The app never guesses a URL or
 * a version: it reads this file, compares versions, downloads the zip it names,
 * and verifies the SHA-256 the same file declares.  A model that is not listed
 * here cannot be installed by the updater at all.
 *
 * Shape (every field is validated, none is trusted):
 * ```json
 * {
 *   "schema": 1,
 *   "channel": "stable",
 *   "generated_at": 1765500000000,
 *   "models": [{
 *     "category": "text",
 *     "version": "2026.12.12-1015",
 *     "file": "formocr-text-2026.12.12-1015.zip",
 *     "url": "https://github.com/<owner>/<repo>/releases/download/models-latest/…zip",
 *     "sha256": "9f2c…",
 *     "size": 2140033,
 *     "trained_at": 1765499000000,
 *     "samples": 412,
 *     "metrics": {"cer": 0.031, "wer": 0.09, "test_samples": 38, "digits_exact": 0.97}
 *   }]
 * }
 * ```
 */
object ModelIndex {

    data class Entry(
        val category: ModelCategory,
        val version: String,
        val file: String,
        val url: String,
        val sha256: String,
        val size: Long,
        val trainedAt: Long,
        val samples: Int,
        val metrics: Map<String, Double>,
        val notes: String?
    ) {
        /** Refuse anything the installer could not possibly verify. */
        fun problems(): List<String> = buildList {
            if (version.isBlank()) add("نسخه در فهرست مدل‌ها خالی است.")
            val allowedUrl = try {
                ir.atieh.formocr.net.GitHubUrlPolicy.validate(url)
                true
            } catch (e: SecurityException) { false }
            if (!allowedUrl) add("نشانی دانلود مدل معتبر نیست (فقط https و میزبان‌های مجاز GitHub).")
            if (sha256.length != 64 || sha256.any { it !in "0123456789abcdefABCDEF" }) {
                add("اثر انگشت SHA-256 مدل در فهرست ناقص است؛ بدون آن دانلود تأیید نمی‌شود.")
            }
            // `size` here would be the size of the list being built — the implicit
            // receiver inside buildList wins — so this every-catalogue problem was
            // reported for every single entry. Qualify it.
            if (this@Entry.size <= 0) add("اندازهٔ فایل مدل در فهرست نامعتبر است.")
        }

        fun summaryFa(): String = buildString {
            append("نسخه ").append(version)
            metrics["cer"]?.let { append(" · CER ").append("%.2f%%".format(it * 100)) }
            metrics["test_samples"]?.let { append(" · ").append(it.toInt()).append(" نمونهٔ آزمون") }
            if (samples > 0) append(" · ").append(samples).append(" نمونهٔ آموزش")
        }
    }

    data class Catalogue(
        val schema: Int,
        val channel: String,
        val generatedAt: Long,
        val models: List<Entry>,
        val problems: List<String>
    ) {
        fun forCategory(category: ModelCategory): Entry? =
            models.filter { it.category == category }.maxByOrNull { it.trainedAt }
    }

    fun parse(text: String): Catalogue {
        val problems = ArrayList<String>()
        val root = runCatching { Json.parseObjectOrEmpty(text) }.getOrElse { e ->
            return Catalogue(0, "", 0, emptyList(), listOf("فهرست مدل‌ها خوانده نشد: ${e.message ?: "JSON نامعتبر"}"))
        }
        val schema = root.int("schema") ?: 0
        if (schema != 1) problems += "نسخهٔ فهرست مدل‌ها ($schema) با این برنامه نمی‌خواند."
        val entries = ArrayList<Entry>()
        for (item in root.list("models")) {
            val o = item as? Map<*, *> ?: continue
            val category = ModelCategory.of(o.str("category"))
            if (category == null) {
                problems += "دستهٔ ناشناخته در فهرست: ${o.str("category") ?: "—"}"
                continue
            }
            val metrics = HashMap<String, Double>()
            o.obj("metrics").forEach { (k, v) ->
                val d = (v as? Number)?.toDouble()
                if (k != null && d != null) metrics[k.toString()] = d
            }
            val entry = Entry(
                category = category,
                version = o.str("version").orEmpty(),
                file = o.str("file").orEmpty(),
                url = o.str("url").orEmpty(),
                sha256 = o.str("sha256").orEmpty().lowercase(),
                size = o.long("size") ?: 0L,
                trainedAt = o.long("trained_at") ?: 0L,
                samples = o.int("samples") ?: 0,
                metrics = metrics,
                notes = o.str("notes")
            )
            problems += entry.problems()
            entries += entry
        }
        if (entries.isEmpty()) problems += "فهرست مدل‌ها هیچ مدلی ندارد."
        return Catalogue(
            schema = schema,
            channel = root.str("channel") ?: "stable",
            generatedAt = root.long("generated_at") ?: 0L,
            models = entries,
            problems = problems
        )
    }

    /**
     * Is [candidate] newer than what is installed?
     *
     * Versions are the publisher's `yyyy.MM.dd-HHmm` strings, but nothing here
     * depends on that: the date is compared when both parse, and the string is
     * compared otherwise, so a weird-but-different version still counts as an
     * update instead of being silently ignored forever.
     */
    fun isNewer(candidate: Entry, installed: ModelCard?): Boolean {
        if (installed == null) return true
        if (installed.version == candidate.version) return false
        if (candidate.trainedAt > 0 && installed.trainedAt > 0) {
            return candidate.trainedAt > installed.trainedAt
        }
        return candidate.version > installed.version
    }
}

/**
 * One line about a model, for the screens that show "which model is running".
 *
 * Written here rather than in the UI because the same sentence appears in the
 * promotion result, the update result and the model list, and three hand-built
 * versions of it drift apart within one release.
 */
fun ModelCard.summaryFa(): String = buildString {
    append(name)
    append(" · نسخه ").append(version)
    metrics["cer"]?.let { append(" · CER ").append("%.2f%%".format(it * 100)) }
    metrics["test_samples"]?.let { append(" · ").append(it.toInt()).append(" نمونهٔ آزمون") }
    if (sampleCount > 0) append(" · ").append(sampleCount).append(" نمونهٔ آموزش")
}

/** SHA-256 of a file, in the lowercase hex the index uses. */
object Sha256 {
    fun of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered(64 * 1024).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun matches(file: File, expected: String): Boolean =
        expected.isNotBlank() && of(file).equals(expected.trim(), ignoreCase = true)
}
