package ir.atieh.formocr.backup

import android.content.Context
import android.net.Uri
import android.os.Environment
import androidx.documentfile.provider.DocumentFile
import java.io.File

/** SAF grants survive reboot, public Documents survives uninstall. App-external does not. */
internal class BackupDestination(private val context: Context) {
    private val prefs get() = context.getSharedPreferences("backup_state", Context.MODE_PRIVATE)
    fun select(uri: Uri) {
        val tree = DocumentFile.fromTreeUri(context, uri) ?: error("پوشه معتبر نیست")
        require(tree.canWrite()) { "پوشه اجازهٔ نوشتن ندارد" }
        prefs.edit().putString("tree_uri", uri.toString()).commit()
        root()
    }
    fun root(): DocumentFile {
        prefs.getString("tree_uri", null)?.let {
            val tree = DocumentFile.fromTreeUri(context, Uri.parse(it))
            check(tree != null && tree.canWrite()) { "دسترسی پوشه قطع شده؛ پوشهٔ پشتیبان را دوباره انتخاب کنید" }
            return if (tree.name == "FormOCR_Backup") tree else directory(tree, "FormOCR_Backup")
        }
        @Suppress("DEPRECATION")
        val public = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "FormOCR_Backup")
        val folder = runCatching { check(public.isDirectory || public.mkdirs()); check(public.canWrite()); public }.getOrNull()
            ?: File(context.getExternalFilesDir(null) ?: context.filesDir, "FormOCR_Backup").apply {
                check(isDirectory || mkdirs()) { "ساخت پوشهٔ پشتیبان ممکن نشد" }
            }
        return DocumentFile.fromFile(folder)
    }
    fun initialize() { val root = root(); for (name in listOf("scans", "training", "backups", "logs")) directory(root, name) }
    fun description(): String {
        val root = root()
        return root.uri.toString() + if (root.uri.toString().contains("/Android/data/") || root.uri.toString().contains("/data/user/"))
            "\nهشدار: این مسیر با حذف برنامه پاک می‌شود؛ پوشهٔ Documents را انتخاب کنید." else ""
    }
    fun folder(name: String) = directory(root(), name)
    fun directory(parent: DocumentFile, name: String): DocumentFile = parent.findFile(name)?.also {
        check(it.isDirectory) { "مسیر پوشه نیست: $name" }
    } ?: parent.createDirectory(name) ?: error("ساخت پوشه ناموفق: $name")
    fun write(parent: DocumentFile, name: String, source: File) {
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
