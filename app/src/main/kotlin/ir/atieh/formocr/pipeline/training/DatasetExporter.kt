package ir.atieh.formocr.pipeline.training

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Writes a collected dataset as a zip the trainer can read.
 *
 * The format is deliberately boring and explicit, because this file is the
 * contract between the phone and `tools/training/`:
 *
 * ```
 * manifest.json          counts, config, per-category readiness, split sizes
 * samples.jsonl         one JSON object per line: id, file, text, category,
 *                       group, split
 * samples/train/<id>.png
 * samples/validation/<id>.png
 * samples/test/<id>.png
 * README.txt            what this is, in Persian, for the person receiving it
 * ```
 *
 * Images are stored under their split, so a trainer that ignores the manifest
 * still cannot accidentally train on the test set.  The transcript written here
 * is the *canonical* one (see [PersianNormalizer]) — that is what the model must
 * learn to produce.
 *
 * JVM-testable on purpose: [bytesOf] supplies the pixels, so the tests use byte
 * arrays instead of a phone.
 */
object DatasetExporter {

    data class Summary(
        val manifest: Map<String, Any?>,
        val samples: Int,
        val zipBytes: Long
    )

    fun export(
        out: File,
        result: DatasetBuilder.Result,
        config: SplitConfig = SplitConfig(),
        appVersion: String = "",
        modelTarget: String? = null,
        createdAt: Long = System.currentTimeMillis(),
        bytesOf: (TrainingSample) -> ByteArray?
    ): Summary {
        // Which model this dataset should train, computed from its categories.
        //
        // Until 1.14.0 the manifest said `"target": "text"` unconditionally,
        // because the parameter defaulted and nobody passed it.  A dataset of
        // nothing but dates and amounts therefore declared itself as text data,
        // and the trainer — which trusts the field — was told to build the wrong
        // model.  The counts are now derived from the samples, and both the
        // single recommendation (`target`) and the full picture (`targets`) are
        // written.
        val targets = result.usable
            .groupingBy { it.sample.category.target.key }
            .eachCount()
        val chosen = modelTarget?.takeIf { it.isNotBlank() }
            ?: targets.maxByOrNull { it.value }?.key
            ?: "text"
        val declared = Json.obj(
            "schema" to 1,
            "created_at" to createdAt,
            "app_version" to appVersion,
            "target" to chosen,
            "targets" to targets,
            "seed" to config.seed,
            "config" to Json.obj(
                "min_readiness" to config.minReadiness,
                "validation_share" to config.validationShare,
                "test_share" to config.testShare
            ),
            "groups" to result.groups,
            "counts" to Json.obj(
                "train" to result.train.size,
                "validation" to result.validation.size,
                "test" to result.test.size,
                "rejected" to result.rejected.size,
                "duplicates" to result.duplicates.size
            ),
            "categories" to result.readiness.map {
                Json.obj("category" to it.category.key, "count" to it.count, "needed" to it.needed)
            },
            "warnings" to result.warnings
        )

        var written = 0
        var missing = 0
        val lines = ArrayList<String>()
        out.parentFile?.mkdirs()
        ZipOutputStream(out.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(Json.write(declared).toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            zip.putNextEntry(ZipEntry("README.txt"))
            zip.write(readme(result).toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            for (s in result.usable) {
                val bytes = bytesOf(s.sample)
                if (bytes == null) {
                    missing++
                    lines += Json.writeCompact(entry(s, file = null))
                    continue
                }
                val name = "samples/${s.split.key}/${s.sample.id}.png"
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
                lines += Json.writeCompact(entry(s, file = name))
                written++
            }

            zip.putNextEntry(ZipEntry("samples.jsonl"))
            zip.write((lines.joinToString("\n") + "\n").toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }

        val manifest = declared.toMutableMap()
        manifest["written"] = written
        manifest["missing_images"] = missing
        return Summary(manifest, written, out.length())
    }

    private fun entry(s: DatasetBuilder.SplitSample, file: String?): Map<String, Any?> = Json.obj(
        "id" to s.sample.id,
        "file" to file,
        "text" to s.canonical,
        "raw_text" to s.sample.text,
        "category" to s.sample.category.key,
        "group" to s.sample.groupId,
        "split" to s.split.key
    )

    private fun readme(result: DatasetBuilder.Result): String = buildString {
        appendLine("فرم‌خوان آتیه — مجموعهٔ آموزش OCR")
        appendLine("=====================================")
        appendLine()
        appendLine("این بستهٔ زیپ، نمونه‌های تأییدشدهٔ انسانی است که در برنامه جمع‌آوری شده است.")
        appendLine("هیچ تصویری از این دستگاه خارج نشده مگر همین لحظه که خودتان آن را برون‌بری کردید.")
        appendLine()
        appendLine("ساختار:")
        appendLine("  manifest.json   شمارش‌ها، تنظیمات و هشدارها")
        appendLine("  samples.jsonl   هر خط یک نمونه: شناسه، فایل، متن صحیح، دسته، برگه، بخش")
        appendLine("  samples/<split>/<id>.png   برش تصویر نمونه")
        appendLine()
        appendLine("آموزش، اعتبارسنجی و آزمون بر اساس «برگه» (گروه) جدا شده‌اند:")
        appendLine("  آموزش ${result.train.size} | اعتبارسنجی ${result.validation.size} | آزمون ${result.test.size}")
        appendLine("  برگه‌ها ${result.groups}")
        if (result.warnings.isNotEmpty()) {
            appendLine()
            appendLine("هشدارها:")
            result.warnings.forEach { appendLine("  - $it") }
        }
        appendLine()
        appendLine("برای آموزش:  python tools/training/train_text.py --dataset <این فایل> --target <هدف>")
        appendLine("  هدف پیشنهادی این بسته: " + (result.usable.groupingBy { it.sample.category.target.key }
            .eachCount().maxByOrNull { it.value }?.key ?: "text"))
        appendLine()
        appendLine("این بسته یک «مجموعهٔ آموزش» است، نه مدل. مدل ساخته‌شده بستهٔ جداگانه‌ای است")
        appendLine("(model.onnx + charset.txt + model_card.json) که از مسیر «نصب مدل» نصب می‌شود.")
    }
}
