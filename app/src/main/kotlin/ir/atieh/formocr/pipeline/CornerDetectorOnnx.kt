package ir.atieh.formocr.pipeline

import android.content.res.AssetManager
import android.graphics.Bitmap
import ai.onnxruntime.*
import java.nio.FloatBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.opencv.core.Point

/** Capture-only. The bundled model requires 256x256, NOT a 416x416 input tensor. */
internal object CornerDetectorOnnx {
    @Volatile private var assets: AssetManager? = null
    fun initialize(manager: AssetManager) { assets = manager }

    suspend fun detectCorners(bitmap: Bitmap): List<Point>? = withContext(Dispatchers.Default) {
        try {
            val manager = assets ?: error("corner model assets not initialized")
            val env = OrtEnvironment.getEnvironment()
            // Keep native memory bounded; OCR has its own long-lived session. Close every capture session.
            OrtSession.SessionOptions().use { options ->
                options.setIntraOpNumThreads(2)
                val bytes = manager.open("models/docaligner_heatmap.onnx").use { it.readBytes() }
                env.createSession(bytes, options).use { session ->
                    val input = session.inputInfo.entries.single()
                    val info = input.value.info as TensorInfo
                    require(info.type == OnnxJavaType.FLOAT && info.shape.drop(1) == listOf(3L,256L,256L)) {
                        "unsupported corner input ${info.shape.contentToString()}"
                    }
                    val scale = minOf(1.0, 416.0 / maxOf(bitmap.width, bitmap.height))
                    val thumbnail = Bitmap.createScaledBitmap(bitmap,
                        (bitmap.width*scale).toInt().coerceAtLeast(1), (bitmap.height*scale).toInt().coerceAtLeast(1), true)
                    val resized = Bitmap.createScaledBitmap(thumbnail,256,256,true)
                    val pixels = IntArray(256*256)
                    try { resized.getPixels(pixels,0,256,0,0,256,256) }
                    finally {
                        if(resized !== bitmap && resized !== thumbnail) resized.recycle()
                        if(thumbnail !== bitmap) thumbnail.recycle()
                    }
                    val floats = FloatArray(pixels.size*3)
                    for(c in 0..2) for(i in pixels.indices)
                        floats[c*pixels.size+i] = ((pixels[i] shr (16-8*c)) and 255)/255f
                    OnnxTensor.createTensor(env,FloatBuffer.wrap(floats),longArrayOf(1,3,256,256)).use { tensor ->
                        session.run(mapOf(input.key to tensor)).use { result ->
                            val output = result.get("heatmap").orElseThrow { IllegalStateException("heatmap output missing") } as OnnxTensor
                            val shape = output.info.shape
                            require(shape.size == 4 && shape[0] == 1L && shape[1] == 4L)
                            val data = FloatArray(shape.fold(1L) { a,b -> a*b }.toInt())
                            output.floatBuffer.get(data)
                            CaptureHeatmapDecoder.decode(data,shape[3].toInt(),shape[2].toInt(),bitmap.width,bitmap.height)
                                ?.map { Point(it.first,it.second) }
                                ?: error("heatmap low confidence/nonfinite or duplicate peaks")
                        }
                    }
                }
            }
        } catch(e: kotlinx.coroutines.CancellationException) { throw e }
        catch(e: Exception) { AppLog.add("onnx_failed → classical CV: ${e.message}",e); null }
        catch(e: LinkageError) { AppLog.add("onnx_failed → classical CV: runtime unavailable",e); null }
    }
}

/** Pure decoder: four sigmoid channels, argmax, 0.26 confidence gate; endpoints map to pixel bounds. */
internal object CaptureHeatmapDecoder {
    fun decode(data: FloatArray, w: Int, h: Int, imageW: Int, imageH: Int,
               threshold: Float = .26f): List<Pair<Double,Double>>? {
        if(w < 2 || h < 2 || imageW < 2 || imageH < 2 || data.size != 4*w*h) return null
        val points = (0..3).map { c ->
            val offset = c*w*h
            var best=0
            for(i in 0 until w*h) {
                if(!data[offset+i].isFinite()) return null
                if(data[offset+i]>data[offset+best]) best=i
            }
            if(data[offset+best] < threshold) return null
            (best%w).toDouble()/(w-1)*(imageW-1) to (best/w).toDouble()/(h-1)*(imageH-1)
        }
        if(points.distinct().size != 4) return null
        return points
    }
}
