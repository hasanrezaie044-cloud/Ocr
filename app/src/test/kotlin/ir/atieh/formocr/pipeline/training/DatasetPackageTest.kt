package ir.atieh.formocr.pipeline.training

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    private val faDigits = "۰۱۲۳۴۵۶۷۸۹"

    private fun fa(n: Int): String = n.toString().map { ch ->
        if (ch in '0'..'9') faDigits[ch - '0'] else ch
    }.joinToString("")

    /**
     * A transcript that is unique per row.
     *
     * The reader drops two samples with the same category, group and normalised
     * text — the same cell labelled twice — so a fixture that repeats one string
     * would be counted once and every count below would be wrong for the wrong
     * reason.  The row number is therefore inside the text, in Persian digits,
     * exactly as the app writes them.
     */
    private fun textFor(row: Row): String = when (row.category) {
        // A valid Jalali day: the normaliser rejects ۱۴۰۵/۰۲/۵۲, and a rejected
        // row is not a duplicate, it is a missing sample.
        "date" -> "۱۴۰۵/۰۲/" + fa((row.id % 28) + 1).padStart(2, '۰')
        "amount", "code", "digits" -> fa(100_000 + row.id * 7)
        else -> "اصفهان " + fa(row.id)
    }

    private fun datasetZip(
        rows: List<Row>,
        target: String = "text",
        extra: Map<String, ByteArray> = emptyMap(),
        declaredTrain: Int? = null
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
                            "train" to (declaredTrain ?: rows.count { it.split == "train" }),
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
                Json.writeCompact(
                    Json.obj(
                        "id" to r.id,
                        "file" to (r.fileOverride ?: "samples/${r.split}/${r.id}.png"),
                        "text" to textFor(r),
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
        // One document per row: the reader drops rows that repeat (group,
        // category, text), so a shared group would collapse distinct samples and
        // every expected count below would be wrong.
        repeat(train) { rows += Row(id++, "train", group = "doc-$id") }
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
        assertTrue(report.problems.toString(), report.problems.any { it.contains("به تصویری اشاره می‌کند که در بسته نیست") })
    }

    @Test
    fun `a document on both sides of the split is refused`() {
        // One photograph, two of its cells: row 5 stays in training, row 6 goes to
        // the test split.  That is the leak the reader must refuse.  The shared
        // group is taken from row 5 rather than guessed, because goodRows assigns
        // groups as it goes.
        val base = goodRows()
        val sharedGroup = base.first { it.id == 5 }.group
        val rows = base.map { if (it.id == 6) it.copy(split = "test", group = sharedGroup) else it }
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

    /**
     * The 1.13.1 exporter wrote pretty-printed JSON into `samples.jsonl`, so one
     * sample spanned fifteen lines.  Those files exist on users' phones; they
     * must still load, and the counts must be the same as for a compact file.
     */
    @Test
    fun `a pretty printed jsonl from 1_13_1 still loads`() {
        val rows = goodRows()
        val file = folder.newFile("pretty.zip")
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(Json.write(Json.obj("schema" to 1, "target" to "text")).toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("samples.jsonl"))
            val pretty = rows.joinToString("\n") { r ->
                Json.write( // the old, multi-line writer, on purpose
                    Json.obj(
                        "id" to r.id,
                        "file" to "samples/${r.split}/${r.id}.png",
                        "text" to textFor(r),
                        "category" to r.category,
                        "group" to r.group,
                        "split" to r.split
                    )
                )
            }
            zip.write((pretty + "\n").toByteArray())
            zip.closeEntry()
            for (r in rows) {
                zip.putNextEntry(ZipEntry("samples/${r.split}/${r.id}.png"))
                zip.write(png + r.id.toString().toByteArray())
                zip.closeEntry()
            }
        }
        val report = DatasetPackage.read(file)
        assertEquals(report.problems.toString(), 40, report.counts.train)
        assertEquals(6, report.counts.validation)
        assertTrue("a pretty-printed file must not be read as empty", report.imagesPresent > 0)
    }

    @Test
    fun `the compact writer puts one sample on one line`() {
        val line = Json.writeCompact(
            Json.obj("id" to 7, "text" to "اصفهان ۷", "split" to "train", "nested" to listOf(1, 2))
        )
        assertFalse(line, line.contains("\n"))
        assertEquals(line, Json.parse(line) as Map<*, *>, Json.parse(line))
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
        assertEquals("no text samples in a date-only set", 0, report.targets["text"] ?: 0)
    }

    @Test
    fun `manifest counters that disagree with the zip are reported`() {
        // The manifest says 99 training rows; the zip holds 40.  A dataset that
        // lies about its size is usually a half-finished export, and the number
        // the user is shown must come from the zip, not from the claim.
        val report = DatasetPackage.read(datasetZip(goodRows(), declaredTrain = 99))
        assertEquals(40, report.counts.train)
        assertTrue(report.warnings.toString(), report.warnings.any { it.contains("manifest می‌گوید") })
    }

    @Test
    fun `an entry name that would escape the directory is refused`() {
        // CodeQL flagged the model-unpack lane for writing `entry.name` to disk
        // without a sanitiser.  The name is attacker-controlled, so the check is
        // a rule, not one call site: `..`, an absolute name, or a path whose
        // canonical parent is not the target directory is refused outright, and
        // a nested name is flattened to its last component.
        val dir = folder.newFolder("unpack")
        assertEquals("weights.onnx", DatasetPackage.safeEntryName("model/weights.onnx", dir))
        assertEquals("weights.onnx", DatasetPackage.safeEntryName("weights.onnx", dir))
        // Flattening is what removes the classic attack: `../evil.onnx` becomes a
        // plain name inside the directory instead of a path that leaves it.
        assertEquals("evil.onnx", DatasetPackage.safeEntryName("../evil.onnx", dir))
        assertEquals("passwd", DatasetPackage.safeEntryName("/etc/passwd", dir))
        // What is left is refused, because the last component is not a file name.
        for (hostile in listOf("..", "a/..", "model/..", ".", "", "  ")) {
            assertNull("refused: $hostile", DatasetPackage.safeEntryName(hostile, dir))
        }
    }
}
