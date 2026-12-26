package ir.atieh.formocr.pipeline

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Compiling does not mean these Android JPEG round-trip tests were executed. */
@RunWith(AndroidJUnit4::class)
class ScanImageExportTest {
    @Test fun savedEvidenceToFinalJpegPreservesSourceBytesAndDimensions() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val source=ImageLoader.saveJpeg(context,Gray.of(480,720,180),"test_scan_output_evidence.jpg")
        try {
            val before=source.readBytes()
            val derivative=ScanImageExport.create(context,source)
            try {
                assertNotEquals(source.canonicalPath,derivative.canonicalPath)
                val decoded=ScanImageExport.decode(derivative)
                assertEquals(480,decoded.w);assertEquals(720,decoded.h)
                assertTrue(decoded[240,360]>240)
                assertArrayEquals(before,source.readBytes())
            } finally {derivative.delete()}
        } finally {source.delete()}
    }
    @Test fun invalidInputDoesNotLeavePartialDerivative() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val source=java.io.File.createTempFile("bad_evidence_",".jpg",context.cacheDir)
        val dir=java.io.File(context.cacheDir,"scans");val before=dir.list()?.toSet().orEmpty()
        try {
            assertTrue(runCatching{ScanImageExport.create(context,source)}.isFailure)
            assertEquals(before,dir.list()?.toSet().orEmpty())
        } finally {source.delete()}
    }
}
