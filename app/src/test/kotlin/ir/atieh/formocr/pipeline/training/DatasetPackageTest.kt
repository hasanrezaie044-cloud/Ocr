package ir.atieh.formocr.pipeline.training

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The dataset lane: what the phone must be able to say about a zip before
 * anything is trained on it — and before anything is installed.
 *
 * These tests encode the 1.13.1 failure directly: a dataset exported by the app
 * was handed to the ONNX installer and produced "No .onnx file found in package".
 * The first test here is the one that says that can no longer happen, and the
 * rest are the reasons a dataset is refused *as a dataset*.
 */
class DatasetPackageTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val png = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52, 0, 0, 0, 1, 0, 0, 0, 1
    )

    private data class Row(
        val id: Int,
        val split: String,
        val text: String = "اصفهان",
        val category: String = "text",
        val group: String = "doc-1",
        val image: Boolean = true,
        val fileOverride: String? = null
    )

    private fun datasetZip(
        rows: List<Row>,
        target: String = "text",
        extra: Map<String, ByteArray> = emptyMap()
    ): File {
        val file = folder.newFile("dataset-${System.nanoTime()}.zip")
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(
                Json.write(
                    Json.obj(
                        "schema" to 1,
                        "target" to target,
                        "targets" to mapOf("text" to rows.count { it.category == "text" }),
                        "app_version" to "1.14.0",
                        "counts" to Json.obj(
                            "train" to rows.count { it.split == "train" },
                            "validation" to rows.count { it.split == "validation" },
                            "test" to rows.count { it.split == "test" },
                            "rejected" to 0,
                            "duplicates" to 0
                        )
                    )
                ).toByteArray()
            )
            zip.closeEntry()
            val lines = rows.joinToString("\n") { r ->
                Json.write(
                    Json.obj(
                        "id" to r.id,
                        "file" to (r.fileOverride ?: "samples/${r.split}/${r.id}.png"),
                        "text" to r.text,
                        "category" to r.category,
                        "group" to r.group,
                        "split" to r.split
                    )
                )
            } + "\n"
            zip.putNextEntry(ZipEntry("samples.jsonl"))
            zip.write(lines.toByteArray())
            zip.closeEntry()
            for (r in rows) {
                if (!r.image) continue
                zip.putNextEntry(ZipEntry("samples/${r.split}/${r.id}.png"))
                // Unique bytes per row: the reader drops duplicate images on
                // purpose (same crop saved twice), so identical fixtures would
                // silently collapse the counts under test.
                zip.write(png + r.id.toString().toByteArray())
                zip.closeEntry()
            }
            for ((name, bytes) in extra) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return file
    }

    private fun goodRows(train: Int = 40, validation: Int = 6, test: Int = 6): List<Row> {
        var id = 1
        val rows = ArrayList<Row>()
        repeat(train) { rows += Row(id++, "train", group = "doc-${(id % 5)}") }
        repeat(validation) { rows += Row(id++, "validation", group = "doc-v$it") }
        repeat(test) { rows += Row(id++, "test", group = "doc-t$it") }
        return rows
    }

    @Test
    fun `a dataset zip is a dataset and an onnx zip is a model`() {
        val dataset = datasetZip(goodRows())
        assertEquals(DatasetPackage.Kind.DATASET, DatasetPackage.sniff(dataset))

        val model = folder.newFile("model.zip")
        ZipOutputStream(model.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("model.onnx"))
            zip.write(ByteArray(2048))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("charset.txt"))
            zip.write("<blank>\nا\nب\n".toByteArray())
            zip.closeEntry()
        }
        assertEquals(DatasetPackage.Kind.MODEL, DatasetPackage.sniff(model))
    }

    @Test
    fun `an empty zip is neither`() {
        val file = folder.newFile("mystery.zip")
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("notes.txt"))
            zip.write("hello".toByteArray())
            zip.closeEntry()
        }
        assertEquals(DatasetPackage.Kind.UNKNOWN, DatasetPackage.sniff(file))
    }

    @Test
    fun `a complete dataset is trainable and counted`() {
        val report = DatasetPackage.read(datasetZip(goodRows()))
        assertTrue(report.problems.toString(), report.trainable)
        assertEquals(40, report.counts.train)
        assertEquals(6, report.counts.validation)
        assertEquals(6, report.counts.test)
        assertTrue(report.groups >= 3)
        assertEquals(52, report.imagesPresent)
        assertEquals(0, report.imagesMissing)
        assertFalse(report.small)
    }

    @Test
    fun `an image that is not in the zip is a hard problem`() {
        val rows = goodRows().map { if (it.id == 1) it.copy(image = false) else it }
        val report = DatasetPackage.read(datasetZip(rows))
        assertFalse(report.trainable)
        assertTrue(report.problems.any { it.contains("تصویری که در بسته نیست") })
    }

    @Test
    fun `a document on both sides of the split is refused`() {
        val rows = goodRows().map { if (it.id == 6) it.copy(split = "test") else it }
        val report = DatasetPackage.read(datasetZip(rows))
        assertFalse(report.trainable)
        assertTrue(report.problems.any { it.contains("آموزش و هم در آزمون") })
    }

    @Test
    fun `a dataset below the trainer's floor is refused with the counts`() {
        val report = DatasetPackage.read(datasetZip(goodRows(train = 4, validation = 1, test = 1)))
        assertFalse(report.trainable)
        assertTrue(report.problems.any { it.contains("دادهٔ آموزش کافی نیست") })
        assertTrue(report.problems.any { it.contains("اعتبارسنجی") })
    }

    @Test
    fun `a missing manifest is a problem, not a crash`() {
        val file = folder.newFile("no-manifest.zip")
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("samples.jsonl"))
            zip.write("{\"id\":1,\"file\":\"samples/train/1.png\",\"text\":\"الف\",\"category\":\"text\",\"group\":\"d\",\"split\":\"train\"}\n".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("samples/train/1.png"))
            zip.write(png)
            zip.closeEntry()
        }
        val report = DatasetPackage.read(file)
        assertFalse(report.trainable)
        assertTrue(report.problems.any { it.contains("manifest.json") })
    }

    @Test
    fun `digits categories are counted against the digit model`() {
        val rows = goodRows().map { it.copy(text = "۱۴۰۵/۰۷/۰۵", category = "date") }
        val report = DatasetPackage.read(datasetZip(rows, target = "digits"))
        assertEquals(52, report.targets["digits"])
        assertEquals(0, report.targets["text"])
    }

    @Test
    fun `manifest counters that disagree with the zip are reported`() {
        val rows = goodRows()
        val report = DatasetPackage.read(datasetZip(rows))
        assertTrue(report.trainable)
        // The fixture declares the true numbers; drop the declaration and check
        // that a lie is caught instead.
        val lying = folder.newFile("lying.zip")
        datasetZip(rows).inputStream().use { input ->
            java.util.zip.ZipInputStream(input).use { zip ->
                ZipOutputStream(lying.outputStream()).use { out ->
                    var entry = zip.nextEntry
                    while (entry != null) {
                        out.putNextEntry(ZipEntry(entry.name))
                        if (entry.name == "manifest.json") {
                            out.write(
                                Json.write(
                                    Json.obj(
                                        "schema" to 1,
                                        "target" to "text",
                                        "counts" to Json.obj("train" to 99)
                                    )
                                ).toByteArray()
                            )
                        } else {
                            zip.copyTo(out)
                        }
                        out.closeEntry()
                        zip.closeEntry()
                        entry = zip.nextEntry
                    }
                }
            }
        }
        val lyingReport = DatasetPackage.read(lying)
        assertTrue(lyingReport.warnings.any { it.contains("manifest می‌گوید") })
    }
}
