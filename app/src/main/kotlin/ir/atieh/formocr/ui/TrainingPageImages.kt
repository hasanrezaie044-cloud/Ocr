package ir.atieh.formocr.ui

import java.io.File
import ir.atieh.formocr.pipeline.AppLog
import ir.atieh.formocr.pipeline.Gray
import ir.atieh.formocr.pipeline.ImageLoader
import ir.atieh.formocr.pipeline.ImageOps

/** History stores page filenames, whereas training crops store filesDir-relative paths. */
internal object TrainingPageImages {
    fun resolve(root: File, path: String): File {
        val input = File(path)
        val file = when {
            input.isAbsolute -> input
            '/' !in path -> File(File(root, "pages"), path)
            else -> File(root, path)
        }.canonicalFile
        require(file.path.startsWith(root.canonicalPath + File.separator)) { "مسیر تصویر نامعتبر است" }
        return file
    }
    fun load(root: File, path: String?): ImageLoader.Loaded? {
        if(path.isNullOrBlank()) return null
        val file = resolve(root, path)
        AppLog.add("Lab: attempting to load from ${file.absolutePath} (exists: ${file.isFile})")
        return ImageLoader.fromFile(file)
    }
    fun crop(page: Gray, scale: Float, cell: ir.atieh.formocr.data.Cell): Gray {
        val l = ((cell.cellLeft ?: error("مختصات خانه ثبت نشده")) * scale).toInt().coerceIn(0, page.w - 1)
        val t = ((cell.cellTop ?: error("مختصات خانه ثبت نشده")) * scale).toInt().coerceIn(0, page.h - 1)
        val r = ((cell.cellRight ?: error("مختصات خانه ثبت نشده")) * scale).toInt().coerceIn(0, page.w)
        val b = ((cell.cellBottom ?: error("مختصات خانه ثبت نشده")) * scale).toInt().coerceIn(0, page.h)
        require(r > l && b > t) { "محدودهٔ خانه خارج از تصویر است" }
        return ImageOps.crop(page, l, t, r, b)
    }
}
