/**
Copyright 2020 ZynkSoftware SRL

Permission is hereby granted, free of charge, to any person obtaining a copy of this software and
associated documentation files (the "Software"), to deal in the Software without restriction,
including without limitation the rights to use, copy, modify, merge, publish, distribute,
sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all copies or
substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED,
INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND
NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM,
DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */


package com.zynksoftware.documentscanner.ui.components.scansurface

import android.content.Context
import android.os.CountDownTimer
import android.util.AttributeSet
import android.util.Log
import android.view.LayoutInflater
import android.widget.FrameLayout
import android.widget.Toast
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.zynksoftware.documentscanner.common.utils.CaptureBrightness
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import com.zynksoftware.documentscanner.R
import com.zynksoftware.documentscanner.common.extensions.yuvToRgba
import com.zynksoftware.documentscanner.common.utils.ImageDetectionProperties
import com.zynksoftware.documentscanner.common.utils.OpenCvNativeBridge
import com.zynksoftware.documentscanner.model.DocumentScannerErrorModel
import com.zynksoftware.documentscanner.model.DocumentScannerErrorModel.ErrorMessage

import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal class ScanSurfaceView : FrameLayout {

    private val viewFinder: androidx.camera.view.PreviewView get() = findViewById(R.id.viewFinder)
    private val scanCanvasView: com.zynksoftware.documentscanner.ui.components.ScanCanvasView get() = findViewById(R.id.scanCanvasView)

    companion object {
        private val TAG = ScanSurfaceView::class.simpleName

        private const val CAPTURE_SETTLE_MS = 500L
        private const val DEFAULT_TIME_POST_PICTURE = 1500L
        private const val IMAGE_ANALYSIS_SCALE_WIDTH = 400
    }

    constructor(context: Context) : super(context)
    constructor(context: Context, attrs: AttributeSet?) : super(context, attrs)
    constructor(context: Context, attrs: AttributeSet?, defStyle: Int) : super(context, attrs, defStyle)

    lateinit var lifecycleOwner: LifecycleOwner
    lateinit var listener: ScanSurfaceListener
    lateinit var originalImageFile: File

    private val nativeClass = OpenCvNativeBridge()
    private var autoCaptureTimer: CountDownTimer? = null
    private var millisLeft = 0L
    private var isAutoCaptureScheduled = false
    private var isCapturing = false
    private var captureJob: Job? = null

    private var imageAnalysis: ImageAnalysis? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var preview: Preview? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private lateinit var previewSize: android.util.Size

    var isAutoCaptureOn: Boolean = true
    private var isFlashEnabled: Boolean = false
    private var flashMode: Int = ImageCapture.FLASH_MODE_OFF

    init {
        LayoutInflater.from(context).inflate(R.layout.scan_surface_view, this, true)
    }

    fun start() {
        viewFinder.post {
            viewFinder.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
            previewSize = android.util.Size(viewFinder.width, viewFinder.height)
            openCamera()
        }
    }

    private fun clearAndInvalidateCanvas() {
        scanCanvasView.clearShape()
    }

    private fun openCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)

        cameraProviderFuture.addListener({
            cameraProvider = cameraProviderFuture.get()

            try {
                bindCamera()
                checkIfFlashIsPresent()
            } catch (exc: Exception) {
                Log.e(TAG, ErrorMessage.CAMERA_USE_CASE_BINDING_FAILED.error, exc)
                listener.onError(DocumentScannerErrorModel(ErrorMessage.CAMERA_USE_CASE_BINDING_FAILED, exc))
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun bindCamera() {
        cameraProvider?.unbindAll()
        camera = null
        setUseCases()
    }

    private fun setImageCapture() {
        if(imageCapture != null && cameraProvider?.isBound(imageCapture!!) == true) {
            cameraProvider?.unbind(imageCapture)
        }

        imageCapture = null
        imageCapture = ImageCapture.Builder()
            .setFlashMode(flashMode)
            .build()
    }

    fun unbindCamera() {
        cameraProvider?.unbind(imageAnalysis)
    }

    private fun setUseCases() {
        preview = Preview.Builder()
            .setTargetResolution(previewSize)
            .build()
            .also {
                it.setSurfaceProvider(viewFinder.surfaceProvider)
            }

        setImageCapture()

        val aspectRatio: Float = previewSize.width / previewSize.height.toFloat()
        val width = IMAGE_ANALYSIS_SCALE_WIDTH
        val height = (width / aspectRatio).roundToInt()

        imageAnalysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setTargetResolution(android.util.Size(width, height))
            .build()

        imageAnalysis?.setAnalyzer(ContextCompat.getMainExecutor(context)) { image ->
            if (isAutoCaptureOn) {
                try {
                    val mat = image.yuvToRgba()
                    val originalPreviewSize = mat.size()
                    val largestQuad = nativeClass.detectLargestQuadrilateral(mat)
                    mat.release()
                    if (null != largestQuad) {
                        drawLargestRect(largestQuad.contour, largestQuad.points, originalPreviewSize)
                    } else {
                        clearAndInvalidateCanvas()
                    }
                } catch (e: Exception) {
                    Log.e(TAG, ErrorMessage.DETECT_LARGEST_QUADRILATERAL_FAILED.error, e)
                    listener.onError(DocumentScannerErrorModel(ErrorMessage.DETECT_LARGEST_QUADRILATERAL_FAILED, e))
                    clearAndInvalidateCanvas()
                }
            } else {
                clearAndInvalidateCanvas()
            }
            image.close()
        }

        camera = cameraProvider!!.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageAnalysis, imageCapture)
    }

    private fun drawLargestRect(approx: MatOfPoint2f, points: Array<Point>, stdSize: Size) {
        // Attention: axis are swapped
        val previewWidth = stdSize.height.toFloat()
        val previewHeight = stdSize.width.toFloat()

        val resultWidth = max(previewWidth - points[0].y.toFloat(), previewWidth - points[1].y.toFloat()) -
                min(previewWidth - points[2].y.toFloat(), previewWidth - points[3].y.toFloat())

        val resultHeight = max(points[1].x.toFloat(), points[2].x.toFloat()) - min(points[0].x.toFloat(), points[3].x.toFloat())

        val imgDetectionPropsObj = ImageDetectionProperties(previewWidth.toDouble(), previewHeight.toDouble(),
            points[0], points[1], points[2], points[3], resultWidth.toInt(), resultHeight.toInt())
        if (imgDetectionPropsObj.isNotValidImage(approx)) {
            scanCanvasView.clearShape()
            cancelAutoCapture()
        } else {
            if (!isAutoCaptureScheduled) {
                scheduleAutoCapture()
            }
            scanCanvasView.showShape(previewWidth, previewHeight, points)
        }
    }

    private fun scheduleAutoCapture() {
        if (isCapturing) return
        isAutoCaptureScheduled = true
        millisLeft = 0L
        autoCaptureTimer = object : CountDownTimer(DEFAULT_TIME_POST_PICTURE, 100) {
            override fun onTick(millisUntilFinished: Long) {
                if (millisUntilFinished != millisLeft) {
                    millisLeft = millisUntilFinished
                }
            }

            override fun onFinish() {
                isAutoCaptureScheduled = false
                autoCapture()
            }
        }
        autoCaptureTimer?.start()
    }

    private fun autoCapture() {
        if (isCapturing)
            return
        cancelAutoCapture()
        takePicture()
    }

    fun takePicture() {
        // Lock immediately, including the settling delay and validation, so rapid
        // taps and auto-capture cannot overwrite the same CameraX output file.
        if (isCapturing || imageCapture == null || !isAttachedToWindow) return
        if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        isCapturing = true
        cancelAutoCapture()
        listener.scanSurfaceShowProgress()
        captureJob = lifecycleOwner.lifecycleScope.launch {
            try {
                // Non-blocking: allow AE/AF to settle while preview remains active.
                delay(CAPTURE_SETTLE_MS)
                if (!isAttachedToWindow ||
                    !lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@launch
                val capture = imageCapture ?: return@launch
                val photo = originalImageFile
                val outputOptions = ImageCapture.OutputFileOptions.Builder(photo).build()
                suspendCancellableCoroutine<Unit> { continuation ->
                    capture.takePicture(outputOptions, ContextCompat.getMainExecutor(context),
                        object : ImageCapture.OnImageSavedCallback {
                            override fun onError(exc: ImageCaptureException) {
                                if (continuation.isActive) continuation.resumeWithException(exc)
                            }
                            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                                if (continuation.isActive) continuation.resume(Unit)
                            }
                        })
                }
                val brightness = withContext(Dispatchers.IO) { CaptureBrightness.read(photo) }
                if (!isAttachedToWindow ||
                    !lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@launch
                Log.d(TAG, "Raw capture brightness=$brightness")
                if (brightness == null || !CaptureBrightness.isAcceptable(brightness)) {
                    // Keep preview/analysis bound for a retry. No crop, OCR or result callback.
                    withContext(Dispatchers.IO) { photo.delete() }
                    showCaptureRetry()
                    return@launch
                }
                unbindCamera()
                clearAndInvalidateCanvas()
                listener.scanSurfacePictureTaken()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.e(TAG, "Capture or brightness validation failed", error)
                if (isAttachedToWindow &&
                    lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) showCaptureRetry()
            } finally {
                isCapturing = false
                listener.scanSurfaceHideProgress()
            }
        }
    }

    private fun showCaptureRetry() {
        Toast.makeText(context, "لطفاً دوربین را ثابت نگه دارید و دوباره عکس بگیرید", Toast.LENGTH_LONG).show()
    }

    override fun onDetachedFromWindow() {
        cancelAutoCapture()
        captureJob?.cancel()
        super.onDetachedFromWindow()
    }

    private fun checkIfFlashIsPresent() {
        if (camera?.cameraInfo?.hasFlashUnit() == true) {
            listener.showFlash()
        } else {
            listener.hideFlash()
        }
    }

    private fun cancelAutoCapture() {
        if (isAutoCaptureScheduled) {
            isAutoCaptureScheduled = false
            autoCaptureTimer?.cancel()
        }
    }

    fun switchFlashState() {
        isFlashEnabled = !isFlashEnabled
        flashMode = if (isFlashEnabled) {
            listener.showFlashModeOn()
            ImageCapture.FLASH_MODE_ON
        } else {
            listener.showFlashModeOff()
            ImageCapture.FLASH_MODE_OFF
        }
        setImageCapture()
        camera = cameraProvider!!.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, imageCapture)
    }
}