package ir.atieh.formocr.backup

import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/** Untrusted archive extraction completes and verifies hashes before touching live data. */
internal object BackupArchive {
    fun unpack(input: InputStream, stage: File) {
            var total = 0L; var count = 0
            val seen = mutableSetOf<String>()
            ZipInputStream(input.buffered()).use { zip ->
                while(true) {
                    val entry = zip.nextEntry ?: break
                    if(entry.isDirectory) continue
                    require(++count <= 100000 && seen.add(entry.name)) { "Invalid ZIP entries" }
                    require(entry.name in setOf("manifest.json", "database.json", "settings.json") || entry.name.substringBefore('/') in setOf("files", "scans", "training", "logs"))
                    require(BackupPolicy.include(entry.name)) { "Sensitive/cache file refused" }
                    val file = BackupPolicy.target(stage, entry.name).apply { parentFile.mkdirs() }
                    file.outputStream().use { out -> val buffer = ByteArray(65536); while(true) {
                        val n = zip.read(buffer); if(n < 0) break
                        total += n; require(total <= 10L * 1024 * 1024 * 1024) { "پشتیبان بیش از ۱۰ گیگابایت است" }; out.write(buffer, 0, n)
                    } }
                    zip.closeEntry()
                }
            }
            val manifest = JSONObject(File(stage, "manifest.json").readText())
            require(manifest.getString("magic") == "formocr-full-backup" && manifest.getInt("schema") == 1)
            val entries = manifest.getJSONArray("entries")
            val listed = mutableSetOf("manifest.json")
            for(i in 0 until entries.length()) {
                val item = entries.getJSONObject(i); val path = item.getString("path")
                require(listed.add(path)); val file = BackupPolicy.target(stage, path)
                require(file.isFile && file.length() == item.getLong("bytes") && BackupPolicy.hash(file) == item.getString("sha256")) { "پشتیبان ناقص یا خراب است" }
            }
            require(listed == seen && setOf("database.json", "settings.json").all { it in listed })
    }
}
