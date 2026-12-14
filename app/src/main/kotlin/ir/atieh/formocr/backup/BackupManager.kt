package ir.atieh.formocr.backup

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import ir.atieh.formocr.FormOcrApp
import ir.atieh.formocr.export.Exporter
import ir.atieh.formocr.export.Hocr
import ir.atieh.formocr.pipeline.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** All backup I/O is off the main thread and independent of scanner/geometry code. */
class BackupManager(private val app: FormOcrApp) {
    private val destination = BackupDestination(app)
    private val mutex = Mutex()
    private val state get() = app.getSharedPreferences("backup_state", Context.MODE_PRIVATE)
    private fun stamp(pattern: String) = SimpleDateFormat(pattern, Locale.US).format(Date())
    suspend fun initialize() = withContext(Dispatchers.IO) { destination.initialize() }
    fun location(): String = runCatching { destination.description() }.getOrElse { it.message ?: "مسیر در دسترس نیست" }
    suspend fun select(uri: Uri) = withContext(Dispatchers.IO) { destination.select(uri); destination.initialize() }
    fun folderUri(): Uri = destination.root().uri
    suspend fun shareUri(): Uri {
        val uri = available().firstOrNull()?.second ?: error("ابتدا یک پشتیبان ایجاد کنید")
        return if(uri.scheme == "file") androidx.core.content.FileProvider.getUriForFile(app,
            "${app.packageName}.fileprovider", File(uri.path ?: error("مسیر نامعتبر"))) else uri
    }
    suspend fun available(): List<Pair<String, Uri>> = withContext(Dispatchers.IO) {
        destination.folder("backups").listFiles().filter { it.name?.endsWith(".zip") == true }
            .sortedByDescending { it.name }.map { (it.name ?: "backup.zip") to it.uri }
    }
    suspend fun syncScans() = withContext(Dispatchers.IO) { mutex.withLock { exportScans(false) } }
    private suspend fun exportScans(force: Boolean): Int {
        var exported = 0
        val dao = app.database.formDao()
        val scans = destination.folder("scans")
        val local = File(app.filesDir, "backup_exports").apply { mkdirs() }
        for (record in dao.allRecords()) {
            val date = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date(record.capturedAt))
            val name = "scan_${date}_${record.id}"
            if (!force && scans.findFile("$name.hocr.html") != null) continue
            val image = record.imagePath?.let { File(File(app.filesDir, "pages"), it) }
                ?.takeIf { it.isFile } ?: continue
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(image.absolutePath, bounds)
            require(bounds.outWidth > 0 && bounds.outHeight > 0)
            val page = ImageLoader.fromFile(image)?.gray ?: error("تصویر اسکن ${record.id} خوانده نشد")
            val cells = dao.cells(record.id)
            // Export only: no OCR, grid, camera or scanner entry point is called.
            val outputs = mutableListOf<File>()
            fun output(suffix: String, write: (java.io.OutputStream) -> Unit) {
                val file = File(local, "$name$suffix")
                file.outputStream().use(write)
                outputs += file
            }
            image.copyTo(File(local, "${name}_original.jpg"), overwrite = true).also { outputs += it }
            output(".csv") { Exporter.writeCsv(record, cells, it) }
            output(".xlsx") { Exporter.writeXlsx(record, cells, it) }
            output(".pdf") { Exporter.writePdf(record, cells, page.w, page.h, it, File(app.filesDir, "pages")) }
            val bw = Enhancer.present(page, ScanMode.BLACK_WHITE)
            val bwFile = ImageLoader.saveJpeg(app, bw, "${name}_bw.jpg")
            try { bwFile.copyTo(File(local, "${name}_bw.jpg"), true).also { outputs += it } }
            finally { bwFile.delete() }
            // hOCR geometry is in the stored file's original dimensions.
            val hocr = Hocr.build(listOf(Hocr.fromCells(cells, bounds.outWidth, bounds.outHeight, "${name}_original.jpg")))
            File(local, "$name.hocr.html").writeText(hocr)
            for (file in outputs) destination.write(scans, file.name, file)
            // Last file acts as the complete-export marker; failures retry on next sync.
            destination.write(scans, "$name.hocr.html", File(local, "$name.hocr.html"))
            exported++
        }
        return exported
    }
    suspend fun daily() = withContext(Dispatchers.IO) {
        if (state.getString("last_daily", "") != stamp("yyyy-MM-dd")) create()
    }
    private fun settings(): JSONObject {
        val result = JSONObject()
        val folder = File(app.applicationInfo.dataDir, "shared_prefs")
        for (file in folder.listFiles().orEmpty().filter { it.extension == "xml" }) {
            val name = file.nameWithoutExtension
            if (!BackupPolicy.include(name) || name == "backup_state") continue
            val values = JSONObject()
            for ((key, value) in app.getSharedPreferences(name, Context.MODE_PRIVATE).all) {
                if (!BackupPolicy.safeKey(key)) continue
                val type = when(value) { is Boolean -> "boolean"; is Int -> "int"; is Long -> "long"; is Float -> "float"; is Set<*> -> "set"; is String -> "string"; else -> continue }
                values.put(key, JSONObject().put("type", type).put("value", if(value is Set<*>) JSONArray(value.toList()) else value))
            }
            result.put(name, values)
        }
        return result
    }
    private fun validateSettings(json: JSONObject) {
        for(name in json.keys()) {
            require(BackupPolicy.include(name) && name != "backup_state" && name.matches(Regex("[A-Za-z0-9_.-]+")))
            val values = json.getJSONObject(name)
            for(key in values.keys()) {
                require(BackupPolicy.safeKey(key))
                val value = values.getJSONObject(key)
                when(value.getString("type")) {
                    "boolean" -> value.getBoolean("value")
                    "int" -> value.getInt("value")
                    "long" -> value.getLong("value")
                    "float" -> require(value.getDouble("value").toFloat().isFinite())
                    "string" -> value.getString("value")
                    "set" -> { val array = value.getJSONArray("value"); for(i in 0 until array.length()) array.getString(i) }
                    else -> error("Invalid preference type")
                }
            }
        }
    }
    private fun applySettings(json: JSONObject) {
        validateSettings(json)
        val names = settings().keys().asSequence().toSet() + json.keys().asSequence().toSet()
        for (name in names) {
            require(BackupPolicy.include(name) && name != "backup_state" && name.matches(Regex("[A-Za-z0-9_.-]+")))
            val prefs = app.getSharedPreferences(name, Context.MODE_PRIVATE)
            val editor = prefs.edit()
            for(key in prefs.all.keys.filter { BackupPolicy.safeKey(it) }) editor.remove(key)
            val values = json.optJSONObject(name) ?: JSONObject()
            for (key in values.keys()) {
                require(BackupPolicy.safeKey(key))
                val value = values.getJSONObject(key)
                when(value.getString("type")) {
                    "boolean" -> editor.putBoolean(key, value.getBoolean("value"))
                    "int" -> editor.putInt(key, value.getInt("value"))
                    "long" -> editor.putLong(key, value.getLong("value"))
                    "float" -> editor.putFloat(key, value.getDouble("value").toFloat())
                    "string" -> editor.putString(key, value.getString("value"))
                    "set" -> { val array = value.getJSONArray("value"); editor.putStringSet(key, (0 until array.length()).map { array.getString(it) }.toSet()) }
                    else -> error("Invalid preference type")
                }
            }
            check(editor.commit()) { "ذخیرهٔ تنظیمات ناموفق بود" }
        }
    }
    private fun copyAssets(path: String, root: File) {
        val children = app.assets.list(path).orEmpty()
        if(children.isEmpty()) {
            val file = File(root, path).apply { parentFile?.mkdirs() }
            app.assets.open(path).use { input -> file.outputStream().use { input.copyTo(it) } }
        } else for(child in children) copyAssets("$path/$child", root)
    }
    private fun copyTree(source: File, target: File, relative: String = "") {
        if(!source.exists()) return
        if (relative.isNotEmpty() && !BackupPolicy.include(relative)) return
        require(source.canonicalPath.startsWith(app.filesDir.canonicalPath + "/") || source.canonicalFile == app.filesDir.canonicalFile)
        if(source.isDirectory) for(file in source.listFiles().orEmpty()) copyTree(file, File(target, file.name), "$relative/${file.name}".trimStart('/'))
        else { target.parentFile?.mkdirs(); source.copyTo(target, true) }
    }
    private fun mirrorDocument(source: androidx.documentfile.provider.DocumentFile, target: File) {
        for(child in source.listFiles()) {
            val name = child.name ?: continue
            if (!BackupPolicy.include(name)) continue
            val file = BackupPolicy.target(target, name)
            if(child.isDirectory) { file.mkdirs(); mirrorDocument(child, file) }
            else { file.parentFile?.mkdirs(); app.contentResolver.openInputStream(child.uri)?.use { input -> file.outputStream().use { input.copyTo(it) } } ?: error("خواندن پشتیبان قبلی ناموفق") }
        }
    }
    suspend fun create(): Uri = withContext(Dispatchers.IO) { mutex.withLock {
        destination.initialize()
        exportScans(true)
        val stage = File(app.cacheDir, "backup-stage-${UUID.randomUUID()}").apply { mkdirs() }
        val zip = File(app.cacheDir, "backup-${UUID.randomUUID()}.zip")
        try {
            copyAssets("models", File(stage, "training"))
            copyAssets("tessdata", File(stage, "training"))
            // Runtime-trained/imported models and datasets are included with their exact paths in files/.
            for(file in app.filesDir.walkTopDown().filter { it.isFile && BackupPolicy.include(it.relativeTo(app.filesDir).invariantSeparatorsPath) && it.extension in setOf("onnx", "traineddata", "zip") }) {
                val target = File(stage, "training/runtime/" + file.relativeTo(app.filesDir).invariantSeparatorsPath)
                target.parentFile.mkdirs(); file.copyTo(target, true)
            }
            val db = app.database.withTransaction {
                val snapshot = BackupDatabase.snapshot(app.database.openHelper.writableDatabase)
                copyTree(app.filesDir, File(stage, "files"))
                snapshot
            }
            File(stage, "database.json").writeText(db.toString())
            File(stage, "settings.json").writeText(settings().toString())
            mirrorDocument(destination.folder("scans"), File(stage, "scans"))
            val logs = File(stage, "logs").apply { mkdirs() }
            for(file in app.filesDir.listFiles().orEmpty().filter { it.extension in setOf("log", "txt") && BackupPolicy.include(it.name) }) {
                File(logs, file.name).writeText(BackupPolicy.redact(file.readText()))
            }
            // Logs inside files/ must be sanitized too. No account preference XML is copied.
            for(file in File(stage, "files").walkTopDown().filter { it.isFile && it.extension in setOf("log", "txt") }) file.writeText(BackupPolicy.redact(file.readText()))
            val entries = JSONArray()
            for(file in stage.walkTopDown().filter { it.isFile }) entries.put(JSONObject()
                .put("path", file.relativeTo(stage).invariantSeparatorsPath).put("bytes", file.length()).put("sha256", BackupPolicy.hash(file)))
            File(stage, "manifest.json").writeText(JSONObject().put("magic", "formocr-full-backup").put("schema", 1).put("entries", entries).toString())
            ZipOutputStream(zip.outputStream().buffered()).use { out ->
                for(file in stage.walkTopDown().filter { it.isFile }) {
                    out.putNextEntry(ZipEntry(file.relativeTo(stage).invariantSeparatorsPath))
                    file.inputStream().use { it.copyTo(out) }; out.closeEntry()
                }
            }
            // Models/datasets/logs are also human-visible outside the ZIP.
            for(folder in listOf("training", "logs")) publishTree(File(stage, folder), destination.folder(folder))
            val name = "formocr_backup_${stamp("yyyy-MM-dd_HH-mm-ss")}_${System.nanoTime()}.zip"
            val parent = destination.folder("backups")
            destination.write(parent, name, zip)
            state.edit().putString("last_daily", stamp("yyyy-MM-dd")).commit()
            parent.findFile(name)?.uri ?: error("فایل پشتیبان پیدا نشد")
        } finally { stage.deleteRecursively(); zip.delete() }
    } }
    private fun publishTree(source: File, parent: androidx.documentfile.provider.DocumentFile) {
        for(file in source.listFiles().orEmpty()) {
            if(file.isDirectory) publishTree(file, destination.directory(parent, file.name))
            else destination.write(parent, file.name, file)
        }
    }
    suspend fun restore(uri: Uri) = withContext(Dispatchers.IO) { mutex.withLock {
        val stage = File(app.cacheDir, "restore-stage-${UUID.randomUUID()}").apply { mkdirs() }
        val undo = File(app.cacheDir, "restore-undo-${UUID.randomUUID()}").apply { mkdirs() }
        val installed = mutableListOf<Pair<File, File?>>()
        val oldSettings = settings()
        try {
            app.contentResolver.openInputStream(uri)?.use { BackupArchive.unpack(it, stage) }
                ?: error("خواندن ZIP ناموفق")
            val database = JSONObject(File(stage, "database.json").readText())
            val preferences = JSONObject(File(stage, "settings.json").readText())
            BackupDatabase.validate(app.database.openHelper.writableDatabase, database)
            validateSettings(preferences)
            // Validate and publish external mirrors BEFORE changing live state. If a
            // provider fails here the existing database and internal files are untouched.
            for(folder in listOf("scans", "training", "logs")) publishTree(File(stage, folder), destination.folder(folder))
            app.database.withTransaction {
                for(file in File(stage, "files").walkTopDown().filter { it.isFile }) {
                    val relative = file.relativeTo(File(stage, "files")).invariantSeparatorsPath
                    val target = BackupPolicy.target(app.filesDir, relative)
                    val previous = if(target.exists()) File(undo, relative).apply { parentFile.mkdirs(); target.copyTo(this, true) } else null
                    installed += target to previous
                    target.parentFile.mkdirs(); file.copyTo(target, true)
                }
                BackupDatabase.restore(app.database.openHelper.writableDatabase, database)
                applySettings(preferences)
            }
            runCatching { app.database.invalidationTracker.refreshVersionsAsync() }
            runCatching { AppLog.add("پشتیبان: بازیابی کامل شد؛ برای بارگذاری مدل‌های بازیابی‌شده برنامه را دوباره باز کنید") }
        } catch(e: Exception) {
            for((target, previous) in installed.reversed()) runCatching { if(previous == null) target.delete() else previous.copyTo(target, true) }
            runCatching { applySettings(oldSettings) }
            throw e
        } finally { stage.deleteRecursively(); undo.deleteRecursively() }
    } }
}
