package com.s25studio.camera.camera

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.RggbChannelVector
import android.os.Build
import android.util.Log
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraEffect
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionSessionConfig
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.concurrent.futures.await
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.s25studio.core.model.AeMode
import com.s25studio.core.model.AfMode
import com.s25studio.core.model.Control
import com.s25studio.core.model.ControlPlan
import com.s25studio.core.model.DeviceCapabilities
import com.s25studio.core.model.AwbMode
import com.s25studio.core.model.CameraExtension
import com.s25studio.core.model.CaptureSettings
import com.s25studio.core.model.FocusStrategy
import com.s25studio.core.model.ImageFormat
import com.s25studio.core.model.LensFacing
import com.s25studio.core.model.LensInfo
import com.s25studio.core.model.MeteringMode
import com.s25studio.core.model.SensorReadout
import com.s25studio.core.model.WhiteBalance
import com.s25studio.engine.color.ColorMath
import com.s25studio.engine.color.SensorWhiteBalance
import com.s25studio.engine.exposure.ExposureEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Live camera state exposed to the UI and Smart Director. */
data class CameraState(
    val bound: Boolean = false,
    val activeLens: LensInfo? = null,
    val zoomRatio: Float = 1f,
    val minZoom: Float = 1f,
    val maxZoom: Float = 1f,
    val readout: SensorReadout = SensorReadout(),
    val afLocked: Boolean = false,
    val supportsRawJpeg: Boolean = false,
    val supportsUltraHdr: Boolean = false,
    val manualActive: Boolean = false,
    val lookPreviewActive: Boolean = false,
    val error: String? = null,
)

/**
 * Camera Engine. CameraX owns the session lifecycle (preview, still capture, analysis); Camera2
 * interop applies manual sensor, white-balance and focus controls and reads per-frame metadata.
 * Every control is gated on the capabilities reported for the bound camera.
 */
@OptIn(ExperimentalCamera2Interop::class)
/**
 * How a flash photo is taken. Phones differ, and on the Galaxy S25 the first two app builds with flash
 * gave photos at ISO 50, 1/60 s that were far darker than without flash (self-test 38/255 against
 * 131/255), so the self-test tries each way on the phone and the app keeps the one that works.
 */
enum class FlashMethod(val label: String) {
    /** Flash fired by the camera, full pre-flash metering and 3A wait (CameraX MAXIMIZE_QUALITY). */
    PRE_FLASH("camera flash with full pre-flash metering"),
    /** CameraX turns the LED on as a torch, meters with it, then captures (FLASH_TYPE_USE_TORCH_AS_FLASH). */
    TORCH_AS_FLASH("LED lit through the metering and the shot"),
    /** The app turns the torch on, lets auto exposure settle on the lit scene, then captures without flash. */
    TORCH_SETTLE("torch on, exposure settles, then the shot"),
    /** The fast capture path the app used before (zero shutter lag or minimum latency). */
    FAST("fast capture path"),
}

class CameraController(private val context: Context, private val device: () -> DeviceCapabilities? = { null }) {
    /** How flash photos are taken; set from the self-test's result. */
    @Volatile var flashMethod: FlashMethod = FlashMethod.PRE_FLASH
    /** The current settings ask for flash (the capture pipeline is bound for it). */
    @Volatile var flashWanted: Boolean = false
    private var boundFlashConfig: String? = null
    private fun flashConfig(flash: Boolean) = if (!flash || flashMethod == FlashMethod.TORCH_SETTLE) "none" else flashMethod.name
    /** What the last [apply] asked the camera for, for the self-test and the photo's record. */
    @Volatile var lastPlan: ControlPlan? = null
        private set

    private val TAG = "S25Camera"
    /** How long the torch stays on before a torch-settle flash shot, for exposure and focus to settle. */
    private val TORCH_SETTLE_MS = 1200L
    /** Longest wait for single focus before a shot. */
    private val FOCUS_WAIT_MS = 1500L
    private val mainExecutor = ContextCompat.getMainExecutor(context)
    val cameraExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var preview: Preview? = null
    private var lens: LensInfo? = null
    @Volatile private var lastSettings: CaptureSettings? = null
    /** Surface.ROTATION_* of the device, so saved photos and scene analysis stay upright while the UI is locked to portrait. */
    @Volatile private var targetRotation: Int = android.view.Surface.ROTATION_0

    private val _state = MutableStateFlow(CameraState())
    val state: StateFlow<CameraState> = _state.asStateFlow()

    // Last AWB results, used as the baseline for manual Kelvin white balance.
    @Volatile private var lastGains: RggbChannelVector? = null
    @Volatile private var lastTransform: ColorSpaceTransform? = null
    @Volatile private var lastAppliedFormat: ImageFormat? = null

