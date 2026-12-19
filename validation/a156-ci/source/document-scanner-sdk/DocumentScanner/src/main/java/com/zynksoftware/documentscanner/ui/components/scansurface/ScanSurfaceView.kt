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

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.CaptureResult
import android.os.SystemClock
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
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
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import java.lang.ref.WeakReference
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

@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
internal class ScanSurfaceView : FrameLayout {

    private val viewFinder: androidx.camera.view.PreviewView get() = findViewById(R.id.viewFinder)
    private val scanCanvasView: com.zynksoftware.documentscanner.ui.components.ScanCanvasView get() = findViewById(R.id.scanCanvasView)

    companion object {
        private val TAG = ScanSurfaceView::class.simpleName
        private var activeView: WeakReference<ScanSurfaceView>? = null
        /** Host forwards diagnostics into its persistent log, never a view/activity reference. */
        var diagnosticSink: ((String) -> Unit)? = null
        private fun diagnostic(message: String) {
            Log.d("FormOCRCamera", message)
            diagnosticSink?.invoke(message)
        }
        fun resetPendingSession() {
            activeView?.get()?.cleanupCamera()
            activeView = null
        }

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
    @Volatile private var isCapturing = false
    @Volatile private var cameraGeneration = 0
    private var analysisExecutor: ExecutorService? = null
    private val publicationPending = AtomicInteger(0)
    private var lastAnalysisNs = 0L
    @Volatile private var use720p = false
    private val frameRate = PreviewFrameRate()
    private var captureJob: Job? = null
    private var startRequested = false
    private var observerInstalled = false
    private var stabilizationEnabled = true
    private var defaultRetryUsed = false
    private val sessionObserver = object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) { if(startRequested) startPreview() }
        override fun onStop(owner: LifecycleOwner) { cleanupCamera() }
        override fun onDestroy(owner: LifecycleOwner) {
            startRequested = false
            cleanupCamera()
            owner.lifecycle.removeObserver(this)
            observerInstalled = false
        }
    }

    private var lastPitchSampleMs = 0L
    @Volatile private var estimatedCapturePitch: Double? = null
    private val qualityHint by lazy { android.widget.TextView(context).apply {
        text = "برای کیفیت بهتر، برگه را پرتر در کادر بگیرید"
        setTextColor(android.graphics.Color.WHITE)
        setBackgroundColor(0x99000000.toInt())
        gravity = android.view.Gravity.CENTER
        setPadding(12, 8, 12, 8)
    } }

    private var imageAnalysis: ImageAnalysis? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var preview: Preview? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private lateinit var previewSize: android.util.Size

    @Volatile var isAutoCaptureOn: Boolean = true
    private var isFlashEnabled: Boolean = false
    private var flashMode: Int = ImageCapture.FLASH_MODE_OFF

    init {
        LayoutInflater.from(context).inflate(R.layout.scan_surface_view, this, true)
        viewFinder.scaleType = androidx.camera.view.PreviewView.ScaleType.FILL_CENTER
        addView(qualityHint, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT,
            android.view.Gravity.BOTTOM).apply {
                bottomMargin = (140 * resources.displayMetrics.density).roundToInt()
            })
        val zoom = android.view.ScaleGestureDetector(context, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: android.view.ScaleGestureDetector): Boolean {
                val state = camera?.cameraInfo?.zoomState?.value ?: return false
                camera?.cameraControl?.setZoomRatio((state.zoomRatio * detector.scaleFactor)
                    .coerceIn(state.minZoomRatio, state.maxZoomRatio))
                return true
            }
        })
        viewFinder.setOnTouchListener { _, event -> zoom.onTouchEvent(event); true }
    }

    fun start() {
        startRequested = true
        if(!observerInstalled) {
            observerInstalled = true
            lifecycleOwner.lifecycle.addObserver(sessionObserver)
        } else if(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) startPreview()
    }

    private fun startPreview() {
        cleanupCamera()
        activeView?.get()?.takeIf { it !== this }?.cleanupCamera()
        activeView = WeakReference(this)
        val expectedGeneration = cameraGeneration
        viewFinder.post {
            if(!isAttachedToWindow || expectedGeneration != cameraGeneration ||
                !lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@post
            viewFinder.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
            previewSize = android.util.Size(viewFinder.width, viewFinder.height)
            openCamera()
        }
    }

    private fun clearAndInvalidateCanvas() {
        scanCanvasView.clearShape()
    }

    private fun openCamera() {
        val expectedGeneration = cameraGeneration
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        cameraProviderFuture.addListener({
            if(expectedGeneration != cameraGeneration || !isAttachedToWindow ||
                !lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@addListener
            try {
                cameraProvider = cameraProviderFuture.get()
                bindWithRecovery()
            } catch (exc: Exception) { reportOpenError(exc) }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun reportOpenError(exc: Exception) {
        diagnostic("Camera: open failed: ${exc.javaClass.simpleName}: ${exc.message}")
        listener.onError(DocumentScannerErrorModel(ErrorMessage.CAMERA_USE_CASE_BINDING_FAILED, exc))
    }

    private fun bindWithRecovery() {
        try {
            bindCamera()
            checkIfFlashIsPresent()
        } catch(exc: Exception) {
            if(!defaultRetryUsed && stabilizationEnabled) {
                defaultRetryUsed = true
                stabilizationEnabled = false
                diagnostic("CameraStab: OIS/EIS failed, using default")
                bindCamera()
                checkIfFlashIsPresent()
            } else throw exc
        }
    }

    private fun bindCamera() {
        cameraGeneration++
        imageAnalysis?.clearAnalyzer()
        if(::lifecycleOwner.isInitialized) camera?.cameraInfo?.cameraState?.removeObservers(lifecycleOwner)
        preview?.setSurfaceProvider(null)
        cameraProvider?.unbindAll()
        camera = null
        setUseCases()
    }

    private fun setImageCapture() {
        if(imageCapture != null && cameraProvider?.isBound(imageCapture!!) == true) {
            cameraProvider?.unbind(imageCapture)
        }

        imageCapture = null
        val requested = com.zynksoftware.documentscanner.ui.DocumentScanner.captureResolution
        val (width, height) = com.zynksoftware.documentscanner.common.utils.StillCaptureSize.portrait(requested.width, requested.height)
        val rotation = display?.rotation ?: android.view.Surface.ROTATION_0
        diagnostic("CameraQuality: portrait capture target=${width}x${height}, displayRotation=$rotation")
        imageCapture = ImageCapture.Builder()
            .setTargetRotation(rotation)
            .setTargetResolution(android.util.Size(width, height))
            .setFlashMode(flashMode)
            .build()
    }

    fun unbindCamera() {
        cameraGeneration++
        imageAnalysis?.clearAnalyzer()
        cameraProvider?.unbind(imageAnalysis)
    }

    private fun setUseCases() {
        val generation = ++cameraGeneration
        publicationPending.set(0)
        lastAnalysisNs = 0L
        frameRate.reset()
        fun freshPreview() = Preview.Builder()
            .setTargetResolution(if(use720p) android.util.Size(1280, 720) else previewSize)
        var previewBuilder = freshPreview()
        try {
        if(stabilizationEnabled) {
        val interop = Camera2Interop.Extender(previewBuilder)
        // Prefer optical stabilization. Some Samsung HALs cannot combine OIS
        // and EIS: enable ONE supported mode instead of blindly forcing both.
        val info = cameraProvider!!.availableCameraInfos.firstOrNull {
            Camera2CameraInfo.from(it).getCameraCharacteristic(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        }
        val camera2 = info?.let { Camera2CameraInfo.from(it) }
        val optical = camera2?.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
        val video = camera2?.getCameraCharacteristic(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
        when {
            optical?.contains(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON) == true -> {
                interop.setCaptureRequestOption(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON)
                interop.setCaptureRequestOption(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
                Log.d("CameraFPS", "Stabilization: OIS (EIS off to avoid HAL conflicts)")
            }
            video?.contains(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON) == true -> {
                interop.setCaptureRequestOption(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON)
                Log.d("CameraFPS", "Stabilization: EIS")
            }
            else -> Log.d("CameraFPS", "Stabilization: unavailable; no unsupported request sent")
        }
        }
        } catch(exc: Exception) {
            stabilizationEnabled = false
            previewBuilder = freshPreview() // discard even partially applied options
            diagnostic("CameraStab: OIS/EIS failed, using default")
        }
        val interop = Camera2Interop.Extender(previewBuilder)
        interop.setSessionCaptureCallback(object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                if(generation != cameraGeneration) return
                val reading = frameRate.sample(result.get(CaptureResult.SENSOR_TIMESTAMP) ?: return) ?: return
                Log.d("CameraFPS", "FPS: %.1f (camera capture cadence, not display FPS; 720p=%s)".format(reading.fps, use720p))
                if(reading.sustainedLow && !use720p) ContextCompat.getMainExecutor(context).execute {
                    if(generation == cameraGeneration && !isCapturing && isAttachedToWindow &&
                        lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                        use720p = true
                        Log.d("CameraFPS", "Sustained FPS < 20: reducing preview to 1280x720; still capture unchanged")
                        cancelAutoCapture()
                        try { bindWithRecovery() } catch(exc: Exception) { reportOpenError(exc) }
                    }
                }
            }
        })
        preview = previewBuilder.build().also { it.setSurfaceProvider(viewFinder.surfaceProvider) }

        setImageCapture()

        val aspectRatio: Float = previewSize.width / previewSize.height.toFloat()
        val width = IMAGE_ANALYSIS_SCALE_WIDTH
        val height = (width / aspectRatio).roundToInt()

        imageAnalysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setTargetResolution(android.util.Size(width, height))
            .build()

        val executor = analysisExecutor?.takeUnless { it.isShutdown } ?: Executors.newSingleThreadExecutor { task ->
            Thread(task, "FormOCR-camera-analysis").apply { priority = Thread.NORM_PRIORITY - 1 }
        }.also { analysisExecutor = it }
        imageAnalysis?.setAnalyzer(executor) { image ->
            try {
                if(generation != cameraGeneration || isCapturing) return@setAnalyzer
                val now = SystemClock.elapsedRealtimeNanos()
                // Detection only needs 10 Hz. This does NOT cap camera/preview FPS.
                if(now - lastAnalysisNs < 100_000_000L || publicationPending.get() != 0) return@setAnalyzer
                lastAnalysisNs = now
                val detection = if(isAutoCaptureOn) analyzeFrame(image) else null
                if(generation != cameraGeneration) return@setAnalyzer
                if(publicationPending.compareAndSet(0, generation)) {
                    ContextCompat.getMainExecutor(context).execute {
                        try {
                            if(generation == cameraGeneration && isAttachedToWindow && !isCapturing) {
                                if(detection != null && isAutoCaptureOn) publishDetection(detection)
                                else { cancelAutoCapture(); clearAndInvalidateCanvas() }
                            }
                        } finally { publicationPending.compareAndSet(generation, 0) }
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, ErrorMessage.DETECT_LARGEST_QUADRILATERAL_FAILED.error, e)
                ContextCompat.getMainExecutor(context).execute {
                    if(generation == cameraGeneration && isAttachedToWindow) {
                        listener.onError(DocumentScannerErrorModel(ErrorMessage.DETECT_LARGEST_QUADRILATERAL_FAILED, e))
                        clearAndInvalidateCanvas()
                    }
                }
            } finally { image.close() }
        }

        camera = cameraProvider!!.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageAnalysis, imageCapture)
        diagnostic("Camera: bound (stabilization=$stabilizationEnabled, generation=$generation)")
        camera?.cameraInfo?.cameraState?.observe(lifecycleOwner) { state ->
            if(generation != cameraGeneration) return@observe
            if(state.error != null && stabilizationEnabled && !defaultRetryUsed) {
                defaultRetryUsed = true
                stabilizationEnabled = false
                diagnostic("CameraStab: OIS/EIS failed, using default")
                viewFinder.post {
                    if(generation == cameraGeneration && isAttachedToWindow &&
                        lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                        try { bindWithRecovery() } catch(exc: Exception) { reportOpenError(exc) }
                    }
                }
            } else if(state.error != null) diagnostic("Camera: state error ${state.error?.code}")
        }
    }

    private data class Detection(val width: Float, val height: Float, val points: Array<Point>, val valid: Boolean)

    /** Same detector and acceptance geometry as before; only its executor/ownership changed. */
    private fun analyzeFrame(image: ImageProxy): Detection? {
        val mat = image.yuvToRgba()
        try {
            val stdSize = mat.size()
            val now = SystemClock.elapsedRealtime()
            if(now-lastPitchSampleMs >= 1000) {
                lastPitchSampleMs = now
                val measured = runCatching { PreviewRowPitch.measure(mat) }.getOrNull()
                val output = imageCapture?.resolutionInfo?.resolution
                val scale = output?.let { maxOf(it.width,it.height).toDouble()/max(mat.cols(),mat.rows()) }
                estimatedCapturePitch = if(measured != null && scale != null) measured*scale else null
            }
            val quad = nativeClass.detectLargestQuadrilateral(mat) ?: return null
            try {
                val points = quad.points
                com.zynksoftware.documentscanner.common.utils.PreviewCaptureDiagnostics.record(
                    com.zynksoftware.documentscanner.common.utils.PreviewCaptureDiagnostics.Sample(
                        points.map { it.x.toFloat() to it.y.toFloat() },mat.cols(),mat.rows(),
                        image.imageInfo.rotationDegrees,SystemClock.elapsedRealtime()))
                val previewWidth = stdSize.height.toFloat()
                val previewHeight = stdSize.width.toFloat()
                val resultWidth = max(previewWidth - points[0].y.toFloat(), previewWidth - points[1].y.toFloat()) -
                    min(previewWidth - points[2].y.toFloat(), previewWidth - points[3].y.toFloat())
                val resultHeight = max(points[1].x.toFloat(), points[2].x.toFloat()) - min(points[0].x.toFloat(), points[3].x.toFloat())
                val properties = ImageDetectionProperties(previewWidth.toDouble(), previewHeight.toDouble(),
                    points[0], points[1], points[2], points[3], resultWidth.toInt(), resultHeight.toInt())
                return Detection(previewWidth, previewHeight, points, !properties.isNotValidImage(quad.contour))
            } finally { quad.contour.release() }
        } finally { mat.release() }
    }

    private fun publishDetection(result: Detection) {
        val points=result.points
        val area=kotlin.math.abs(points.indices.sumOf { i ->
            val j=(i+1)%points.size; points[i].x*points[j].y-points[j].x*points[i].y })/2
        val lengths=points.indices.map { i ->
            val j=(i+1)%points.size; kotlin.math.hypot(points[i].x-points[j].x,points[i].y-points[j].y) }
        val ratio=(lengths[0]+lengths[2])/(lengths[1]+lengths[3]).coerceAtLeast(1.0)
        qualityHint.text = com.zynksoftware.documentscanner.common.utils.PreviewCaptureDiagnostics.guidance(
            area/(result.width*result.height),ratio)
        if(!result.valid) {
            scanCanvasView.clearShape()
            cancelAutoCapture()
        } else {
            if(!isAutoCaptureScheduled) scheduleAutoCapture()
            scanCanvasView.showShape(result.width, result.height, result.points)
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
        estimatedCapturePitch?.let { pitch ->
            diagnostic("CameraQuality: estimated captured row pitch=%.1fpx (preview-rule estimate)".format(pitch))
            if(pitch < 45) Toast.makeText(context, qualityHint.text, Toast.LENGTH_LONG).show()
        }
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
                capture.targetRotation = display?.rotation ?: android.view.Surface.ROTATION_0
                val photo = originalImageFile
                val outputOptions = ImageCapture.OutputFileOptions.Builder(photo).build()
                com.zynksoftware.documentscanner.common.utils.PreviewCaptureDiagnostics.freeze(SystemClock.elapsedRealtime())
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
                withContext(Dispatchers.IO) {
                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeFile(photo.absolutePath, bounds)
                    diagnostic("CameraQuality: actual captured resolution=${bounds.outWidth}x${bounds.outHeight}")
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

    private fun cleanupCamera() {
        cameraGeneration++ // invalidate queued callbacks BEFORE unbinding
        cancelAutoCapture()
        captureJob?.cancel()
        captureJob = null
        imageAnalysis?.clearAnalyzer()
        if(::lifecycleOwner.isInitialized) camera?.cameraInfo?.cameraState?.removeObservers(lifecycleOwner)
        preview?.setSurfaceProvider(null)
        cameraProvider?.unbindAll()
        analysisExecutor?.shutdown() // allow in-flight native work to finish and close its ImageProxy
        analysisExecutor = null
        imageAnalysis = null
        preview = null
        imageCapture = null
        camera = null
        cameraProvider = null
        publicationPending.set(0)
        isCapturing = false
        clearAndInvalidateCanvas()
        diagnostic("Camera: cleanup complete, executor shutdown")
    }

    override fun onDetachedFromWindow() {
        startRequested = false
        cleanupCamera()
        if(observerInstalled) lifecycleOwner.lifecycle.removeObserver(sessionObserver)
        observerInstalled = false
        if(activeView?.get() === this) activeView = null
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