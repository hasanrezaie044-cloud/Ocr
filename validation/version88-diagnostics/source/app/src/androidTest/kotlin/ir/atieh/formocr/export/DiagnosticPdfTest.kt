package ir.atieh.formocr.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Requires Android runtime: compiling this test alone is not PDF rendering proof. */
@RunWith(AndroidJUnit4::class)
class DiagnosticPdfTest {
    @Test fun longMixedPersianAndLatinReportProducesReadableMultiplePages() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val text="گزارش تشخیص — نسخه 1.20.22 (88)\n" +
            (1..500).joinToString("\n") { "12:41:01 ردیف $it — تاریخ ۱۴۰۵/۰۷/۲۰ — sha256="+"abc01234".repeat(20) } + "\nپایان گزارش"
        val file=DiagnosticPdf.create(context,text)
        try {
            assertTrue(file.inputStream().use { input -> String(ByteArray(5).also { input.read(it) }) }.startsWith("%PDF-"))
            ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { renderer ->
                    assertTrue(renderer.pageCount>1)
                    for(i in listOf(0,renderer.pageCount-1)) renderer.openPage(i).use { page ->
                        val bitmap=Bitmap.createBitmap(page.width,page.height,Bitmap.Config.ARGB_8888)
                        try {
                            bitmap.eraseColor(android.graphics.Color.WHITE)
                            page.render(bitmap,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            var ink=0
                            for(y in 68 until 780) for(x in 32 until 563) if ((bitmap.getPixel(x,y) and 0x00ffffff)<0xdddddd) ink++
                            assertTrue("Body of page $i must not be blank",ink>10)
                        } finally { bitmap.recycle() }
                    }
                }
            }
            val uri=DiagnosticPdf.shareUri(context,file)
            assertEquals("content",uri.scheme)
            assertEquals("application/pdf",context.contentResolver.getType(uri))
        } finally { file.delete() }
    }
    @Test fun cancelledOrFailedEmptyExportLeavesNoShareablePartialFile() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val dir=java.io.File(context.cacheDir,"exports")
        val before=dir.listFiles()?.map { it.name }?.toSet().orEmpty()
        assertTrue(runCatching { DiagnosticPdf.create(context," ") }.isFailure)
        assertEquals(before,dir.listFiles()?.map { it.name }?.toSet().orEmpty())
    }
}
