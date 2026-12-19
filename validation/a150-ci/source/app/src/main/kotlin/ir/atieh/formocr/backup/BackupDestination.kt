package ir.atieh.formocr.backup

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.File

/** A150: private default, explicit SAF parent, always an installed-package child.
 * Existing shared Documents trees are never auto-adopted or migrated.
 */
internal class BackupDestination(private val context: Context) {
    private val prefs get() = context.getSharedPreferences("backup_state", Context.MODE_PRIVATE)
    private val treeKey = "tree_uri_variant_v1"
    private val variantFolder get() = "FormOCR_Backup_" + context.packageName.also {
        require(it.matches(Regex("[A-Za-z0-9_.]+")))
    }
    private fun selectedRoot(uri: Uri): DocumentFile {
        require(uri.scheme == "content") { "Select a SAF document tree" }
        check(context.contentResolver.persistedUriPermissions.any {
            it.uri == uri && it.isReadPermission && it.isWritePermission
        }) { "Persistent read/write tree grant required" }
        val tree = DocumentFile.fromTreeUri(context, uri) ?: error("Invalid document tree")
        check(tree.isDirectory && tree.canRead() && tree.canWrite()) { "Tree access revoked" }
        // Never use the selected parent itself, including a legacy shared backup folder.
        return directory(tree, variantFolder).also { check(it.canRead() && it.canWrite()) }
    }
    fun select(uri: Uri) {
        require(uri.scheme == "content")
        context.contentResolver.takePersistableUriPermission(uri,
            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        selectedRoot(uri) // Validate/create owned child BEFORE committing destination preference.
        check(prefs.edit().putString(treeKey, uri.toString()).remove("last_daily_variant_v1").commit())
    }
    private fun localRoot(): File {
        val owner = context.getExternalFilesDir(null) ?: context.filesDir
        val root = File(File(owner, "FormOCR_Backup"), variantFolder).canonicalFile
        require(root.path.startsWith(owner.canonicalPath + File.separator)) { "Backup root escapes app storage" }
        check(root.isDirectory || root.mkdirs()) { "Cannot create isolated backup folder" }
        check(root.canRead() && root.canWrite())
        return root
    }
    fun root(): DocumentFile {
        prefs.getString(treeKey, null)?.let { return selectedRoot(Uri.parse(it)) }
        return DocumentFile.fromFile(localRoot())
    }
    fun requireLocalBackup(uri: Uri): File {
        require(uri.scheme == "file")
        val file = File(requireNotNull(uri.path)).canonicalFile
        val root = localRoot()
        val backups = File(root, "backups").canonicalFile
        require(backups.parentFile == root) { "Backup directory escapes owned root" }
        require(file.parentFile == backups && file.isFile && file.name.endsWith(".zip")) {
            "File URI is not an owned backup; select older archives through the document picker"
        }
        return file
    }
    fun initialize() { val root = root(); for (name in listOf("scans", "training", "backups", "logs")) directory(root, name) }
    fun description(): String {
        val root = root()
        return root.uri.toString() + if (root.uri.scheme == "file")
            "\nاین پوشه متعلق به همین نسخه است و با حذف برنامه پاک می‌شود؛ برای ماندگاری یک پوشهٔ SAF انتخاب کنید." else ""
    }
    fun folder(name: String) = directory(root(), name)
    fun directory(parent: DocumentFile, name: String): DocumentFile {
        require(name.matches(Regex("[A-Za-z0-9_.-]+")) && name != "." && name != "..")
        if (parent.uri.scheme == "file") {
            val base = File(requireNotNull(parent.uri.path)).canonicalFile
            require(File(base, name).canonicalFile.parentFile == base) { "Directory escapes parent" }
        }
        return parent.findFile(name)?.also {
            check(it.isDirectory) { "مسیر پوشه نیست: $name" }
        } ?: parent.createDirectory(name) ?: error("ساخت پوشه ناموفق: $name")
    }
    fun write(parent: DocumentFile, name: String, source: File) {
        require(name.isNotBlank() && name == File(name).name && name != "." && name != ".." && '\\' !in name)
        if (parent.uri.scheme == "file") {
            val base = File(requireNotNull(parent.uri.path)).canonicalFile
            require(File(base, name).canonicalFile.parentFile == base) { "File escapes destination" }
        }
        // Publish only a complete file; never destroy an older daily backup first.
        val pending = parent.createFile("application/octet-stream", "$name.pending-${System.nanoTime()}") ?: error("ساخت فایل ممکن نشد")
        try {
            context.contentResolver.openOutputStream(pending.uri, "wt")?.use { out -> source.inputStream().use { it.copyTo(out) } }
                ?: error("نوشتن فایل ممکن نشد")
            check(pending.length() == source.length()) { "فایل کامل نوشته نشد" }
            val previous = parent.findFile(name)
            val previousName = "$name.previous-${System.nanoTime()}"
            if(previous != null) check(previous.renameTo(previousName)) { "حفظ نسخهٔ قبلی ممکن نشد" }
            if(!pending.renameTo(name)) {
                previous?.renameTo(name)
                error("نهایی‌سازی فایل ممکن نشد؛ نسخهٔ قبلی حفظ شد")
            }
            previous?.delete()
        } catch (e: Exception) { pending.delete(); throw e }
    }
}
