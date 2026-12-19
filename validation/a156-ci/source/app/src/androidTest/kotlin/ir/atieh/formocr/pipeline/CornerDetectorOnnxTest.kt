package ir.atieh.formocr.pipeline

import ai.onnxruntime.*
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.FloatBuffer

/** Device-only: exercises real native inference; blank synthetic input need not produce confident corners. */
@RunWith(AndroidJUnit4::class)
class CornerDetectorOnnxTest {
    @Test fun bundledModelLoadsAndRunsOnSyntheticImage() = runBlocking {
        val context=ApplicationProvider.getApplicationContext<android.content.Context>()
        val bytes=context.assets.open("models/docaligner_heatmap.onnx").use { it.readBytes() }
        val env=OrtEnvironment.getEnvironment()
        OrtSession.SessionOptions().use { options ->
            env.createSession(bytes,options).use { session ->
                OnnxTensor.createTensor(env,FloatBuffer.wrap(FloatArray(3*256*256) { 1f }),longArrayOf(1,3,256,256)).use { tensor ->
                    session.run(mapOf("img" to tensor)).use { result ->
                        val heatmap=result.get("heatmap").get() as OnnxTensor
                        assertEquals(4L,heatmap.info.shape[1])
                        assertTrue(heatmap.floatBuffer.remaining()>0)
                    }
                }
            }
        }
        CornerDetectorOnnx.initialize(context.assets)
        val bitmap=Bitmap.createBitmap(420,600,Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.DKGRAY)
            Canvas(bitmap).drawRect(60f,80f,360f,520f,Paint().apply { color=Color.WHITE })
            val points=CornerDetectorOnnx.detectCorners(bitmap)
            if(points!=null) {
                assertEquals(4,points.size)
                assertTrue(points.all { it.x in 0.0..419.0 && it.y in 0.0..599.0 })
            }
            assertFalse(bitmap.isRecycled)
        } finally { bitmap.recycle() }
    }
}
