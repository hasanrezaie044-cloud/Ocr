package ir.atieh.formocr.backup

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackupArchiveTest {
    @get:Rule val temp = TemporaryFolder()
    private fun archive(changed: Boolean = false, extra: Pair<String, String>? = null): ByteArray {
        val data = linkedMapOf("database.json" to "{}", "settings.json" to "{}", "files/pages/a.jpg" to "image")
        val entries = JSONArray()
        for((path, text) in data) {
            val file = temp.newFile().apply { writeText(text) }
            entries.put(JSONObject().put("path", path).put("bytes", file.length()).put("sha256", BackupPolicy.hash(file)))
        }
        data["manifest.json"] = JSONObject().put("magic", "formocr-full-backup").put("schema", 1).put("entries", entries).toString()
        if(changed) data["files/pages/a.jpg"] = "wrong"
        extra?.let { data[it.first] = it.second }
        return ByteArrayOutputStream().also { bytes -> ZipOutputStream(bytes).use { zip ->
            for((path, text) in data) { zip.putNextEntry(ZipEntry(path)); zip.write(text.toByteArray()); zip.closeEntry() }
        } }.toByteArray()
    }
    @Test fun roundTripPreservesNestedFileBytes() {
        val stage = temp.newFolder()
        BackupArchive.unpack(ByteArrayInputStream(archive()), stage)
        assertEquals("image", File(stage, "files/pages/a.jpg").readText())
    }
    @Test fun rejectsModifiedPayload() { rejects(archive(changed = true)) }
    @Test fun rejectsUnlistedPayload() { rejects(archive(extra = "files/unlisted" to "bad")) }
    @Test fun rejectsSensitivePayload() { rejects(archive(extra = "files/token.json" to "bad")) }
    @Test fun rejectsTraversalPayload() { rejects(archive(extra = "files/../../escaped" to "bad")) }
    private fun rejects(bytes: ByteArray) {
        try { BackupArchive.unpack(ByteArrayInputStream(bytes), temp.newFolder()); fail("Accepted unsafe archive") }
        catch (_: IllegalArgumentException) { }
    }
}