    private val captureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
            val gains = result.get(CaptureResult.COLOR_CORRECTION_GAINS)
            val awbMode = result.get(CaptureResult.CONTROL_AWB_MODE)
            if (gains != null && awbMode != CameraMetadata.CONTROL_AWB_MODE_OFF) {
                lastGains = gains
                lastTransform = result.get(CaptureResult.COLOR_CORRECTION_TRANSFORM)
            }
            val cct = gains?.let { estimateKelvin(it) }
            val af = result.get(CaptureResult.CONTROL_AF_STATE)
            val physId = boundPhysicalId
            val physResult = if (physId != null && Build.VERSION.SDK_INT >= 28) result.physicalCameraResults[physId] else null
            val readout = SensorReadout(
                iso = result.get(CaptureResult.SENSOR_SENSITIVITY),
                exposureNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME),
                focusDistanceDiopters = result.get(CaptureResult.LENS_FOCUS_DISTANCE),
                lensFocalLengthMm = (physResult ?: result).get(CaptureResult.LENS_FOCAL_LENGTH),
                apertureF = result.get(CaptureResult.LENS_APERTURE),
                awbCct = cct,
                zoomRatio = if (Build.VERSION.SDK_INT >= 30) result.get(CaptureResult.CONTROL_ZOOM_RATIO)?.let { it * zoomScale } else null,
                aeOff = result.get(CaptureResult.CONTROL_AE_MODE)?.let { it == CameraMetadata.CONTROL_AE_MODE_OFF },
                afOff = result.get(CaptureResult.CONTROL_AF_MODE)?.let { it == CameraMetadata.CONTROL_AF_MODE_OFF },
                awbOff = awbMode?.let { it == CameraMetadata.CONTROL_AWB_MODE_OFF },
                activePhysicalCameraId = if (physResult != null) physId else if (Build.VERSION.SDK_INT >= 29) result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID) else null,
                aeCompensationIndex = result.get(CaptureResult.CONTROL_AE_EXPOSURE_COMPENSATION),
                fromPhysicalStream = physResult != null,
                physicalResultIds = if (Build.VERSION.SDK_INT >= 28) result.physicalCameraResults.keys.sorted() else emptyList(),
            )
            val cur = _state.value
            // Throttle: only publish meaningful changes to avoid recomposition storms.
            if (readout != cur.readout || (af == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED) != cur.afLocked) {
                _state.value = cur.copy(readout = readout, afLocked = af == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED)
            }
        }
    }

    /** The last [bind], to go back to it after a photo with the phone's own processing; null once unbound. */
    private class Binding(val owner: LifecycleOwner, val surface: Preview.SurfaceProvider, val lens: LensInfo, val format: ImageFormat,
                          val analyzer: ImageAnalysis.Analyzer?, val effect: CameraEffect?, val physical: LensInfo?, val physicalZoomScale: Float)
    @Volatile private var binding: Binding? = null
    /** One change of the camera's configuration at a time: a lens or format change waits for a phone-processed photo. */
    private val bindLock = kotlinx.coroutines.sync.Mutex()

    suspend fun bind(
        owner: LifecycleOwner,
        surfaceProvider: Preview.SurfaceProvider,
        lensInfo: LensInfo,
        format: ImageFormat,
        analyzer: ImageAnalysis.Analyzer?,
        effect: CameraEffect?,
        physical: LensInfo? = null,
        physicalZoomScale: Float = 1f,
    ) = bindLock.withLock {
        val b = Binding(owner, surfaceProvider, lensInfo, format, analyzer, effect, physical, physicalZoomScale)
        binding = b
        bindNow(b)
    }

    private fun selectorFor(lensInfo: LensInfo, physical: LensInfo? = null): CameraSelector = CameraSelector.Builder()
        .requireLensFacing(if (lensInfo.facing == LensFacing.FRONT) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK)
        .addCameraFilter { infos -> infos.filter { Camera2CameraInfo.from(it).cameraId == lensInfo.cameraId }.ifEmpty { infos } }
        .also { if (physical != null && Build.VERSION.SDK_INT >= 28) it.setPhysicalCameraId(physical.cameraId) }
        .build()

    private suspend fun bindNow(b: Binding) {
        val owner = b.owner; val surfaceProvider = b.surface; val lensInfo = b.lens; val format = b.format
        val analyzer = b.analyzer; val effect = b.effect; val physical = b.physical; val physicalZoomScale = b.physicalZoomScale
        val p = provider ?: ProcessCameraProvider.awaitInstance(context).also { provider = it }
        p.unbindAll()
        lens = lensInfo
        val selector = selectorFor(lensInfo, physical)
        zoomScale = if (physical != null) physicalZoomScale else 1f
        boundPhysicalId = physical?.cameraId

        val previewBuilder = Preview.Builder()
        Camera2Interop.Extender(previewBuilder).setSessionCaptureCallback(captureCallback)
        // Let auto-exposure use slower shutter speeds in the dark (e.g. 10-30 fps instead of a fixed
        // 24-30), so the preview isn't nearly black at max ISO. Chosen from the ranges the camera reports.
        lowLightFpsRange(lensInfo)?.let {
            Camera2Interop.Extender(previewBuilder).setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, android.util.Range(it.lower, it.upper))
        }
        val pv = previewBuilder.build().also { it.surfaceProvider = surfaceProvider }

        val analysis = analyzer?.let {
            ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(
                    ResolutionStrategy(android.util.Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build())
                .setTargetRotation(targetRotation)
                .build().also { a -> a.setAnalyzer(cameraExecutor, it) }
        }

        // Probe output formats for this camera before building ImageCapture.
        val camInfo = p.availableCameraInfos.firstOrNull { Camera2CameraInfo.from(it).cameraId == lensInfo.cameraId }
        val capCaps = camInfo?.let { runCatching { ImageCapture.getImageCaptureCapabilities(it) }.getOrNull() }
        val rawJpeg = capCaps?.supportedOutputFormats?.contains(ImageCapture.OUTPUT_FORMAT_RAW_JPEG) == true
        val ultraHdr = capCaps?.supportedOutputFormats?.contains(ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR) == true

        // Shutter lag: MAXIMIZE_QUALITY runs a full auto-exposure precapture sequence and waits for 3A
        // to settle before every shot (most of the delay felt on the S25). Fast capture uses zero
        // shutter lag where the camera supports it (the frame already in the ring buffer when the
        // button is pressed), otherwise MINIMIZE_LATENCY. RAW and Ultra HDR keep MAXIMIZE_QUALITY.
        val plainJpeg = !(format.needsRaw && rawJpeg) && !(format == ImageFormat.ULTRA_HDR && ultraHdr)
        val flashCfg = flashConfig(flashWanted)
        val captureMode = when {
            // A flash shot needs the full pre-flash sequence; the fast paths skip or shorten it.
            flashCfg == FlashMethod.PRE_FLASH.name || flashCfg == FlashMethod.TORCH_AS_FLASH.name -> ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
            !fastCapture || !plainJpeg -> ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
            camInfo?.isZslSupported == true -> ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG
            else -> ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
        }
        boundFastCapture = fastCapture
        boundCaptureMode = captureMode
        boundFlashConfig = flashCfg
        val icBuilder = ImageCapture.Builder()
            .setCaptureMode(captureMode)
            .setJpegQuality(100)
            .setTargetRotation(targetRotation)
            .also { if (flashCfg == FlashMethod.TORCH_AS_FLASH.name) it.setFlashType(ImageCapture.FLASH_TYPE_USE_TORCH_AS_FLASH) }
        when {
            format.needsRaw && rawJpeg -> icBuilder.setOutputFormat(ImageCapture.OUTPUT_FORMAT_RAW_JPEG)
            format == ImageFormat.ULTRA_HDR && ultraHdr -> icBuilder.setOutputFormat(ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR)
        }
        val ic = icBuilder.build()

        val group = UseCaseGroup.Builder().addUseCase(pv).addUseCase(ic)
        analysis?.let { group.addUseCase(it) }
        effect?.let { group.addEffect(it) }

        val cam = try {
            p.bindToLifecycle(owner, selector, group.build())
        } catch (t: Throwable) {
            Log.w(TAG, "Bind with all use cases failed, retrying without effect/analysis", t)
            p.unbindAll()
            val g2 = UseCaseGroup.Builder().addUseCase(pv).addUseCase(ic).build()
            _state.value = _state.value.copy(error = "Reduced camera configuration: ${t.message}")
            p.bindToLifecycle(owner, selector, g2)
        }
        camera = cam; imageCapture = ic; imageAnalysis = analysis; preview = pv
        lastSettings = null
        requestedZoom = null
        lastAppliedFormat = format
        val zoom = cam.cameraInfo.zoomState.value
        _state.value = _state.value.copy(
            bound = true, activeLens = lensInfo,
            // With a physical stream the pinch range stays the logical camera's, so you can zoom back out
            // (the view model rebinds to the logical camera below the telephoto's zoom).
            zoomRatio = (zoom?.zoomRatio ?: 1f) * zoomScale,
            minZoom = if (physical != null) lensInfo.zoomRatioRange.lower else zoom?.minZoomRatio ?: 1f,
            maxZoom = if (physical != null) maxOf(lensInfo.zoomRatioRange.upper, (zoom?.maxZoomRatio ?: 1f) * zoomScale) else zoom?.maxZoomRatio ?: 1f,
            supportsRawJpeg = rawJpeg, supportsUltraHdr = ultraHdr, lookPreviewActive = effect != null,
        )
    }

    private fun lowLightFpsRange(l: LensInfo): com.s25studio.core.model.IntRangeS? =
        l.previewFpsRanges.filter { it.upper in 24..30 }.minWithOrNull(compareBy({ it.lower }, { -it.upper }))
            ?.takeIf { it.lower < it.upper }

    /**
     * The camera screen is locked to portrait like a stock camera app; the physical device rotation
     * is passed here so captures (EXIF / pixel orientation) and analysis frames follow the phone.
     */
    fun setTargetRotation(rotation: Int) {
        if (rotation == targetRotation) return
        targetRotation = rotation
        imageCapture?.targetRotation = rotation
        imageAnalysis?.targetRotation = rotation
    }

    fun unbind() {
        binding = null
        provider?.unbindAll()
        camera = null
        _state.value = _state.value.copy(bound = false)
    }

    /** Prefer a short shutter lag over the camera's slower "maximum quality" capture sequence. */
    @Volatile var fastCapture: Boolean = true
    /** Stock / Balanced / Natural: how much of the camera's own noise reduction and sharpening is used. */
    @Volatile var processing: com.s25studio.core.model.ProcessingLevel = com.s25studio.core.model.ProcessingLevel.STOCK
    /** Settings > Optical stabilisation. Off only for tripod work. */
    @Volatile var opticalStabilizationAllowed: Boolean = true
    private var boundFastCapture: Boolean? = null
    /** The ImageCapture mode in use (for the self-test and diagnostics). */
    var boundCaptureMode: Int = ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
        private set

    fun needsRebind(format: ImageFormat, flash: Boolean = flashWanted): Boolean {
        if (boundFastCapture != null && boundFastCapture != fastCapture) return true
        if (boundFlashConfig != null && boundFlashConfig != flashConfig(flash)) return true
        val last = lastAppliedFormat ?: return true
        fun cls(f: ImageFormat) = when { f.needsRaw -> 1; f == ImageFormat.ULTRA_HDR -> 2; else -> 0 }
        return cls(last) != cls(format)
    }

    /** Last zoom sent to the camera; null after a (re)bind so the next apply always sends it. */
    @Volatile private var requestedZoom: Float? = null
    /**
     * When streaming straight from a physical lens (e.g. the 3x telephoto), that lens's 1.0 zoom is the
     * logical camera's [zoomScale]. Zoom values in and out of the controller stay in logical units.
     */
    @Volatile private var zoomScale: Float = 1f
    @Volatile var boundPhysicalId: String? = null
        private set
    @Volatile private var zoomRetriedFor: Float? = null

    fun setZoom(ratio: Float) {
        val cam = camera ?: return
        val z = cam.cameraInfo.zoomState.value
        val r = (ratio / zoomScale).coerceIn(z?.minZoomRatio ?: 1f, z?.maxZoomRatio ?: 1f) * zoomScale
        requestedZoom = r
        val future = cam.cameraControl.setZoomRatio(r / zoomScale)
        // A newer zoom request cancels this one, which is fine; any other failure (camera not ready
        // during a rebind) clears the request so the next apply retries it.
        future.addListener({
            runCatching { future.get() }.onFailure { e ->
                if (e !is java.util.concurrent.CancellationException && e.cause !is androidx.camera.core.CameraControl.OperationCanceledException && requestedZoom == r) requestedZoom = null
            }
        }, cameraExecutor)
        _state.value = _state.value.copy(zoomRatio = r)
    }

    fun setFlash(on: Boolean) {
        flashWanted = on
        imageCapture?.flashMode = if (on && flashMethod != FlashMethod.TORCH_SETTLE) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF
    }

    /** Torch-settle flash: LED on, let auto exposure and focus settle on the lit scene, take the shot, LED off. */
    private suspend fun <T> withTorchIfNeeded(block: suspend () -> T): T {
        val cam = camera
        if (!flashWanted || flashMethod != FlashMethod.TORCH_SETTLE || cam == null) return block()
        runCatching { cam.cameraControl.enableTorch(true).await() }
        kotlinx.coroutines.delay(TORCH_SETTLE_MS)
        try { return block() } finally { runCatching { cam.cameraControl.enableTorch(false).await() } }
    }

    /** Tap to focus/meter at normalised preview coordinates. */
    /**
     * Tap to focus/meter, or a persistent metering region for spot/centre-weighted metering.
     * Only the automatic loops that are actually running are touched: a manual focus distance,
     * manual exposure or manual white balance is never overridden by a tap.
     */
    /**
     * Turns a tap on the viewfinder (0..1 of its width and height) into a focus point; set by the camera
     * screen from its PreviewView, which knows the sensor's rotation, the front camera's mirroring and the
     * bars around the picture. Called on the main thread.
     */
    @Volatile var viewPoint: ((x: Float, y: Float, size: Float) -> androidx.camera.core.MeteringPoint?)? = null

    /**
     * Focus and meter at ([x], [y]). With [fromView] it is a tap on the viewfinder; otherwise a point of the
     * upright analysis picture (faces and objects from ML Kit), which is turned to the sensor's orientation
     * here. Before preview.46 both went to the camera as if they were sensor coordinates, so on the S25
     * (sensor turned 90 degrees) a tap off the centre focused somewhere else.
     */
    fun focusAt(x: Float, y: Float, metering: MeteringMode, persistent: Boolean = false, fromView: Boolean = false) {
        val cam = camera ?: return
        val s = lastSettings
        fun at(size: Float): androidx.camera.core.MeteringPoint {
            if (fromView) viewPoint?.invoke(x, y, size)?.let { return it }
            val rotation = runCatching { cam.cameraInfo.getSensorRotationDegrees(targetRotation) }.getOrDefault(0)
            val (u, v) = com.s25studio.core.model.FocusPoint.toSensor(x, y, rotation)
            return SurfaceOrientedMeteringPointFactory(1f, 1f).createPoint(u, v, size)
        }
        val point = at(if (metering == MeteringMode.SPOT) 0.05f else 0.15f)
        if (!persistent) lastPoint = Triple(at(0.05f), at(0.15f), System.currentTimeMillis())
        var flags = 0
        if (s == null || s.focus is FocusStrategy.Continuous || s.focus is FocusStrategy.Single || s.focus is FocusStrategy.SubjectTracking) flags = flags or FocusMeteringAction.FLAG_AF
        if (s == null || !s.isManualExposure) flags = flags or FocusMeteringAction.FLAG_AE
        if (s == null || s.whiteBalance == WhiteBalance.Auto) flags = flags or FocusMeteringAction.FLAG_AWB
        if (flags == 0) return
        val builder = FocusMeteringAction.Builder(point, flags)
        if (persistent) builder.disableAutoCancel() else builder.setAutoCancelDuration(5, java.util.concurrent.TimeUnit.SECONDS)
        cam.cameraControl.startFocusAndMetering(builder.build())
    }

    /** The last focus point, as a spot and as a wider area, with when it was set. */
    @Volatile private var lastPoint: Triple<androidx.camera.core.MeteringPoint, androidx.camera.core.MeteringPoint, Long>? = null

    private fun startSingleFocus(s: CaptureSettings): com.google.common.util.concurrent.ListenableFuture<androidx.camera.core.FocusMeteringResult>? {
        val cam = camera ?: return null
        val last = lastPoint?.takeIf { System.currentTimeMillis() - it.third < 10_000 }
        val spot = s.metering != MeteringMode.MATRIX
        var flags = FocusMeteringAction.FLAG_AF
        if (spot && !s.isManualExposure) flags = flags or FocusMeteringAction.FLAG_AE
        if (spot && s.whiteBalance == WhiteBalance.Auto) flags = flags or FocusMeteringAction.FLAG_AWB
        val spotSize = s.metering == MeteringMode.SPOT
        val point = last?.let { if (spotSize) it.first else it.second }
            ?: SurfaceOrientedMeteringPointFactory(1f, 1f).createPoint(0.5f, 0.5f, if (spotSize) 0.05f else 0.15f)
        return cam.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(point, flags).disableAutoCancel().build())
    }

    /**
     * Single focus only moves the lens when told to: focus now, before the shot. Without it the S25 saved a
     * whole sky out of focus (preview.44, Food mode). The other focus modes need nothing. Never holds a shot for long.
     */
    suspend fun focusForShot() {
        val s = lastSettings ?: return
        val range = com.s25studio.core.model.FocusRange.at(device(), lens ?: return, _state.value.zoomRatio, _state.value.readout)
        if (!com.s25studio.core.model.FocusRange.needsFocusBeforeShot(s.focus, range, flashFocuses = flashWanted && flashMethod == FlashMethod.PRE_FLASH)) return
        // As during the shot itself, a settings change waits: it would restart the camera's request and lose the focus.
        runCatching { whileCapturing { kotlinx.coroutines.withTimeoutOrNull(FOCUS_WAIT_MS) { startSingleFocus(s)?.await() } } }
            .onFailure { if (it is kotlinx.coroutines.CancellationException && it !is androidx.camera.core.CameraControl.OperationCanceledException) throw it; Log.w(TAG, "focus before the shot failed", it) }
    }

    /**
     * Apply capture settings. Manual exposure/WB/focus are only used when the bound lens reports the
     * corresponding capability; otherwise the closest automatic behaviour is used.
     */
    suspend fun apply(s: CaptureSettings) {
        // A settings change while a picture is being taken restarts the camera's repeating request in the
        // middle of the flash pre-metering and focus/exposure sequence: keep it until the shot is done.
        if (capturing || held > 0) { pendingApply = s; return }
        val cam = camera ?: return
        val l = lens ?: return
        val c2 = Camera2CameraControl.from(cam.cameraControl)
        val b = CaptureRequestOptions.Builder()
        var manual = false

        // What each control asks of the camera, decided in one tested place (core ControlPlan): the
        // focus range follows the physical lens in use, flash asks for the flash AE mode, and anything
        // the lens can't do falls back to auto instead of a request the camera ignores.
        val plan = ControlPlan.of(s, l, device(), _state.value.readout, kelvinCalibrated = lastGains != null && lastTransform != null && sensorWb != null)
        lastPlan = plan

        // ---- Exposure ----
        if (plan.aeMode == AeMode.OFF) {
            manual = true
            b.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            b.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, plan.iso!!)
            val t = plan.exposureNs!!
            b.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, t)
            // Frame duration must be at least the exposure time.
            b.setCaptureRequestOption(CaptureRequest.SENSOR_FRAME_DURATION, maxOf(t, 33_333_333L))
        }
        // In auto exposure the AE mode is left to CameraX. With flash on it switches to the flash AE mode
        // and runs the flash pre-metering for the shot itself; an AE mode from the app replaces CameraX's
        // (preview.37 forced plain ON, so the flash never fired; preview.38 forced the flash mode into
        // every preview frame and flash photos came out ISO 50, 1/60 s and dark on the S25).

        // ---- White balance ----
        val wb = s.whiteBalance
        if (plan.kelvin != null && wb is WhiteBalance.Kelvin) applyKelvin(b, wb, l)
        else b.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, awbConst(plan.awbMode))

        // ---- Focus ----
        when (plan.afMode) {
            AfMode.OFF -> manualFocus(b, plan.focusDiopters ?: 0f)
            AfMode.AUTO -> b.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_AUTO)
            else -> b.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
        }

        // ---- Processing quality ----
        // Only modes this lens reports are ever requested (see Camera2Modes.forLevel).
        val (nrMode, edgeMode) = com.s25studio.core.model.Camera2Modes.forLevel(processing, l.noiseReductionModes, l.edgeModes, s.noiseReductionHighQuality)
        nrMode?.let { b.setCaptureRequestOption(CaptureRequest.NOISE_REDUCTION_MODE, it) }
        edgeMode?.let { b.setCaptureRequestOption(CaptureRequest.EDGE_MODE, it) }
        if (l.opticalStabilization) {
            b.setCaptureRequestOption(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                if (s.stabilization && opticalStabilizationAllowed) CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON else CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF)
        }

        // Zoom is also written straight into the repeating request (API 30+). On the S25 the live
        // preview sometimes kept 1.0x even though CameraX's zoom had been set; the self-test, which
        // applies the same settings, did zoom. Sending CONTROL_ZOOM_RATIO with every options update
        // makes the request itself carry the zoom.
        if (Build.VERSION.SDK_INT >= 30) {
            val z = cam.cameraInfo.zoomState.value
            val camZoom = if (zoomScale == 1f) l.zoomRatioRange.clamp(s.zoomRatio)
                else (s.zoomRatio / zoomScale).coerceIn(z?.minZoomRatio ?: 1f, z?.maxZoomRatio ?: 1f)
            b.setCaptureRequestOption(CaptureRequest.CONTROL_ZOOM_RATIO, camZoom)
        }
        runCatching { c2.setCaptureRequestOptions(b.build()).await() }.onFailure { Log.w(TAG, "apply options failed", it) }

        plan.evIndex?.let { idx -> runCatching { cam.cameraControl.setExposureCompensationIndex(idx).await() } }
        setFlash(plan.flash)
        val prev = lastSettings
        lastSettings = s
        // Only touch metering regions when the metering choice (or what is automatic) changed, so a
        // tap-to-focus survives unrelated updates such as zoom or live calibration.
        // Moving the manual focus slider changes only the distance: that must not restart metering.
        fun focusKind(f: FocusStrategy) = if (f is FocusStrategy.Manual) "manual" else f.toString()
        val meteringChanged = prev == null || prev.metering != s.metering || focusKind(prev.focus) != focusKind(s.focus) ||
            prev.isManualExposure != s.isManualExposure || prev.whiteBalance != s.whiteBalance
        if (meteringChanged) {
            if (s.metering == MeteringMode.MATRIX || Control.METERING in plan.unavailable) cam.cameraControl.cancelFocusAndMetering()
            else focusAt(0.5f, 0.5f, s.metering, persistent = true)
            // Chosen just now: focus once, so the live view isn't left at the old distance.
            if (s.focus == FocusStrategy.Single) startSingleFocus(s)
        }
        // Re-send zoom when it changed, after a rebind, or when the camera reports a different ratio
        // than requested (e.g. a request lost while the camera was reconfiguring).
        val reported = _state.value.readout.zoomRatio
        val drifted = reported != null && requestedZoom != null && kotlin.math.abs(reported - requestedZoom!!) > 0.03f * maxOf(1f, requestedZoom!!)
        // Retry a drifted zoom once per request: some HALs (Galaxy S25) always report 1.0 in results
        // after a lens switch, and re-sending forever would not change that.
        val retry = drifted && zoomRetriedFor != requestedZoom
        if (retry) zoomRetriedFor = requestedZoom
        if (requestedZoom == null || s.zoomRatio != requestedZoom || retry) setZoom(s.zoomRatio)
        _state.value = _state.value.copy(manualActive = manual)
    }

    private fun manualFocus(b: CaptureRequestOptions.Builder, diopters: Float) {
        b.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
        b.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, diopters)
    }

    /** Calibrated white-balance model for the bound lens; null when the HAL reports no colour matrices. */
    private val sensorWb: SensorWhiteBalance?
        get() {
            val l = lens ?: return null
            if (wbFor !== l) { wbFor = l; wbModel = l.colorCalibration?.let { runCatching { SensorWhiteBalance(it) }.getOrNull() } }
            return wbModel
        }
    @Volatile private var wbFor: LensInfo? = null
    @Volatile private var wbModel: SensorWhiteBalance? = null
    @Volatile private var lastKelvinKey = 0L
    @Volatile private var lastKelvin: Int? = null

    /**
     * Colour temperature implied by the camera's white-balance gains, using the sensor's own colour
     * calibration. Returns null when the camera does not report calibration: in that case we show
     * "Auto" instead of inventing a number. Cached because gains barely change between frames.
     */
    private fun estimateKelvin(g: RggbChannelVector): Int? {
        val model = sensorWb ?: return null
        val green = (g.greenEven + g.greenOdd) / 2f
        val key = ((g.red / green * 200).toInt().toLong() shl 20) or (g.blue / green * 200).toInt().toLong()
        if (key == lastKelvinKey && lastKelvin != null) return lastKelvin
        return model.kelvinFromGains(g.red, green, g.blue).also { lastKelvinKey = key; lastKelvin = it }
    }

    /**
     * Kelvin white balance. With MANUAL_POST_PROCESSING and the sensor's colour calibration, AWB is
     * turned off and the gains that neutralise a [wb.kelvin] light are computed from the calibration
     * matrices (DNG method); tint scales green. Without calibration the nearest AWB preset is used,
     * because guessing gains from sRGB white points gave strong colour casts on real phones.
     */
    private fun applyKelvin(b: CaptureRequestOptions.Builder, wb: WhiteBalance.Kelvin, l: LensInfo) {
        val base = lastGains; val xf = lastTransform; val model = sensorWb
        if (l.supportsManualPostProcessing && base != null && xf != null && model != null) {
            val g = model.gains(wb.kelvin.toFloat())
            val t0 = ColorMath.whiteBalanceGains(wb.kelvin.toFloat())
            val t1 = ColorMath.whiteBalanceGains(wb.kelvin.toFloat(), wb.tint.toFloat())
            val green = base.greenEven
            val r = green * g[0] * (t1[0] / t0[0])
            val bl = green * g[2] * (t1[2] / t0[2])
            b.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_OFF)
            b.setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_MODE, CameraMetadata.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX)
            b.setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_GAINS, RggbChannelVector(r, base.greenEven, base.greenOdd, bl))
            b.setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_TRANSFORM, xf)
        } else {
            val preset = nearestAwbPreset(wb.kelvin, l)
            b.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, awbConst(preset))
        }
    }

    private fun nearestAwbPreset(k: Int, l: LensInfo): AwbMode = ControlPlan.nearestAwbPreset(k, l)

    private fun awbConst(m: AwbMode) = when (m) {
        AwbMode.OFF -> CameraMetadata.CONTROL_AWB_MODE_OFF; AwbMode.AUTO -> CameraMetadata.CONTROL_AWB_MODE_AUTO
        AwbMode.INCANDESCENT -> CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT; AwbMode.FLUORESCENT -> CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT
        AwbMode.WARM_FLUORESCENT -> CameraMetadata.CONTROL_AWB_MODE_WARM_FLUORESCENT; AwbMode.DAYLIGHT -> CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT
        AwbMode.CLOUDY_DAYLIGHT -> CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT; AwbMode.TWILIGHT -> CameraMetadata.CONTROL_AWB_MODE_TWILIGHT
        AwbMode.SHADE -> CameraMetadata.CONTROL_AWB_MODE_SHADE
    }

    /** Lock AE/AWB at their current values (used during multi-frame stacks). */
    suspend fun lockAutoExposure(lock: Boolean) {
        val cam = camera ?: return
        val b = CaptureRequestOptions.Builder()
            .setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, lock)
            .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, lock)
        runCatching { Camera2CameraControl.from(cam.cameraControl).addCaptureRequestOptions(b.build()).await() }
    }

    /** Set a temporary manual exposure for one bracket frame (keeps other options). */
    suspend fun setExposureOverride(iso: Int, shutterNs: Long) {
        val cam = camera ?: return
        val l = lens ?: return
        if (!l.supportsManualSensor) return
        val t = l.exposureTimeRangeNs!!.clamp(shutterNs)
        val b = CaptureRequestOptions.Builder()
            .setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            .setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, l.isoRange!!.clamp(iso))
            .setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, t)
            .setCaptureRequestOption(CaptureRequest.SENSOR_FRAME_DURATION, maxOf(t, 33_333_333L))
        runCatching { Camera2CameraControl.from(cam.cameraControl).addCaptureRequestOptions(b.build()).await() }
    }

    /**
     * Frames of the moon: the lens at infinity ([infinity] true), where autofocus (false) may hunt in a black sky, or as it is (null), and sunlight's white
     * balance ([daylight]), because the moon is lit by the sun and auto would turn an orange one grey. [apply] ends both.
     */
    suspend fun moonOverride(infinity: Boolean?, daylight: Boolean) {
        val cam = camera ?: return
        val b = CaptureRequestOptions.Builder()
        if (infinity == true) manualFocus(b, 0f)
        else if (infinity == false) b.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
        if (daylight) b.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, awbConst(AwbMode.DAYLIGHT))
        runCatching { Camera2CameraControl.from(cam.cameraControl).addCaptureRequestOptions(b.build()).await() }.onFailure { Log.w(TAG, "moon focus failed", it) }
    }

    /** Set exposure compensation in EV (auto-exposure path for bracketing without manual sensor). */
    suspend fun setEv(ev: Float) {
        val cam = camera ?: return
        val l = lens ?: return
        runCatching { cam.cameraControl.setExposureCompensationIndex(ExposureEngine.evToCompensationIndex(ev, l)).await() }
    }

    @Volatile private var capturing = false
    @Volatile private var pendingApply: CaptureSettings? = null

    private suspend fun <T> whileCapturing(block: suspend () -> T): T {
        capturing = true
        try { return block() } finally {
            capturing = false
            if (held == 0) pendingApply?.let { pendingApply = null; apply(it) }
        }
    }

    @Volatile private var held = 0

    /**
     * From here to [endSequence] several frames are taken at their own exposures. A settings change in between (a new lens in
     * use, zoom, tracking) waits: it would put auto exposure back halfway and spoil the frames still to come.
     */
    fun beginSequence() { held++ }

    /** Ends it and applies what changed meanwhile, or else [restore]. */
    suspend fun endSequence(restore: CaptureSettings?) {
        held = (held - 1).coerceAtLeast(0)
        if (held > 0) return
        val next = pendingApply ?: restore
        pendingApply = null
        next?.let { apply(it) }
    }

    /** Capture a JPEG to a file (CameraX writes EXIF incl. orientation). */
    suspend fun captureJpegToFile(file: File): File = whileCapturing { withTorchIfNeeded { captureJpegNow(file) } }

    private suspend fun captureJpegNow(file: File): File {
        val ic = imageCapture ?: error("Camera not ready")
        return suspendCancellableCoroutine { cont ->
            ic.takePicture(ImageCapture.OutputFileOptions.Builder(file).build(), cameraExecutor, object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) { if (cont.isActive) cont.resume(file) }
                override fun onError(exception: ImageCaptureException) { if (cont.isActive) cont.resumeWithException(exception) }
            })
        }
    }

    /**
     * RAW + JPEG capture: DNG goes straight to MediaStore (CameraX writes the DNG with its metadata),
     * JPEG to [jpegFile] for look processing. Returns the DNG uri, or null if RAW was not produced.
     */
    @SuppressLint("RestrictedApi")
    suspend fun captureRawAndJpeg(rawOptions: ImageCapture.OutputFileOptions, jpegFile: File): android.net.Uri? = whileCapturing { withTorchIfNeeded { captureRawAndJpegNow(rawOptions, jpegFile) } }

    @SuppressLint("RestrictedApi")
    private suspend fun captureRawAndJpegNow(rawOptions: ImageCapture.OutputFileOptions, jpegFile: File): android.net.Uri? {
        val ic = imageCapture ?: error("Camera not ready")
        var rawUri: android.net.Uri? = null
        var remaining = 2
        return suspendCancellableCoroutine { cont ->
            ic.takePicture(rawOptions, ImageCapture.OutputFileOptions.Builder(jpegFile).build(), cameraExecutor, object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    val uri = output.savedUri
                    if (uri != null && uri.scheme == "content") rawUri = uri
                    remaining--
                    if (remaining == 0 && cont.isActive) cont.resume(rawUri)
                }
                override fun onError(exception: ImageCaptureException) { if (cont.isActive) cont.resumeWithException(exception) }
            })
        }
    }

    // ---------------- The phone's own processing (camera extensions) ----------------

    /**
     * What the phone maker's processing offers to other apps for one camera. [cameraX] is what this app can use;
     * [camera2] lists Android's own numbers for the same, with any extra ones the maker defined (Android 17 allows that).
     */
    data class PhoneModes(val cameraX: Set<CameraExtension>, val camera2: List<Int>, val nightMs: android.util.Range<Long>?, val problem: String? = null,
                          /** Zoom the phone's Night mode allows, known once it took a photo. */
                          val nightZoom: ClosedFloatingPointRange<Float>? = null)

    private val _phoneModes = MutableStateFlow<Map<String, PhoneModes>>(emptyMap())
    /** By camera id; a camera is missing until it has been asked. */
    val phoneModes: StateFlow<Map<String, PhoneModes>> = _phoneModes.asStateFlow()

    /** Photos with the phone's processing that failed in a row. After [MAX_PHONE_FAILURES] the app stops trying until it restarts. */
    @Volatile private var phoneFailures = 0

    /** The phone's own Night processing can take a photo on this camera at the current zoom. */
    fun offersPhoneNight(lensInfo: LensInfo): Boolean {
        val m = _phoneModes.value[lensInfo.cameraId] ?: return false
        return phoneFailures < MAX_PHONE_FAILURES && CameraExtension.NIGHT in m.cameraX && m.nightZoom?.let { _state.value.zoomRatio in it } != false
    }

    private var extensions: ExtensionsManager? = null

    private suspend fun extensionsManager(): ExtensionsManager {
        extensions?.let { return it }
        val p = provider ?: ProcessCameraProvider.awaitInstance(context).also { provider = it }
        return ExtensionsManager.getInstanceAsync(context, p).await().also { extensions = it }
    }

    /** Asks once per camera which of the phone's own processing modes other apps may use. */
    suspend fun findPhoneModes(lensInfo: LensInfo) {
        if (lensInfo.cameraId in _phoneModes.value) return
        val camera2 = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            if (Build.VERSION.SDK_INT < 31) emptyList() else runCatching {
                context.getSystemService(android.hardware.camera2.CameraManager::class.java).getCameraExtensionCharacteristics(lensInfo.cameraId).supportedExtensions.toList()
            }.onFailure { Log.w(TAG, "camera2 extensions of ${lensInfo.cameraId}", it) }.getOrDefault(emptyList())
        }
        val found = runCatching {
            val m = extensionsManager()
            val selector = selectorFor(lensInfo)
            val modes = CameraExtension.entries.filter { m.isExtensionAvailable(selector, extensionMode(it)) }.toSet()
            val time = if (CameraExtension.NIGHT in modes) runCatching { m.getEstimatedCaptureLatencyRange(selector, ExtensionMode.NIGHT) }.getOrNull() else null
            PhoneModes(modes, camera2, time)
        }.getOrElse { e ->
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.w(TAG, "extensions of ${lensInfo.cameraId}", e)
            PhoneModes(emptySet(), camera2, null, e.message ?: e.javaClass.simpleName)
        }
        _phoneModes.value = _phoneModes.value + (lensInfo.cameraId to found)
    }

    private fun extensionMode(e: CameraExtension): Int = when (e) {
        CameraExtension.NIGHT -> ExtensionMode.NIGHT
        CameraExtension.HDR -> ExtensionMode.HDR
        CameraExtension.BOKEH -> ExtensionMode.BOKEH
        CameraExtension.FACE_RETOUCH -> ExtensionMode.FACE_RETOUCH
        CameraExtension.AUTO -> ExtensionMode.AUTO
    }

    /**
     * One photo taken and processed by the phone's own Night mode. The extension runs in a camera session of its own, without
     * scene analysis or manual controls, so the camera is switched to it for the photo and back afterwards, whatever happens.
     * Throws when the phone won't do it; the caller then takes the photo its own way.
     */
    suspend fun capturePhoneNight(file: File, onProgress: (Int) -> Unit): PhoneNightTimes =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
            val settings = lastSettings
            beginSequence()
            try {
                bindLock.withLock {
                    val start = android.os.SystemClock.elapsedRealtime()
                    var pressed = start; var saved = start
                    phoneNightLocked(file, onProgress, { pressed = android.os.SystemClock.elapsedRealtime() }, { saved = android.os.SystemClock.elapsedRealtime() })
                    PhoneNightTimes(pressed - start, saved - pressed, android.os.SystemClock.elapsedRealtime() - saved)
                }
            } finally {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { endSequence(settings) }
            }
        }

    /** Where the time of a phone night photo goes: switching to it with metering and focus, the photo itself, and switching back. */
    data class PhoneNightTimes(val switchMs: Long, val photoMs: Long, val backMs: Long) {
        override fun toString() = "%.1f s to switch and focus, %.1f s for the photo, %.1f s to switch back".format(switchMs / 1000.0, photoMs / 1000.0, backMs / 1000.0)
    }

    private suspend fun phoneNightLocked(file: File, onProgress: (Int) -> Unit, onPress: () -> Unit, onSaved: () -> Unit) {
        val back = binding ?: error("Camera not ready")
        val p = provider ?: error("Camera not ready")
        val zoom = _state.value.zoomRatio
        val focus = lastPoint?.takeIf { System.currentTimeMillis() - it.third < 10_000 }?.second
        var zoomRefused = false
        try {
            kotlinx.coroutines.withTimeout(PHONE_NIGHT_TIMEOUT_MS) {
                val manager = extensionsManager()
                val pv = Preview.Builder().build().also { it.surfaceProvider = back.surface }
                val ic = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).setJpegQuality(100).setTargetRotation(targetRotation).build()
                p.unbindAll()
                val cam = p.bindToLifecycle(back.owner, selectorFor(back.lens), ExtensionSessionConfig(ExtensionMode.NIGHT, manager, pv, ic))
                val z = cam.cameraInfo.zoomState.value
                if (z != null) _phoneModes.value[back.lens.cameraId]?.let { _phoneModes.value = _phoneModes.value + (back.lens.cameraId to it.copy(nightZoom = (z.minZoomRatio - 0.01f)..(z.maxZoomRatio + 0.01f))) }
                if (kotlin.math.abs(zoom - 1f) > 0.01f) {
                    val lo = z?.minZoomRatio ?: 1f; val hi = z?.maxZoomRatio ?: 1f
                    if (zoom < lo - 0.01f || zoom > hi + 0.01f) {
                        // Not a fault: remembered, so the next photo at this zoom goes straight to the app's own way.
                        zoomRefused = true
                        error("its zoom is %.1fx to %.1fx".format(lo, hi))
                    }
                    cam.cameraControl.setZoomRatio(zoom.coerceIn(lo, hi)).await()
                }
                // The new session starts metering and focusing from nothing.
                kotlinx.coroutines.delay(PHONE_NIGHT_SETTLE_MS)
                if (focus != null) {
                    val action = FocusMeteringAction.Builder(focus, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE).disableAutoCancel().build()
                    if (cam.cameraInfo.isFocusMeteringSupported(action)) runCatching { kotlinx.coroutines.withTimeoutOrNull(FOCUS_WAIT_MS) { cam.cameraControl.startFocusAndMetering(action).await() } }
                }
                onPress()
                suspendCancellableCoroutine<Unit> { cont ->
                    ic.takePicture(ImageCapture.OutputFileOptions.Builder(file).build(), cameraExecutor, object : ImageCapture.OnImageSavedCallback {
                        override fun onImageSaved(output: ImageCapture.OutputFileResults) { if (cont.isActive) cont.resume(Unit) }
                        override fun onError(exception: ImageCaptureException) { if (cont.isActive) cont.resumeWithException(exception) }
                        override fun onCaptureProcessProgressed(progress: Int) { onProgress(progress) }
                    })
                }
                onSaved()
            }
            phoneFailures = 0
        } catch (t: Throwable) {
            val timedOut = t is kotlinx.coroutines.TimeoutCancellationException
            // Leaving the camera screen isn't the phone's fault.
            if (binding != null && !zoomRefused && (timedOut || t !is kotlinx.coroutines.CancellationException)) phoneFailures++
            Log.w(TAG, "phone night photo failed", t)
            // A timeout is a CancellationException, which would silently end the caller instead of falling back.
            if (timedOut) error("no photo within ${PHONE_NIGHT_TIMEOUT_MS / 1000} s")
            throw t
        } finally {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                // Unbound meanwhile (the camera screen was left): leave it so.
                val b = binding
                if (b == null) p.unbindAll()
                else runCatching { bindNow(b) }.onFailure { e -> _state.value = _state.value.copy(error = "Camera error: ${e.message}") }
            }
        }
    }

    fun shutdown() {
        provider?.unbindAll()
        cameraExecutor.shutdown()
    }
}

/** Longest wait for a photo with the phone's own night processing, from the switch to it until the file is there. The S25 took 8.8 s in
 * a dim room, switching back included (self-test, 30 Dec); a darker one takes longer frames, and giving up early costs the photo twice. */
private const val PHONE_NIGHT_TIMEOUT_MS = 30_000L
private const val PHONE_NIGHT_SETTLE_MS = 900L
private const val MAX_PHONE_FAILURES = 2
