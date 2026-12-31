package com.s25studio.camera.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.camera.core.Preview
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.s25studio.camera.AppGraph
import com.s25studio.camera.camera.CameraState
import com.s25studio.camera.camera.AssistConfig
import com.s25studio.camera.camera.LutPreviewEffect
import com.s25studio.camera.camera.MlResult
import com.s25studio.camera.camera.SceneAnalyzer
import com.s25studio.camera.data.AppSettings
import com.s25studio.camera.processing.BitmapIO
import com.s25studio.camera.processing.CaptureMeta
import com.s25studio.camera.processing.CaptureOutcome
import com.s25studio.camera.processing.CapturePipeline
import com.s25studio.camera.processing.CaptureProgress
import com.s25studio.core.model.CameraMode
import com.s25studio.core.model.CaptureSettings
import com.s25studio.core.model.DriveMode
import com.s25studio.core.model.FocusStrategy
import com.s25studio.core.model.FrameStats
import com.s25studio.core.model.ImageFormat
import com.s25studio.core.model.LensFacing
import com.s25studio.core.model.LensInfo
import com.s25studio.core.model.LensOption
import com.s25studio.core.model.LensOptions
import com.s25studio.core.model.SettingsVerifier
import com.s25studio.core.model.LensRole
import com.s25studio.core.model.LightingProfile
import com.s25studio.core.model.LookId
import com.s25studio.core.model.ManualLocks
import com.s25studio.core.model.ModeAvailability
import com.s25studio.core.model.SceneObservation
import com.s25studio.core.model.ShutterFormat
import com.s25studio.core.model.SubjectType
import com.s25studio.core.model.WhiteBalance
import com.s25studio.engine.color.Lut3D
import com.s25studio.engine.color.SignatureLooks
import com.s25studio.engine.director.DirectorReport
import com.s25studio.engine.director.LiveCalibrator
import com.s25studio.engine.director.SceneClassifier
import com.s25studio.engine.director.SmartDirector
import com.s25studio.engine.imaging.computational.Panorama
import com.s25studio.engine.preset.Conditions
import com.s25studio.engine.preset.Preset
import com.s25studio.engine.preset.PresetCategory
import com.s25studio.engine.preset.PresetLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


data class CameraUiState(
    val mode: CameraMode = CameraMode.AUTO_SCENE,
    val availability: Map<CameraMode, ModeAvailability> = emptyMap(),
    val settings: CaptureSettings = CaptureSettings(),
    val locks: ManualLocks = ManualLocks(),
    val preset: Preset? = null,
    val presetNotes: List<String> = emptyList(),
    val report: DirectorReport? = null,
    val stats: FrameStats? = null,
    val overlay: Bitmap? = null,
    val busy: Boolean = false,
    val progress: CaptureProgress? = null,
    val message: String? = null,
    val lastThumb: Bitmap? = null,
    val lastPhotoId: Long? = null,
    /** Shots taken but still being graded and saved in the background. */
    val savingCount: Int = 0,
    val lensOptions: List<LensOption> = emptyList(),
    val facing: LensFacing = LensFacing.BACK,
    val panoramaRunning: Boolean = false,
    val mlLatencyMs: Long = 0,
    /** Live calibration status: metered scene EV and the last adjustment made from the live view. */
    val calibration: String? = null,
    val meteredEv: Double? = null,
    /** Settings the camera reports it did not apply (from CaptureResult), shown as a warning. */
    val settingWarnings: List<String> = emptyList(),
    val selfTest: SelfTestState = SelfTestState(),
    /** Which physical camera is taking the picture, e.g. "Telephoto · 66mm · optical". */
    val lensStatus: String? = null,
    /** Extra brightness on the viewfinder only (dark scenes), in stops; 0 = off. */
    val previewBoostStops: Float = 0f,
    val processing: com.s25studio.core.model.ProcessingLevel = com.s25studio.core.model.ProcessingLevel.STOCK,
)

data class SelfTestState(
    val pending: Boolean = false,
    val running: Boolean = false,
    val step: String? = null,
    val results: List<SettingsVerifier.Check> = emptyList(),
    val report: String? = null,
)

class CameraViewModel(private val g: AppGraph) : ViewModel() {
    /** Which controls the camera can use right now (lens in use, zoom, settings), for the controls on screen. */
    fun availability(cam: CameraState): Map<com.s25studio.core.model.Control, String> = cam.activeLens?.let {
        com.s25studio.core.model.ControlAvailability.of(_ui.value.settings.copy(zoomRatio = cam.zoomRatio), it, g.device, cam.readout)
    } ?: emptyMap()

    /** Shows [text] in the camera's message line. */
    fun showMessage(text: String) = _ui.update { it.copy(message = text) }

    fun focusRange(cam: CameraState): com.s25studio.core.model.FocusRange.Range? = cam.activeLens?.let {
        com.s25studio.core.model.FocusRange.at(g.device, it, cam.zoomRatio, cam.readout)
    }

    private val _ui = MutableStateFlow(CameraUiState())
    val ui: StateFlow<CameraUiState> = _ui.asStateFlow()
    val cameraState = g.camera.state
    val motion = g.motion.motion

    private var appSettings = AppSettings()
    private val director = SmartDirector({ PresetLibrary.all }, g.presetEngine)
    private var lastMl: MlResult? = null
    private var lastStats: FrameStats? = null
    /** The last scene observation, for evidence checks at the shutter press. */
    @Volatile private var lastObs: com.s25studio.core.model.SceneObservation? = null
    private val calibrator = LiveCalibrator(minIntervalMs = 2500)
    private var directorJob: Job? = null
    private var applyJob: Job? = null
    private var boundFacing: LensFacing? = null
    val lutEffect: LutPreviewEffect = LutPreviewEffect.create()

    private val analyzer = SceneAnalyzer(
        config = { AssistConfig(appSettings.zebra, appSettings.zebraThreshold, appSettings.focusPeaking, appSettings.smartDirector) },
        onStats = { s, ov -> lastStats = s; _ui.update { it.copy(stats = s, overlay = ov ?: if (appSettings.zebra || appSettings.focusPeaking) it.overlay else null) } },
        onMl = { r -> lastMl = r; _ui.update { it.copy(mlLatencyMs = r.latencyMs) }; trackSubject(r); zoomCentreFocus(r) },
        onFrameForRegions = { bmp -> regionsFrom(bmp) },
        onFrameForScene = { bmp -> g.sceneModels.scene(bmp)?.let { p -> sceneVotes.add(p, System.currentTimeMillis())?.let { lastSceneVote = it } } },
        needImageNet = { g.sceneModels.sceneBroken },
    )

    /** The scene model's answers, averaged over the last frames. */
    private val sceneVotes = com.s25studio.engine.director.SceneVoteAverager()
    @Volatile private var lastSceneVote: com.s25studio.core.model.SceneModelVote? = null

    /** Latest sky/water/people shares from the on-device segmentation model. */
    @Volatile private var lastRegions: com.s25studio.core.model.SceneRegions? = null

    private fun regionsFrom(bmp: android.graphics.Bitmap) {
        runCatching { maybeAskAi(bmp) }
        viewModelScope.launch(Dispatchers.Default) {
            try { g.sceneModels.regions(bmp)?.let { lastRegions = it } } finally { analyzer.regionsBusy = false }
        }
    }

    /** When to ask the on-phone language model about the scene, and how to read its answer. */
    private val sceneAi = com.s25studio.engine.director.SceneAiAdvisor()
    @Volatile private var lastAiHint: com.s25studio.core.model.SceneAiHint? = null
    @Volatile private var aiReady: Boolean? = null
    @Volatile private var aiModel: String? = null
    private var aiStatusCheckedMs = 0L

    /**
     * Auto Scene only: when the scene models are unsure and the view is steady, ask Gemini Nano (through
     * [AppGraph.photoAi], so another local model can stand in) to name the scene from a small copy of
     * the view. Its answer is one more piece of evidence for the classifier; if Nano is missing, still
     * downloading, busy, over Android's quota or answers off-format, the usual detection simply carries on.
     */
    private fun maybeAskAi(bmp: android.graphics.Bitmap) {
        if (!appSettings.aiSceneCheck || !appSettings.smartDirector || _ui.value.mode != CameraMode.AUTO_SCENE) return
        val rep = _ui.value.report ?: return
        val now = System.currentTimeMillis()
        if (now - aiStatusCheckedMs > 60_000) {
            aiStatusCheckedMs = now
            viewModelScope.launch(Dispatchers.Default) {
                aiReady = try { g.photoAi.status() == com.s25studio.camera.processing.AiStatus.Ready } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { false }
                if (aiReady == true && aiModel == null) aiModel = runCatching { g.photoAi.modelName() }.getOrNull()
            }
        }
        val aiBacked = rep.subject.evidence.any { it.startsWith("On-phone AI") }
        // A face in view but a scene that isn't people: the models disagree, so ask even if they sound sure.
        val faces = lastMl?.faces.orEmpty()
        val conflict = faces.isNotEmpty() && rep.subject.value !in setOf(SubjectType.PERSON, SubjectType.GROUP)
        if (!sceneAi.shouldAsk(now, aiReady == true, rep.subject.value, if (conflict) 0f else rep.subject.confidence, motion.value?.angularVelocity, lastStats?.frameDifference, aiBacked)) return
        sceneAi.started(now)
        val k = 384f / maxOf(bmp.width, bmp.height)
        val small = if (k < 1f) android.graphics.Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt().coerceAtLeast(1), (bmp.height * k).toInt().coerceAtLeast(1), true) else bmp
        val ev = lastMeteredEv?.let { e -> "EV100 %.1f (%s)".format(e, when { e < 3 -> "very dark"; e < 7 -> "dim indoor or night"; e < 11 -> "indoor or overcast"; else -> "daylight" }) } ?: "unknown"
        val big = faces.maxByOrNull { it.area }
        val faceNote = big?.let { f -> "${faces.size} face(s); the largest covers ${(f.area * 100).toInt()}% of the view, " +
            (if (kotlin.math.abs((f.left + f.right) / 2 - 0.5f) < 0.2f) "near the centre" else "off to the side") }
        val prompt = com.s25studio.engine.director.SceneAiAdvisor.prompt(lastSeen, ev, faceNote)
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val t0 = System.currentTimeMillis()
                val answer = g.photoAi.askQuick(prompt, small, 8_000)
                val t1 = System.currentTimeMillis()
                sceneAi.finished(t1, answer, aiModel ?: "Gemini Nano")?.let { lastAiHint = it.copy(latencyMs = t1 - t0) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                sceneAi.failed(System.currentTimeMillis(), com.s25studio.engine.director.SceneAiAdvisor.Failure.BACKGROUND); throw e
            } catch (e: com.s25studio.camera.processing.PhotoAiException) {
                sceneAi.failed(System.currentTimeMillis(), e.failure)
            } catch (e: Throwable) {
                sceneAi.failed(System.currentTimeMillis(), com.s25studio.engine.director.SceneAiAdvisor.Failure.OTHER)
            }
        }
    }

    /** The on-phone AI's part in this photo, for its record. */
    private fun aiLine(): String? {
        if (!appSettings.aiSceneCheck || _ui.value.mode != CameraMode.AUTO_SCENE) return null
        val h = lastAiHint?.takeIf { System.currentTimeMillis() - it.timestampMs < sceneAi.freshMs }
        return if (h != null) "On-phone AI: ${h.subject.label} ${(h.confidence * 100).toInt()}% (${h.reason}) · ${h.model}, answered in %.1f s".format(h.latencyMs / 1000.0)
        else "On-phone AI: not used (${sceneAi.lastSkip ?: if (aiReady != true) "model not available on this phone" else "no answer yet"})"
    }

    init {
        // The button beside the shutter shows the last photo from the start, not an empty circle until the next one.
        viewModelScope.launch(Dispatchers.IO) {
            val p = runCatching { g.db.photos().latest() }.getOrNull() ?: return@launch
            val bmp = runCatching { BitmapIO.decodeUprightFromUri(g.context, Uri.parse(p.displayUri), 256) }.getOrNull() ?: return@launch
            _ui.update { if (it.lastThumb == null && it.lastPhotoId == null) it.copy(lastThumb = bmp, lastPhotoId = p.id) else it }
        }
        _ui.update { it.copy(availability = g.compatibility.evaluateAll().associateBy { a -> a.mode }, lensOptions = lensOptions(LensFacing.BACK)) }
        viewModelScope.launch {
            g.settings.settings.collect { s ->
                val first = appSettings == AppSettings() && s != appSettings
                val teleChanged = s.forceTelephoto != appSettings.forceTelephoto
                appSettings = s
                val fastChanged = g.camera.fastCapture != s.fastShutter
                g.camera.fastCapture = s.fastShutter
                g.camera.flashMethod = runCatching { com.s25studio.camera.camera.FlashMethod.valueOf(s.flashMethod) }.getOrDefault(com.s25studio.camera.camera.FlashMethod.PRE_FLASH)
                val procChanged = g.camera.processing != s.processing || g.camera.opticalStabilizationAllowed != s.opticalStabilization
                g.camera.processing = s.processing
                g.camera.opticalStabilizationAllowed = s.opticalStabilization
                _ui.update { it.copy(processing = s.processing) }
                if (procChanged && !fastChanged && !teleChanged) scheduleApply()
                if (teleChanged) { physicalUnsupported = false; scheduleApply() }
                if (fastChanged && !teleChanged) scheduleApply()
                if (first) _ui.update { it.copy(settings = it.settings.copy(look = s.defaultLook, lookIntensity = s.defaultLookIntensity, jpegQuality = s.jpegQuality)) }
                refreshLut()
            }
        }
        directorJob = viewModelScope.launch(Dispatchers.Default) {
            while (isActive) {
                delay(500)
                if (!_ui.value.busy) liveTick()
            }
        }
    }

    /** The bound camera, with the stabilisation of the physical lens taking the picture (see LensInUse). */
    private fun activeLens(): LensInfo? = cameraState.value.let { st -> st.activeLens?.let { com.s25studio.core.model.LensInUse.at(g.device, it, st.zoomRatio, st.readout) } }

    private var boundOwner: LifecycleOwner? = null
    private var boundSurface: Preview.SurfaceProvider? = null

    fun bind(owner: LifecycleOwner, surfaceProvider: Preview.SurfaceProvider) {
        boundOwner = owner; boundSurface = surfaceProvider
        viewModelScope.launch {
            val facing = _ui.value.facing
            val lens = pickLens(facing) ?: run { _ui.update { it.copy(message = "No camera available") }; return@launch }
            bindNow(owner, surfaceProvider, lens)
            boundFacing = facing
            g.camera.findPhoneModes(lens)
        }
        g.motion.start()
    }

    /** Binds [lens], streaming straight from the telephoto when that option is on and the zoom calls for it. */
    private suspend fun bindNow(owner: LifecycleOwner, sp: Preview.SurfaceProvider, lens: LensInfo, s: CaptureSettings = _ui.value.settings) {
        // The stream follows [s]: the self-test binds for the zoom it is testing, not the user's own zoom.
        val phys = wantedPhysical(s)
        val ok = runCatching {
            g.camera.bind(owner, sp, lens, s.format, analyzer, previewEffectFor(s.format), phys?.first, phys?.second ?: 1f)
            g.camera.apply(s)
        }
        if (ok.isFailure && phys != null) {
            physicalUnsupported = true
            _ui.update { it.copy(message = "This phone won't open the telephoto directly; using the camera's own lens choice") }
            runCatching {
                g.camera.bind(owner, sp, lens, s.format, analyzer, previewEffectFor(s.format))
                g.camera.apply(s)
            }.onFailure { e -> _ui.update { it.copy(message = "Camera error: ${e.message}") } }
        } else ok.onFailure { e -> _ui.update { it.copy(message = "Camera error: ${e.message}") } }
        if (ok.isSuccess && phys != null) verifyPhysicalStream(owner, sp, lens, s, phys.first.cameraId)
    }

    /**
     * A phone can accept a direct-lens request and then ignore it (S25 self-test: at 3x camera 6 sent
     * no frame data of its own and the logical camera kept using camera 5). The zoom sent to a direct
     * stream is divided by the lens's own magnification, so an ignored request would show a 1x view
     * labelled 3x. If the lens hasn't reported within 1.5 s, fall back to the camera's own lens choice.
     */
    private fun verifyPhysicalStream(owner: LifecycleOwner, sp: Preview.SurfaceProvider, lens: LensInfo, s: CaptureSettings, id: String) {
        viewModelScope.launch {
            val deadline = System.currentTimeMillis() + 1500
            while (System.currentTimeMillis() < deadline) {
                if (cameraState.value.readout.fromPhysicalStream) return@launch
                delay(150)
            }
            if (g.camera.boundPhysicalId != id || cameraState.value.readout.fromPhysicalStream) return@launch
            physicalUnsupported = true
            // Remember it, so Settings shows the option as unavailable instead of a switch that does nothing.
            g.settings.update { it.copy(forceTelephoto = false, telephotoIgnored = true) }
            _ui.update { it.copy(message = "This phone ignored the direct telephoto stream; using the camera's own lens choice") }
            if (boundOwner === owner) bindNow(owner, sp, lens, if (_ui.value.selfTest.running) s else _ui.value.settings)
        }
    }

    @Volatile private var physicalUnsupported = false

    /**
     * Ultra HDR photos are saved as the camera made them (the look isn't applied), and the GL look
     * effect on an Ultra HDR session made the S25 preview nearly black. So no preview effect then:
     * the viewfinder shows what will be saved.
     */
    private fun previewEffectFor(f: com.s25studio.core.model.ImageFormat) = if (f == com.s25studio.core.model.ImageFormat.ULTRA_HDR) null else lutEffect

    /** The telephoto (and its zoom) to stream from directly, or null to let the logical camera choose. */
    private fun wantedPhysical(s: CaptureSettings): Pair<LensInfo, Float>? {
        if (!appSettings.forceTelephoto || appSettings.telephotoIgnored || physicalUnsupported || _ui.value.facing != LensFacing.BACK) return null
        val base = pickLens(LensFacing.BACK) ?: return null
        val tele = _ui.value.lensOptions.filter { it.optical && it.zoomRatio > 1.5f }.maxByOrNull { it.zoomRatio } ?: return null
        if (s.zoomRatio < tele.zoomRatio - 0.05f) return null
        val phys = SettingsVerifier.physicalFor(g.device, base, tele) ?: return null
        return phys to tele.zoomRatio
    }

    private fun physicalChange(s: CaptureSettings) = wantedPhysical(s)?.first?.cameraId != g.camera.boundPhysicalId

    /** The flash will fire for [s] on the bound camera (asked for, and the camera can do it with these settings). */
    private fun flashOn(s: CaptureSettings): Boolean = s.flash && cameraState.value.activeLens?.let {
        com.s25studio.core.model.ControlAvailability.of(s, it, g.device, null)[com.s25studio.core.model.Control.FLASH] == null } == true

    /** Rebinds if the format, the flash or the forced-telephoto stream needs it; true if it rebound. */
    private suspend fun rebindIfNeeded(s: CaptureSettings): Boolean {
        val owner = boundOwner ?: return false; val sp = boundSurface ?: return false
        val flashOn = flashOn(s)
        if (!g.camera.needsRebind(s.format, flashOn) && !physicalChange(s)) return false
        val lens = pickLens(_ui.value.facing) ?: return false
        g.camera.flashWanted = flashOn
        bindNow(owner, sp, lens, s)
        return true
    }

    fun setDeviceRotation(surfaceRotation: Int) = g.camera.setTargetRotation(surfaceRotation)

    fun unbind() {
        boundOwner = null; boundSurface = null
        g.camera.unbind()
        g.motion.stop()
    }

    private fun pickLens(facing: LensFacing): LensInfo? {
        val dev = g.device
        return if (facing == LensFacing.BACK) dev.defaultBackCameraId?.let { dev.lens(it) } ?: dev.backLenses.firstOrNull()
        else dev.frontLenses.firstOrNull()
    }

    fun flipCamera(owner: LifecycleOwner, sp: Preview.SurfaceProvider) {
        val nf = if (_ui.value.facing == LensFacing.BACK) LensFacing.FRONT else LensFacing.BACK
        if (nf == LensFacing.FRONT && g.device.frontLenses.isEmpty()) return
        _ui.update { it.copy(facing = nf, lensOptions = lensOptions(nf), settings = it.settings.copy(zoomRatio = 1f)) }
        bind(owner, sp)
    }

    /** Lens shortcuts derived from the real lens list and zoom range of the bound camera. */
    private fun lensOptions(facing: LensFacing): List<LensOption> = pickLens(facing)?.let { LensOptions.forCamera(g.device, it) } ?: emptyList()

    // ---------------- Settings & modes ----------------

    fun updateSettings(lockChange: (ManualLocks) -> ManualLocks = { it }, change: (CaptureSettings) -> CaptureSettings) {
        _ui.update { it.copy(settings = change(it.settings), locks = lockChange(it.locks)) }
        scheduleApply()
        refreshLut()
    }

    fun setLocks(locks: ManualLocks) = _ui.update { it.copy(locks = locks) }

    @Volatile private var lastApplyMs = 0L
    private var pendingWarnings: List<String> = emptyList()

    private fun scheduleApply() {
        lastApplyMs = System.currentTimeMillis()
        applyJob?.cancel()
        applyJob = viewModelScope.launch {
            delay(40)
            val s = _ui.value.settings
            val owner = boundOwner; val sp = boundSurface
            // RAW and Ultra HDR need a differently configured capture pipeline: rebind instead of
            // silently capturing the old format.
            if (owner == null || sp == null || !rebindIfNeeded(s)) g.camera.apply(s)
        }
    }

    /**
     * Compares the current settings with what the camera reports it used, once the settings have had
     * time to reach the sensor. A failure must show on two consecutive checks before it is shown.
     */
    private fun verifyLive() {
        val ui = _ui.value
        val st = cameraState.value
        val lens = st.activeLens
        if (!st.bound || lens == null || ui.busy || ui.selfTest.running || System.currentTimeMillis() - lastApplyMs < 1500) return
        val failed = SettingsVerifier.verify(ui.settings, st.readout, lens, g.device).filter { it.failed }
            .map { "${it.setting} not applied: asked ${it.requested}, camera used ${it.actual}" }
        val confirmed = failed.filter { it.substringBefore(":") in pendingWarnings.map { w -> w.substringBefore(":") } }
        pendingWarnings = failed
        if (confirmed != ui.settingWarnings) _ui.update { it.copy(settingWarnings = confirmed) }
    }

    // ---------------- Settings self-test ----------------

    /**
     * Flash: a photo without flash, then one flash photo with each way of taking it (FlashMethod), all at
     * 1x in auto exposure and kept out of the library. Each line gives the brightness, ISO, shutter and
     * whether the flash fired; the brightest way that isn't darker than the photo without flash is kept
     * for this phone's flash photos.
     */
    private suspend fun flashBrightnessCheck(base: CaptureSettings, status: (String) -> Unit): List<SettingsVerifier.Check> {
        fun mean(f: java.io.File): Double {
            val bmp = com.s25studio.camera.processing.BitmapIO.decodeUpright(f.readBytes(), 128)
            val px = IntArray(bmp.width * bmp.height); bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            return px.sumOf { p -> 0.2126 * ((p shr 16) and 255) + 0.7152 * ((p shr 8) and 255) + 0.0722 * (p and 255) } / px.size
        }
        fun exif(f: java.io.File): String = runCatching {
            val e = androidx.exifinterface.media.ExifInterface(f.absolutePath)
            val iso = e.getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, -1)
            val t = e.getAttributeDouble(androidx.exifinterface.media.ExifInterface.TAG_EXPOSURE_TIME, -1.0)
            val fl = e.getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_FLASH, -1)
            "ISO $iso, ${if (t > 0) ShutterFormat.format((t * 1e9).toLong()) else "?"}, " + when { fl < 0 -> "flash not recorded"; fl and 1 == 1 -> "flash fired"; else -> "flash did not fire" }
        }.getOrDefault("no EXIF")
        val dir = g.media.tempDir()
        val out = mutableListOf<SettingsVerifier.Check>()
        val previous = g.camera.flashMethod
        try {
            val plain = java.io.File(dir, "selftest-noflash.jpg")
            if (rebindIfNeeded(base)) delay(1200)
            status("Photo without flash"); g.camera.apply(base); delay(800)
            g.camera.captureJpegToFile(plain)
            val a = mean(plain); val aInfo = exif(plain); plain.delete()
            val results = mutableListOf<Triple<com.s25studio.camera.camera.FlashMethod, Double, Int>>()
            for (m in listOf(com.s25studio.camera.camera.FlashMethod.FAST, com.s25studio.camera.camera.FlashMethod.PRE_FLASH,
                    com.s25studio.camera.camera.FlashMethod.TORCH_AS_FLASH, com.s25studio.camera.camera.FlashMethod.TORCH_SETTLE)) {
                val f = java.io.File(dir, "selftest-flash-${m.name}.jpg")
                try {
                    status("Flash photo: ${m.label}")
                    g.camera.flashMethod = m
                    val lit = base.copy(flash = true)
                    if (rebindIfNeeded(lit)) delay(1200)
                    g.camera.apply(lit); delay(800)
                    g.camera.captureJpegToFile(f)
                    val b = mean(f)
                    val iso = runCatching { androidx.exifinterface.media.ExifInterface(f.absolutePath).getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, -1) }.getOrDefault(-1)
                    results += Triple(m, b, iso)
                    val ok = b >= a * 0.8 || b >= 90.0
                    out += SettingsVerifier.Check("Flash, ${m.label}", "at least 80%% as bright as without flash (%.0f/255; %s) or normal brightness (90/255 or more)".format(a, aInfo), "%.0f/255; %s".format(b, exif(f)),
                        if (ok) SettingsVerifier.Status.OK else SettingsVerifier.Status.MISMATCH)
                } catch (e: Exception) {
                    out += SettingsVerifier.Check("Flash, ${m.label}", "a flash photo", "failed", SettingsVerifier.Status.NOT_REPORTED, e.message)
                } finally { f.delete() }
            }
            // Not the most light: the cleanest photo of normal brightness. The phone's own flash metering
            // (S25, preview.40: ISO 104 at 121/255) beats a torch photo that is brighter only because the
            // exposure ran high (ISO 785 at 188/255, noisier, and it can wash out a near face).
            val best = flashChoice(results.map { (m, b, iso) -> Triple(m, b, iso) }, a)
            if (best != null) {
                g.camera.flashMethod = best
                g.settings.update { it.copy(flashMethod = best.name) }
                out += SettingsVerifier.Check("Flash photos from now on", "a way that works", best.label, SettingsVerifier.Status.OK)
            } else {
                g.camera.flashMethod = previous
                out += SettingsVerifier.Check("Flash photos from now on", "a way that works", "none of the ways gave a bright photo", SettingsVerifier.Status.MISMATCH)
            }
        } catch (e: Exception) {
            g.camera.flashMethod = previous
            out += SettingsVerifier.Check("Flash brightness", "test photos", "failed", SettingsVerifier.Status.NOT_REPORTED, e.message)
        } finally {
            val cur = _ui.value.settings
            if (!rebindIfNeeded(cur)) g.camera.apply(cur)
        }
        return out
    }

    /** One photo with the phone's own Night processing, kept out of the library: whether it works here, how long it takes and how bright it is. */
    private suspend fun phoneNightCheck(base: CaptureSettings, lens: LensInfo, status: (String) -> Unit): SettingsVerifier.Check {
        val name = "Phone's own night processing"
        g.camera.findPhoneModes(lens)
        if (g.camera.phoneModes.value[lens.cameraId]?.cameraX?.contains(com.s25studio.core.model.CameraExtension.NIGHT) != true)
            return SettingsVerifier.Check(name, "a night photo", "-", SettingsVerifier.Status.NOT_APPLICABLE, "the phone doesn't offer it to other apps on this camera; dim photos use the app's own merge")
        val f = java.io.File(g.media.tempDir(), "selftest-phone-night.jpg")
        return try {
            status(name)
            if (rebindIfNeeded(base)) delay(1200)
            g.camera.apply(base); delay(500)
            val t0 = System.currentTimeMillis()
            val times = g.camera.capturePhoneNight(f) {}
            val ms = System.currentTimeMillis() - t0
            val bmp = com.s25studio.camera.processing.BitmapIO.decodeUpright(f.readBytes(), 128)
            val px = IntArray(bmp.width * bmp.height); bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            val mean = px.sumOf { p -> 0.2126 * ((p shr 16) and 255) + 0.7152 * ((p shr 8) and 255) + 0.0722 * (p and 255) } / px.size
            val size = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { android.graphics.BitmapFactory.decodeFile(f.absolutePath, it) }
            SettingsVerifier.Check(name, "a night photo", "%d x %d, brightness %.0f/255, %.1f s in all (%s)".format(size.outWidth, size.outHeight, mean, ms / 1000.0, times),
                if (mean > 8) SettingsVerifier.Status.OK else SettingsVerifier.Status.MISMATCH)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            SettingsVerifier.Check(name, "a night photo", "failed", SettingsVerifier.Status.MISMATCH, e.message)
        } finally { f.delete() }
    }

    private fun flashChoice(results: List<Triple<com.s25studio.camera.camera.FlashMethod, Double, Int>>, plain: Double): com.s25studio.camera.camera.FlashMethod? {
        val ok = results.filter { (_, b, _) -> (b >= plain * 0.8 || b >= 90.0) && b <= 215.0 }
        // Prefer the camera's own flash metering when it worked; else the lowest ISO, then nearest to mid brightness.
        return ok.firstOrNull { it.first == com.s25studio.camera.camera.FlashMethod.PRE_FLASH }?.first
            ?: ok.minWithOrNull(compareBy<Triple<com.s25studio.camera.camera.FlashMethod, Double, Int>> { if (it.third > 0) it.third else Int.MAX_VALUE }.thenBy { kotlin.math.abs(it.second - 118.0) })?.first
    }

    /** Asks the camera screen to run the self-test as soon as the camera is bound. */
    fun requestSelfTest() = _ui.update { it.copy(selfTest = it.selfTest.copy(pending = true, results = emptyList())) }
    fun dismissSelfTest() = _ui.update { it.copy(selfTest = it.selfTest.copy(pending = false, results = emptyList())) }

    /**
     * Steps through manual ISO, shutter, focus, white balance, exposure compensation and every lens
     * shortcut, and for each one checks what the camera reports it actually used. Settings are
     * restored afterwards.
     */
    fun runSelfTest() {
        val start = _ui.value
        if (start.selfTest.running) return
        val lens = cameraState.value.activeLens ?: return
        _ui.update { it.copy(selfTest = SelfTestState(running = true, step = "Starting")) }
        viewModelScope.launch {
            val results = mutableListOf<SettingsVerifier.Check>()
            val base = start.settings.copy(iso = null, shutterNs = null, exposureCompensationEv = 0f, whiteBalance = WhiteBalance.Auto,
                focus = FocusStrategy.Continuous, metering = com.s25studio.core.model.MeteringMode.MATRIX, zoomRatio = 1f)
            suspend fun step(label: String, s: CaptureSettings, pick: (List<SettingsVerifier.Check>) -> List<SettingsVerifier.Check>) {
                _ui.update { it.copy(selfTest = it.selfTest.copy(step = label)) }
                g.camera.apply(s)
                var last: List<SettingsVerifier.Check> = emptyList()
                val deadline = System.currentTimeMillis() + 2500
                delay(300)
                while (System.currentTimeMillis() < deadline) {
                    val l = cameraState.value.activeLens ?: lens
                    last = pick(SettingsVerifier.verify(s, cameraState.value.readout, l, g.device))
                    if (last.isNotEmpty() && last.none { it.failed || it.status == SettingsVerifier.Status.NOT_REPORTED }) break
                    delay(150)
                }
                results += last.map { it.copy(setting = "$label · ${it.setting}") }
            }
            fun only(vararg names: String): (List<SettingsVerifier.Check>) -> List<SettingsVerifier.Check> = { l -> l.filter { it.setting in names } }
            try {
                // Start on the camera's own lens choice at 1x. Before, a forced-telephoto stream left over
                // from the user's zoom stayed bound for the whole test (S25 report 2026-12-23: every lens
                // check said "streamed directly from camera 6", and 0.5 m focus was out of the tele's range).
                if (rebindIfNeeded(base)) delay(1200)
                if (lens.supportsManualSensor) {
                    val isoR = lens.isoRange!!
                    val isos = listOf(isoR.clamp(100), isoR.clamp(800)).distinct()
                    for (iso in isos) step("ISO $iso", base.copy(iso = iso, shutterNs = 16_666_667L), only("ISO", "Auto-exposure"))
                    for (t in listOf(4_000_000L, 33_333_333L)) step("Shutter ${ShutterFormat.format(t)}", base.copy(iso = isoR.clamp(200), shutterNs = t), only("Shutter"))
                } else results += SettingsVerifier.Check("Manual exposure", "ISO/shutter", "-", SettingsVerifier.Status.NOT_APPLICABLE, "lens has no MANUAL_SENSOR")
                if (lens.supportsManualFocus) {
                    step("Focus 0.5 m", base.copy(focus = FocusStrategy.Manual(minOf(2f, lens.minFocusDistanceDiopters))), only("Focus distance"))
                    step("Focus ∞", base.copy(focus = FocusStrategy.Infinity), only("Focus distance"))
                } else results += SettingsVerifier.Check("Manual focus", "distance", "-", SettingsVerifier.Status.NOT_APPLICABLE, "lens has no manual focus")
                if (lens.supportsManualPostProcessing) {
                    step("WB 3200K", base.copy(whiteBalance = WhiteBalance.Kelvin(3200)), only("White balance"))
                    step("WB 6500K", base.copy(whiteBalance = WhiteBalance.Kelvin(6500)), only("White balance"))
                }
                if (lens.exposureCompensationRange.upper > lens.exposureCompensationRange.lower) {
                    step("EV +1", base.copy(exposureCompensationEv = 1f), only("Exposure compensation"))
                }
                for (opt in start.lensOptions) {
                    val s = base.copy(zoomRatio = opt.zoomRatio)
                    if (rebindIfNeeded(s)) delay(1200) // forced telephoto: a new stream takes a moment
                    step("Lens ${opt.label}", s, only("Zoom"))
                    // A physical lens switch can take a moment after the zoom settles: wait for it, like the other checks.
                    val phys = SettingsVerifier.physicalFor(g.device, lens, opt)
                    var check = SettingsVerifier.verifyLens(opt, phys, cameraState.value.readout)
                    val lensDeadline = System.currentTimeMillis() + 2500
                    while (check.failed && System.currentTimeMillis() < lensDeadline) {
                        delay(150)
                        check = SettingsVerifier.verifyLens(opt, phys, cameraState.value.readout)
                    }
                    val why = when {
                        !check.failed && cameraState.value.readout.fromPhysicalStream -> "read from camera ${g.camera.boundPhysicalId}'s own frame data (direct stream)"
                        !check.failed -> null
                        g.camera.boundPhysicalId != null && !cameraState.value.readout.fromPhysicalStream ->
                            "the app asked for camera ${g.camera.boundPhysicalId} directly, but it sent no frame data of its own (" +
                                cameraState.value.readout.physicalResultIds.ifEmpty { listOf("none") }.joinToString(prefix = "lenses reporting: ") +
                                "), so the phone most likely ignored the request and kept its own lens choice"
                        g.camera.boundPhysicalId != null -> "the app streamed directly from camera ${g.camera.boundPhysicalId}, but the camera reported a different lens"
                        appSettings.telephotoIgnored || physicalUnsupported ->
                            "the phone chose the main camera itself and apps cannot override it on this phone (it ignores direct lens requests); " +
                                "it switches to the telephoto in brighter light or farther away, and the zoom itself is applied"
                        else -> "the camera chose this lens itself (the S25 stays on the main camera indoors, in dim light or close up)" +
                            if (!appSettings.forceTelephoto) "; Settings › Telephoto can try to force the telephoto" else ""
                    }
                    // When the lens can't be forced, the phone's own lens choice isn't a setting the app failed to apply.
                    val phoneChoice = check.failed && g.camera.boundPhysicalId == null && (appSettings.telephotoIgnored || physicalUnsupported)
                    val shown = if (phoneChoice) check.copy(status = SettingsVerifier.Status.NOT_APPLICABLE) else check
                    results += if (why != null) shown.copy(note = listOfNotNull(check.note, why).joinToString("; ")) else shown
                    // Manual focus on this lens: each physical lens has its own range (fixed focus on the
                    // ultra-wide, about 40 cm and beyond on the 3x), so the slider is checked per lens.
                    val fr = com.s25studio.core.model.FocusRange.at(g.device, lens, opt.zoomRatio, cameraState.value.readout)
                    if (fr.manual) {
                        val near = minOf(2f, fr.maxDiopters)
                        val before = results.size
                        step("Focus ${opt.label} %.2f m".format(1f / near), s.copy(focus = FocusStrategy.Manual(near)), only("Focus distance"))
                        for (i in before until results.size) results[i] = results[i].let { it.copy(note = listOfNotNull(it.note, "${fr.lens.role.label} lens, camera ${fr.lens.cameraId}").joinToString("; ")) }
                    } else results += SettingsVerifier.Check("Focus ${opt.label}", "manual distance", "-", SettingsVerifier.Status.NOT_APPLICABLE,
                        (fr.reason ?: "") + " The focus slider says so on this lens.")
                }
                // Flash: one photo without and one with flash at 1x, both in auto exposure, kept out of the
                // library. A flash photo must not come out darker than the same view without flash.
                results += phoneNightCheck(base, lens) { label -> _ui.update { it.copy(selfTest = it.selfTest.copy(step = label)) } }
                if (lens.flashAvailable) results += flashBrightnessCheck(base.copy(zoomRatio = 1f)) { label -> _ui.update { it.copy(selfTest = it.selfTest.copy(step = label)) } }
            } finally {
                rebindIfNeeded(_ui.value.settings)
                g.camera.apply(_ui.value.settings)
            }
            val passed = results.count { it.status == SettingsVerifier.Status.OK }
            val failed = results.count { it.failed }
            val nr = results.count { it.status == SettingsVerifier.Status.NOT_REPORTED }
            // On-device AI timing on this phone (the sky/water/people model at live-preview size).
            val aiLine = runCatching {
                val probe = android.graphics.Bitmap.createBitmap(640, 480, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF6080A0.toInt()) }
                g.sceneModels.regions(probe) // first run loads the model
                val t0 = System.nanoTime(); g.sceneModels.regions(probe); val ms = (System.nanoTime() - t0) / 1_000_000
                val scene = List(6) { g.sceneModels.scene(probe); g.sceneModels.lastMs["scene"] }.drop(1).filterNotNull().minOrNull()
                "INFO  On-device scene models: scene name ${scene?.let { "$it ms" } ?: "failed to run"} per frame (2 CPU threads); sky and people regions $ms ms on ${g.sceneModels.engine}; " +
                    "labels and faces ${_ui.value.mlLatencyMs} ms" +
                    g.sceneModels.lastMs.filterKeys { it != "regions" && it != "scene" }.entries.joinToString("") { (k, v) -> "; last $k run $v ms" }
            }.getOrElse { "INFO  On-device scene model failed to run: ${it.message}" }
            // Controls this camera can't use, as the screen shows them (instead of controls that do nothing).
            val unavailable = com.s25studio.core.model.ControlAvailability.of(start.settings.copy(zoomRatio = 1f, iso = null, shutterNs = null, drive = DriveMode.SINGLE), lens, g.device, null)
            val text = buildString {
                appendLine("Settings self-test on camera ${lens.cameraId}: $passed passed, $failed failed, $nr not reported by the camera")
                results.forEach { appendLine(it.line()) }
                unavailable.forEach { (c, why) -> appendLine("INFO  ${c.label} shown as unavailable: $why") }
                g.camera.phoneModes.value.forEach { (id, m) ->
                    appendLine("INFO  The phone's own processing offered to apps on camera $id: " + m.cameraX.joinToString { it.name.lowercase().replace('_', ' ') }.ifEmpty { "none" } +
                        "; Android's list ${m.camera2.ifEmpty { listOf("empty") }.joinToString()}" + (m.nightMs?.let { "; night photo ${it.lower}-${it.upper} ms" } ?: "") + (m.nightZoom?.let { "; night zoom %.1fx to %.1fx".format(it.start, it.endInclusive) } ?: "") + (m.problem?.let { "; $it" } ?: ""))
                }
                appendLine(aiLine)
            }
            _ui.update { it.copy(selfTest = SelfTestState(pending = false, running = false, results = results, report = text)) }
        }
    }

    /** Hands every manual setting back to auto and re-applies the active mode for the current scene. */
    fun resetToAuto() {
        _ui.update { it.copy(locks = ManualLocks(), settings = it.settings.copy(iso = null, shutterNs = null, exposureCompensationEv = 0f,
            whiteBalance = WhiteBalance.Auto, focus = FocusStrategy.Continuous, metering = com.s25studio.core.model.MeteringMode.MATRIX),
            message = "Manual settings reset to auto") }
        val p = _ui.value.preset
        if (p != null && _ui.value.mode != CameraMode.PRO_MANUAL) applyPreset(p) else scheduleApply()
    }

    /** Held while frames are being taken: a merge of frames at two zooms would be spoiled. The timer's countdown is fine. */
    fun setZoom(r: Float) {
        val ui = _ui.value
        if (ui.busy && ui.progress !is CaptureProgress.Countdown) { _ui.update { it.copy(message = "Zoom again once this photo is taken") }; return }
        updateSettings { it.copy(zoomRatio = r) }
    }

    fun tapFocus(x: Float, y: Float) { lastTapMs = System.currentTimeMillis(); g.camera.focusAt(x, y, _ui.value.settings.metering, fromView = true) }

    /** See CameraController.viewPoint. */
    fun setViewPoint(f: ((Float, Float, Float) -> androidx.camera.core.MeteringPoint?)?) { g.camera.viewPoint = f }
    @Volatile private var lastTapMs = 0L
    private var lastZoomFocusMs = 0L
    private var lastZoomFocus: Pair<Float, Float>? = null

    /**
     * Zoomed in (3x and beyond), continuous autofocus left to itself often picks the busy background
     * over a darker, nearer subject in the middle (S25 at 10x: a dashboard figure soft, the road behind
     * it sharp, where Samsung's camera focused on the figure). Point focus at the centre, or at the
     * detected object nearest the centre, every few seconds until the user taps somewhere.
     */
    private fun zoomCentreFocus(r: MlResult) {
        val s = _ui.value.settings
        if (s.focus != FocusStrategy.Continuous || cameraState.value.zoomRatio < 2.5f) { lastZoomFocus = null; return }
        val now = System.currentTimeMillis()
        if (now - lastTapMs < 6000 || now - lastZoomFocusMs < 3000) return
        val central = r.objects.filter { o -> kotlin.math.abs((o.left + o.right) / 2 - 0.5f) < 0.25f && kotlin.math.abs((o.top + o.bottom) / 2 - 0.5f) < 0.25f }
            .maxByOrNull { (it.right - it.left) * (it.bottom - it.top) }
        val c = central?.let { (it.left + it.right) / 2 to (it.top + it.bottom) / 2 } ?: (0.5f to 0.5f)
        lastZoomFocus = c; lastZoomFocusMs = now
        g.camera.focusAt(c.first, c.second, s.metering)
    }

    fun setLook(look: LookId, intensity: Float = _ui.value.settings.lookIntensity) =
        updateSettings({ it.copy(look = true) }) { it.copy(look = look, lookIntensity = intensity) }

    private fun refreshLut() {
        val s = _ui.value.settings
        val boost = _ui.value.previewBoostStops
        viewModelScope.launch(Dispatchers.Default) {
            val lookOn = s.look != LookId.NONE
            val grade = if (lookOn) SignatureLooks.gradeAt(s.look, s.lookIntensity.coerceIn(0f, 1f)) else com.s25studio.engine.color.GlobalGrade.NEUTRAL
            // The dark-scene boost brightens only the viewfinder (this effect is bound to the preview, not the capture).
            val withBoost = if (boost > 0f) com.s25studio.engine.color.GlobalGrade.stack(grade, com.s25studio.engine.color.GlobalGrade.NEUTRAL.copy(exposureEv = boost)) else grade
            lutEffect.processor.setLut(Lut3D.bake(withBoost, 25))
            lutEffect.processor.intensity = 1f
            lutEffect.processor.enabled = (lookOn || boost > 0f) && s.format != ImageFormat.ULTRA_HDR
        }
    }

    /** From the camera's Photo style sheet. */
    fun setProcessing(level: com.s25studio.core.model.ProcessingLevel) = viewModelScope.launch { g.settings.update { it.copy(processing = level) } }

    /** WB tab "Lock" button: keeps the colour temperature Auto is using right now. */
    fun lockAutoWhiteBalance() {
        val k = cameraState.value.readout.awbCct ?: run { _ui.update { it.copy(message = "Auto white balance has no reading yet") }; return }
        setWhiteBalanceKelvin(((k + 50) / 100) * 100)
        _ui.update { it.copy(message = "White balance locked at ${((k + 50) / 100) * 100}K") }
    }

    private var naturalHintShown = false

    /** Lens status line, preview boost and the Natural-in-the-dark hint, updated from the live view. */
    private fun updateLiveHelpers(sceneEv: Double?) {
        val st = cameraState.value
        val base = st.activeLens
        val status = base?.let { runCatching { com.s25studio.core.model.LensStatus.describe(g.device, it, st.zoomRatio, st.readout) }.getOrNull() }
        val boost = com.s25studio.core.model.PreviewBoost.stops(sceneEv).let { (it * 4f).toInt() / 4f } // quarter stops: no LUT churn
        val boostChanged = kotlin.math.abs(boost - _ui.value.previewBoostStops) >= 0.25f
        _ui.update { it.copy(lensStatus = status, previewBoostStops = if (boostChanged) boost else it.previewBoostStops) }
        if (boostChanged) refreshLut()
        if (!naturalHintShown && com.s25studio.core.model.Camera2Modes.suggestBalanced(_ui.value.processing, sceneEv)) {
            naturalHintShown = true
            _ui.update { it.copy(message = "Low light: Natural processing will look grainy. Tap the look name at the top for Balanced or Stock.") }
        }
    }

    fun setMode(mode: CameraMode, owner: LifecycleOwner? = null, sp: Preview.SurfaceProvider? = null) {
        val av = g.compatibility.evaluate(mode)
        val target = if (av.available) mode else av.alternative ?: CameraMode.AUTO_SCENE
        val msg = if (!av.available) "${mode.title}: ${av.note}" else av.note
        val cur = _ui.value.settings
        val readout = cameraState.value.readout
        val locks = _ui.value.locks
        // A new mode starts from automatic colour, focus and exposure and the user's own look, so nothing of
        // the previous preset (3200K, spot metering, Food's look) leaks into it. Locked settings are kept.
        var s = com.s25studio.core.model.ModeSwitch.start(cur, target, locks, appSettings.defaultLook, appSettings.defaultLookIntensity,
            leavingFlash = _ui.value.preset?.capture?.flash == true)
        var preset: Preset? = null
        when (target) {
            CameraMode.PRO_MANUAL -> s = s.copy(iso = readout.iso ?: 100, shutterNs = readout.exposureNs ?: 8_000_000L)
            CameraMode.RAW_STUDIO -> s = s.copy(format = ImageFormat.RAW_PLUS_JPEG)
            CameraMode.TIMER -> s = s.copy(timerSeconds = 3)
            CameraMode.INTERVAL -> s = s.copy(intervalSeconds = 5, intervalCount = 20)
            CameraMode.AUTO_SCENE, CameraMode.HDR, CameraMode.NIGHT, CameraMode.BURST, CameraMode.BRACKETING, CameraMode.PANORAMA -> {}
            else -> preset = defaultPresetFor(target)
        }
        _ui.update { it.copy(mode = target, settings = s, message = msg, preset = null, presetNotes = emptyList()) }
        if (preset != null) applyPreset(preset) else { scheduleApply(); refreshLut() }
        if (owner != null && sp != null && g.camera.needsRebind(_ui.value.settings.format)) bind(owner, sp)
    }

    private fun defaultPresetFor(mode: CameraMode): Preset? {
        val all = PresetLibrary.all
        return all.firstOrNull { it.mode == mode } ?: when (mode) {
            CameraMode.WEDDING -> all.firstOrNull { it.category == PresetCategory.WEDDING }
            CameraMode.SOCIAL -> all.firstOrNull { it.id == "creative.social" }
            else -> null
        }
    }

    fun applyPreset(p: Preset, owner: LifecycleOwner? = null, sp: Preview.SurfaceProvider? = null) {
        val lighting = _ui.value.report?.lighting?.value ?: LightingProfile.OVERCAST
        val env = _ui.value.report?.environment?.value ?: com.s25studio.core.model.EnvironmentProfile.UNKNOWN
        val ev = sceneEvNow()
        val r = g.presetEngine.resolve(p, Conditions(lighting, env, ev, onTripod = motion.value.onTripod, shakeRadS = motion.value.angularVelocity, facing = _ui.value.facing))
        val (merged, skipped) = director.applyLocks(r.capture, _ui.value.settings, _ui.value.locks)
        val notes = r.notes + if (skipped.isNotEmpty()) listOf("Kept your locked settings: ${skipped.joinToString()}") else emptyList()
        _ui.update { it.copy(settings = merged, preset = p, presetNotes = notes, mode = r.mode, message = "Preset: ${p.name}", calibration = null) }
        calibrator.markApplied(ev, lighting, System.currentTimeMillis())
        scheduleApply(); refreshLut()
        if (owner != null && sp != null && g.camera.needsRebind(merged.format)) bind(owner, sp)
    }

    fun applyPresetById(id: String) {
        viewModelScope.launch { g.presetManager.get(id)?.let { applyPreset(it) } }
    }

    /** Scene EV100 measured from the live view (see [LiveCalibrator.meter]). */
    private fun meteredEvNow(): Double? {
        val st = cameraState.value
        val s = _ui.value.settings
        return LiveCalibrator.meter(st.readout, st.activeLens?.apertures?.firstOrNull(), lastStats,
            manualExposure = s.isManualExposure, evCompensation = if (s.isManualExposure) 0f else s.exposureCompensationEv)
    }

    private fun sceneEvNow(): Double? = calibrator.currentEv ?: meteredEvNow()

    // ---------------- Smart Director ----------------

    /**
     * Runs twice a second: meters the live view, runs Smart Director (if on), and keeps the active
     * mode calibrated to the scene.
     */
    private suspend fun liveTick() {
        if (_ui.value.selfTest.running || _ui.value.busy) return
        val metered = meteredEvNow()
        if (appSettings.smartDirector) runDirector(metered)
        val ui = _ui.value
        val lighting = if (appSettings.smartDirector) ui.report?.lighting?.value else null
        val decision = calibrator.update(metered, lighting, System.currentTimeMillis())
        _ui.update { it.copy(meteredEv = calibrator.currentEv) }
        withContext(Dispatchers.Main) { updateLiveHelpers(calibrator.currentEv ?: metered) }
        verifyLive()
        val preset = ui.preset ?: return
        if (!appSettings.liveCalibration || ui.mode == CameraMode.PRO_MANUAL || ui.busy) return
        val shakeDecision = if (decision == null) shakeRetune(ui, metered) else null
        val d = decision ?: shakeDecision ?: return
        withContext(Dispatchers.Main) { recalibrate(preset, d) }
    }

    private var lastShakeTuneMs = 0L
    private var stillSinceMs = 0L

    /**
     * The light can stay the same while the phone starts moving (walking, a vehicle). If the current
     * manual shutter would blur by more than ~2 px at the measured rotation rate, re-solve the preset
     * (it then raises ISO for a faster shutter). At most every 2.5 s.
     */
    private fun shakeRetune(ui: CameraUiState, metered: Double?): LiveCalibrator.Decision? {
        val m = motion.value
        val t = ui.settings.shutterNs ?: return null
        val lens = activeLens() ?: return null
        val now = System.currentTimeMillis()
        val threshold = com.s25studio.engine.preset.PresetEngine.SHAKE_THRESHOLD_RAD_S
        // Once the phone is held still again, drop the fast "moving" shutter. Otherwise a shutter
        // chosen while the phone was being swung into position stays for a still shot (seen on the S25:
        // 1/400 s at ISO 1684 for a plate of food, where Samsung Camera used 1/100 s at ISO 500).
        if (m.angularVelocity < threshold * 0.5f) { if (stillSinceMs == 0L) stillSinceMs = now } else stillSinceMs = 0L
        val shakeCapped = ui.presetNotes.any { it.contains("Phone is moving") }
        if (shakeCapped && !ui.locks.shutter && stillSinceMs != 0L && now - stillSinceMs >= 700) {
            val ev = metered ?: sceneEvNow() ?: return null
            lastShakeTuneMs = now
            return LiveCalibrator.Decision(ev, ui.report?.lighting?.value, "Phone held still")
        }
        if (ui.locks.shutter || m.onTripod || m.angularVelocity <= threshold || now - lastShakeTuneMs < 2500) return null
        val ois = if (lens.opticalStabilization) 4.0 else 1.0
        val blurPx = com.s25studio.engine.exposure.ExposureEngine.shakeBlurPixels(m.angularVelocity.toDouble(), t / 1e9, lens, cameraState.value.zoomRatio, 4000) / ois
        if (blurPx <= com.s25studio.engine.preset.PresetEngine.MAX_SHAKE_BLUR_PX * 1.3) return null
        val ev = metered ?: sceneEvNow() ?: return null
        lastShakeTuneMs = now
        return LiveCalibrator.Decision(ev, ui.report?.lighting?.value, "Phone is moving")
    }

    /**
     * Re-solves the active mode's preset for the scene as it is now. Only exposure, white balance,
     * metering and focus are re-tuned; the lens/zoom, format, drive and look the user is shooting
     * with are kept, and manually locked settings are never touched.
     */
    private fun recalibrate(p: Preset, d: LiveCalibrator.Decision) {
        val ui = _ui.value
        val env = ui.report?.environment?.value ?: com.s25studio.core.model.EnvironmentProfile.UNKNOWN
        val lighting = d.lighting ?: ui.report?.lighting?.value ?: LightingProfile.OVERCAST
        val r = g.presetEngine.resolve(p, Conditions(lighting, env, d.sceneEv100, onTripod = motion.value.onTripod, shakeRadS = motion.value.angularVelocity, facing = ui.facing,
            shootingZoom = cameraState.value.zoomRatio.takeIf { ui.facing == com.s25studio.core.model.LensFacing.BACK }))
        val cur = ui.settings
        val tuned = cur.copy(
            iso = r.capture.iso, shutterNs = r.capture.shutterNs, exposureCompensationEv = r.capture.exposureCompensationEv,
            whiteBalance = r.capture.whiteBalance, metering = r.capture.metering, focus = r.capture.focus,
        )
        val (merged, skipped) = director.applyLocks(tuned, cur, ui.locks)
        if (merged == cur) return
        val what = buildList {
            if (merged.iso != cur.iso || merged.shutterNs != cur.shutterNs || merged.exposureCompensationEv != cur.exposureCompensationEv) add("exposure")
            if (merged.whiteBalance != cur.whiteBalance) add("white balance")
            if (merged.metering != cur.metering) add("metering")
            if (merged.focus != cur.focus) add("focus")
        }.joinToString()
        val note = when (d.reason) {
            "Phone is moving" -> "Phone is moving: faster shutter set so the photo stays sharp"
            "Phone held still" -> "Phone held still: back to the normal shutter"
            else -> "${d.reason}: adjusted $what"
        } + if (skipped.isNotEmpty()) " (kept your locked ${skipped.joinToString()})" else ""
        _ui.update { it.copy(settings = merged, calibration = note, presetNotes = listOf("Live calibration: $note") + r.notes) }
        scheduleApply()
    }

    @Volatile private var lastSeen: String = ""

    private var lastTrackMs = 0L
    private var lastTrack: Pair<Float, Float>? = null

    /**
     * Focus "Track": keeps focus and exposure on the main subject (largest face, else largest detected
     * object) as it moves. Before, Track behaved exactly like AF-C, a button with no meaning of its own.
     */
    private fun trackSubject(r: MlResult) {
        if (_ui.value.settings.focus != FocusStrategy.SubjectTracking) { lastTrack = null; return }
        val now = System.currentTimeMillis()
        if (now - lastTrackMs < 700) return
        val face = r.faces.maxByOrNull { it.area }
        val c = face?.let { (it.left + it.right) / 2 to (it.top + it.bottom) / 2 }
            ?: r.objects.maxByOrNull { (it.right - it.left) * (it.bottom - it.top) }?.let { (it.left + it.right) / 2 to (it.top + it.bottom) / 2 }
            ?: return
        val prev = lastTrack
        if (prev != null && kotlin.math.abs(prev.first - c.first) < 0.05f && kotlin.math.abs(prev.second - c.second) < 0.05f) return
        lastTrack = c; lastTrackMs = now
        g.camera.focusAt(c.first, c.second, _ui.value.settings.metering)
    }

    @Volatile private var lastMeteredEv: Double? = null

    /** Director quick fix: manual ISO and shutter that expose the metered scene correctly. Stays in manual. */
    fun matchLight() {
        val ev = lastMeteredEv
        val lens = cameraState.value.activeLens
        val m = if (ev != null && lens != null) com.s25studio.engine.exposure.ExposureEngine.matchManual(ev, lens, _ui.value.settings.shutterNs) else null
        if (m == null) { _ui.update { it.copy(message = "No light reading yet") }; return }
        val (iso, t) = m
        updateSettings { it.copy(iso = iso, shutterNs = t) }
        _ui.update { it.copy(message = "Matched the light: ISO $iso, ${ShutterFormat.format(t)} (scene EV %.1f)".format(ev)) }
    }

    /** Director quick fix: base ISO and a fast shutter for the moon (Looney 11 for this lens). Stays in manual. */
    fun exposeMoon() {
        val lens = cameraState.value.activeLens
        val m = lens?.let { com.s25studio.engine.exposure.ExposureEngine.moonExposure(it) }
        if (m == null) { _ui.update { it.copy(message = "This lens has no manual exposure") }; return }
        val (iso, t) = m
        // Locked, so live calibration and the night merge don't put the dark-sky exposure back.
        updateSettings(lockChange = { it.copy(iso = true, shutter = true) }) { it.copy(iso = iso, shutterNs = t) }
        _ui.update { it.copy(message = "Exposed for the moon: ISO $iso, ${ShutterFormat.format(t)}. Tap Auto in Tune to undo.") }
    }

    /** Expert tip fix: nudge exposure compensation by [delta] EV (e.g. +0.7 for snow, -0.7 for a sunset). */
    fun nudgeEv(delta: Float) {
        updateSettings(lockChange = { it.copy(ev = true) }) { it.copy(exposureCompensationEv = (it.exposureCompensationEv + delta).coerceIn(-3f, 3f)) }
        _ui.update { it.copy(message = "Exposure %+.1f EV".format(it.settings.exposureCompensationEv)) }
    }

    private suspend fun runDirector(metered: Double?) {
        lastMeteredEv = metered
        val st = cameraState.value
        val ml = lastMl
        val obs = SceneObservation(
            timestampMs = System.currentTimeMillis(),
            labels = ml?.labels.orEmpty(), objects = ml?.objects.orEmpty(), faces = ml?.faces.orEmpty(),
            stats = lastStats, sensor = st.readout, motion = motion.value, activeLens = activeLens(), zoomRatio = st.zoomRatio,
            meteredEv100 = metered,
            // Regions older than 10 s may describe a different view.
            regions = lastRegions?.takeIf { System.currentTimeMillis() - it.timestampMs < 10_000 },
            // The AI's answer is about the view it saw: drop it once the phone swings to a new one.
            aiHint = lastAiHint?.takeIf { System.currentTimeMillis() - it.timestampMs < sceneAi.freshMs && (motion.value?.angularVelocity ?: 0f) < 0.4f && _ui.value.mode == CameraMode.AUTO_SCENE },
            sceneModel = lastSceneVote?.takeIf { System.currentTimeMillis() - it.timestampMs < 2_000 },
        )
        lastObs = obs
        if ((motion.value?.angularVelocity ?: 0f) >= 0.4f) lastAiHint = null
        val report = runCatching { director.analyze(obs, _ui.value.settings, _ui.value.locks, _ui.value.mode) }.getOrNull() ?: return
        // What the on-device models actually saw, recorded with each photo so a wrong scene can be traced.
        lastSeen = (obs.sceneModel?.shares.orEmpty().entries.sortedByDescending { it.value }.take(2).filter { it.value >= 0.1f }
            .map { (t, v) -> "scene model: ${t.label.lowercase()} ${(v * 100).toInt()}%" } + obs.labels.sortedByDescending { it.confidence }.take(8).map { (if (it.source.startsWith("EfficientNet")) it.source.substringAfter(": ") else it.text) + " ${(it.confidence * 100).toInt()}%" } +
            obs.faces.size.takeIf { it > 0 }?.let { listOf("$it face(s)") }.orEmpty() +
            obs.regions?.let { rg -> listOf("regions sky %d%% water %d%% people %d%%".format((rg.sky * 100).toInt(), (rg.water * 100).toInt(), (rg.person * 100).toInt())) }.orEmpty()).joinToString(", ")
        _ui.update { it.copy(report = report) }
        if (appSettings.directorAutoApply && report.sceneChanged && _ui.value.mode == CameraMode.AUTO_SCENE && report.overallConfidence > 0.55f) {
            withContext(Dispatchers.Main) { applyDirector() }
        }
    }

    /** One-tap Apply: takes Smart Director's proposal, keeping locked settings. */
    fun applyDirector() {
        val rep = _ui.value.report ?: return
        val proposed = rep.proposed ?: return
        _ui.update {
            it.copy(settings = proposed, preset = rep.preset, mode = rep.resolved?.mode ?: it.mode,
                presetNotes = rep.resolved?.notes.orEmpty(),
                message = "Applied: ${rep.preset?.name ?: "recommendation"}" + if (rep.skippedBecauseLocked.isNotEmpty()) " (kept locked: ${rep.skippedBecauseLocked.joinToString()})" else "")
        }
        calibrator.markApplied(sceneEvNow(), rep.lighting.value, System.currentTimeMillis())
        scheduleApply(); refreshLut()
    }

    // ---------------- Capture ----------------

    /**
     * A screen or projection already carries its maker's colour grade, so the look is applied at most at
     * 40% (S25 in a cinema: Vibrant at 100% took the dark tones of a warm advert from about RGB 46/27/16
     * to 46/22/6, a muddy brown).
     */
    private val SCREEN_LOOK_MAX = 0.4f

    private fun screenLook(ui: CameraUiState): CameraUiState =
        if (onScreen(ui) && ui.settings.lookIntensity > SCREEN_LOOK_MAX) ui.copy(settings = ui.settings.copy(lookIntensity = SCREEN_LOOK_MAX)) else ui

    /**
     * Night mode on a screen or projection takes one frame, as every other mode does and as the card says: a film shows
     * another picture in each frame of a night merge (S25, 28 Dec: 7 frames of a film, soft, with faint outlines of the others).
     */
    private fun screenDrive(ui: CameraUiState): CameraUiState =
        if (nightOnScreen(ui)) ui.copy(settings = ui.settings.copy(drive = DriveMode.SINGLE)) else ui

    private fun nightOnScreen(ui: CameraUiState): Boolean =
        ui.mode == CameraMode.NIGHT && ui.settings.drive == DriveMode.NIGHT_STACK && onScreen(ui)

    fun shutter() {
        val ui0 = _ui.value
        if (ui0.busy && !ui0.panoramaRunning) return
        if (ui0.mode == CameraMode.PANORAMA) { panorama(); return }
        val lens = activeLens() ?: return
        _ui.update { it.copy(busy = true, progress = null) }
        val ui = screenDrive(screenLook(ui0))
        // Its timer starts here, at the press.
        val shotMeta = meta(ui, lens)
        /** "Saved · 2.4 s": what the photo took, once there is one. */
        fun took(o: CaptureOutcome) = if (o.photoIds.isEmpty()) o.message else "${o.message} · ${shotMeta.timer.short()}"
        viewModelScope.launch {
            val outcome = runCatching {
                g.pipeline.capture(ui.settings, lens, shotMeta, { p -> _ui.update { it.copy(progress = p) } }, handheldNightPlan(ui, lens), peopleShutterPlan(ui, lens), autoHdrClip(ui, lens),
                    lastMl?.faces.orEmpty().map { com.s25studio.engine.imaging.computational.FaceLift.Box(it.left, it.top, it.right, it.bottom) },
                    moonFocal(ui, lens)?.let { f -> CapturePipeline.MoonHint(f, com.s25studio.engine.director.AutoSceneGuard.moonSpots(lastObs, f)) }, onSunset(ui), sunInSky(ui),
                    if (onSunset(ui) || sunInSky(ui)) com.s25studio.engine.director.AutoSceneGuard.sunBracket(lastObs, focalInUse(lens), ground = sunInSky(ui) && (ui.report?.sceneEv100 ?: 0.0) >= 11.0) else listOf(-2f, -1f, 0f),
                    dayMoon(ui, lens), hdrPlan(ui, lens), phoneNight(ui, lens))
            }
            outcome.onSuccess { o ->
                val pending = o.pendingSave
                if (pending != null) {
                    if (o.exposureChanged) calibrator.reset()
                    // Shutter is free again right away; the thumbnail comes from the camera's own JPEG.
                    _ui.update { it.copy(busy = false, progress = null, lastThumb = o.quickThumb ?: it.lastThumb, savingCount = it.savingCount + 1) }
                    val saved = runCatching { pending.await() }
                    val done = saved.getOrNull()?.let(::took)
                    _ui.update { st ->
                        st.copy(savingCount = (st.savingCount - 1).coerceAtLeast(0),
                            message = done ?: "Save failed: ${saved.exceptionOrNull()?.message}",
                            lastPhotoId = saved.getOrNull()?.photoIds?.lastOrNull() ?: st.lastPhotoId)
                    }
                    return@onSuccess
                }
                // The bracket's darker frames must not linger in the live meter (S25: EV 8.8 shown after an HDR shot at EV ~7.4).
                calibrator.reset()
                val done = took(o)
                _ui.update { it.copy(busy = false, progress = null, message = done, lastPhotoId = o.photoIds.lastOrNull() ?: it.lastPhotoId) }
                o.photoIds.lastOrNull()?.let { loadThumb(it) }
            }.onFailure { e ->
                _ui.update { it.copy(busy = false, progress = null, message = "Capture failed: ${e.message}") }
            }
        }
    }

    /**
     * Whatever the mode or preset, a handheld shot in dim light should not come out blurred (S25,
     * restaurant: Auto Scene took ISO 7227 at 1/25 s, people and food soft). When the camera is about
     * to use a slow shutter for a single handheld JPEG, take short frames and merge them instead.
     * Pro Manual (the user's own choice), RAW, tripod use and long-exposure modes are left alone.
     */
    /** True when a shot right now would be taken as a handheld low-light merge (so "use Night mode" is moot). */
    fun autoMergesLowLight(): Boolean = activeLens()?.let { handheldNightPlan(_ui.value, it) != null } == true

    /** True when a shot right now would use a faster shutter for faces (so the shake warning is moot). */
    fun autoFreezesPeople(): Boolean = activeLens()?.let { peopleShutterPlan(_ui.value, it) != null } == true

    /**
     * Auto exposure picked a slow shutter with ISO to spare and people are in the frame: take the one
     * frame at 1/125 s and a higher ISO instead (front or back camera). Only when the user left exposure
     * on auto, and the scene isn't dim (that is the low-light merge's job).
     */
    private fun peopleShutterPlan(ui: CameraUiState, lens: LensInfo): com.s25studio.engine.exposure.PeopleShutter.Plan? {
        val s = ui.settings
        if (s.iso != null || s.shutterNs != null || ui.locks.iso || ui.locks.shutter) return null
        if (s.flash && lens.flashAvailable) return null // the flash lights the faces; a fixed fast shutter would fight it
        if (s.drive != DriveMode.SINGLE && s.drive != DriveMode.TIMER && s.drive != DriveMode.HDR_STACK) return null
        if (s.format.needsRaw || s.format == ImageFormat.ULTRA_HDR) return null
        if (ui.mode == CameraMode.PRO_MANUAL || ui.mode == CameraMode.RAW_STUDIO || ui.mode == CameraMode.ASTRO || (ui.mode == CameraMode.NIGHT && !onScreen(ui)) || ui.mode == CameraMode.LONG_EXPOSURE) return null
        if (handheldNightPlan(ui, lens) != null) return null
        val r0 = cameraState.value.readout
        if (onScreen(ui)) return com.s25studio.engine.exposure.PeopleShutter.screen(r0.iso, r0.exposureNs, lens)
        val people = com.s25studio.engine.director.AutoSceneGuard.people(lastObs, ui.report?.subject?.value)
        val r = cameraState.value.readout
        val focal = lens.equivalentFocalLength35mm.toDouble() * cameraState.value.zoomRatio
        return com.s25studio.engine.exposure.PeopleShutter.plan(r.iso, r.exposureNs, lens, people, focal.takeIf { it > 0 })
    }

    /**
     * How far the current zoom goes past the nearest optical lens. The S25's 2x is a crop of the 50 MP
     * main sensor that still fills a 12 MP photo, so it counts as optical here.
     */
    private fun digitalZoomNow(ui: CameraUiState): Float {
        val z = cameraState.value.zoomRatio
        val base = ui.lensOptions.filter { it.optical && it.zoomRatio <= z + 0.05f }.maxOfOrNull { it.zoomRatio } ?: 1f
        val dz = z / base
        return if (base < 1.5f && z <= 2.05f) 1f else dz.coerceAtLeast(1f)
    }

    /** Why a dim handheld shot is about to be taken as one frame, for the photo's record; null if not dim or merged. */
    private fun lowLightSkipReason(ui: CameraUiState, lens: LensInfo): String? {
        if (phoneNight(ui, lens)) return null
        val r = cameraState.value.readout
        val iso = r.iso ?: return null; val t = (r.exposureNs ?: return null) / 1e9
        if (iso * t < com.s25studio.engine.exposure.HandheldNight.MIN_ISO * com.s25studio.engine.exposure.HandheldNight.SLOW_SHUTTER_S * 0.9) return null
        if (handheldNightPlan(ui, lens) != null) return null
        val s = ui.settings
        return when {
            !appSettings.lowLightMerge -> "Sharp low-light shots is off in Settings"
            s.flash && lens.flashAvailable -> "flash on"
            onScreen(ui) -> "a screen or projection: merging would smear the moving picture"
            s.drive == DriveMode.NIGHT_STACK || s.drive == DriveMode.LONG_EXPOSURE_STACK || s.drive == DriveMode.HDR_STACK -> null
            s.drive != DriveMode.SINGLE && s.drive != DriveMode.TIMER -> "drive ${s.drive.name.lowercase()}"
            s.format.needsRaw || s.format == ImageFormat.ULTRA_HDR -> "format ${s.format.label}"
            ui.mode == CameraMode.PRO_MANUAL || ui.mode == CameraMode.ASTRO || ui.mode == CameraMode.RAW_STUDIO -> "${ui.mode.title} mode"
            motion.value?.onTripod == true -> "phone was resting still"
            else -> "live view read ISO $iso, ${ShutterFormat.format(r.exposureNs!!)}"
        }
    }

    /** True when a shot right now would merge exposures for a bright background. */
    fun autoHdrs(): Boolean = activeLens()?.let { autoHdrClip(_ui.value, it) != null } == true

    /**
     * Auto Scene with a bright window or sky in view (more than 8% washed out to white): merge the normal
     * exposure with two darker ones, instead of only warning. Not when it's dim (the low-light merge),
     * on a screen, or when the user set exposure, drive or format themselves.
     */
    private fun autoHdrClip(ui: CameraUiState, lens: LensInfo): Float? {
        if (!appSettings.autoHdr || ui.mode != CameraMode.AUTO_SCENE || !lens.supportsManualSensor) return null
        val s = ui.settings
        if (s.flash && lens.flashAvailable) return null // one flash frame, not three
        if (s.iso != null || s.shutterNs != null || ui.locks.iso || ui.locks.shutter || ui.locks.ev) return null
        if (s.drive != DriveMode.SINGLE && s.drive != DriveMode.TIMER) return null
        if (s.format.needsRaw || s.format == ImageFormat.ULTRA_HDR) return null
        if (onScreen(ui) || handheldNightPlan(ui, lens) != null) return null
        // The view itself is changing (a moving car, people walking past): the merge would fall back to
        // the normal frame wherever things moved, so it would cost a second and gain nothing.
        if ((lastStats?.frameDifference ?: 0f) > 0.06f || (motion.value?.angularVelocity ?: 0f) > 0.35f) return null
        val clip = lastStats?.highlightClipFraction ?: return null
        return clip.takeIf { it > 0.08f || onSunset(ui) || sunInSky(ui) || com.s25studio.engine.director.AutoSceneGuard.paleSky(lastObs) }
    }

    /** True when a shot right now would first look for the moon and expose for it. */
    fun autoMoon(): Boolean = activeLens()?.let { moonFocal(_ui.value, it) != null } == true

    /** True when that merge would be for the daytime sun in the sky. */
    fun autoSunInSky(): Boolean = autoHdrs() && sunInSky(_ui.value)

    private fun sunInSky(ui: CameraUiState): Boolean = !onSunset(ui) && com.s25studio.engine.director.AutoSceneGuard.sunInSky(lastObs, ui.report?.sceneEv100, activeLens()?.let { focalInUse(it) })

    /** The 35 mm focal length of the picture right now, zoom included. */
    private fun focalInUse(lens: LensInfo): Double? = (lens.equivalentFocalLength35mm.toDouble() * cameraState.value.zoomRatio).takeIf { it > 0 }

    /** True when the pale moon of a daytime sky will get more contrast. */
    fun autoDayMoon(): Boolean = activeLens()?.let { dayMoon(_ui.value, it) != null } == true

    private fun dayMoon(ui: CameraUiState, lens: LensInfo): CapturePipeline.MoonHint? {
        val s = ui.settings
        if (!autoFinishes(ui) || ui.facing != LensFacing.BACK || s.format.needsRaw || s.format == ImageFormat.ULTRA_HDR) return null
        val focal = focalInUse(lens) ?: return null
        return com.s25studio.engine.director.AutoSceneGuard.paleMoon(lastObs, ui.report?.sceneEv100, focal)?.let { CapturePipeline.MoonHint(focal, listOf(it)) }
    }

    /** True when a selfie or portrait shot right now would get a softly blurred background. */
    fun autoPortrait(): Boolean = appSettings.portraitBlur != com.s25studio.engine.imaging.PortraitBlur.OFF && autoPortrait(_ui.value)

    private fun autoPortrait(ui: CameraUiState): Boolean = autoFinishes(ui) && ui.report?.let { com.s25studio.engine.director.AutoSceneGuard.portrait(lastObs, it.subject.value, it.overallConfidence) } == true

    /** Auto Scene adds its own touches only to its own Natural photos: no preset, no other look, one shot. */
    private fun autoFinishes(ui: CameraUiState): Boolean = appSettings.autoTouches && ui.mode == CameraMode.AUTO_SCENE && ui.preset == null &&
        ui.settings.look == LookId.NAT && (ui.settings.drive == DriveMode.SINGLE || ui.settings.drive == DriveMode.TIMER)

    /** The scene whose colours get a small touch in this photo, or null. */
    private fun colourScene(ui: CameraUiState): com.s25studio.core.model.SubjectType? =
        ui.report?.takeIf { autoFinishes(ui) }?.let { com.s25studio.engine.director.AutoSceneGuard.colourScene(lastObs, it.subject.value, it.overallConfidence, it.sceneEv100) }

    /** True when that merge would be for a sunset. */
    fun autoSunset(): Boolean = autoHdrs() && onSunset(_ui.value)

    /** Exposure, drive and format are the app's to choose: nothing locked or set by the user, one JPEG, no flash. */
    private fun autoMayChoose(ui: CameraUiState, lens: LensInfo): Boolean {
        val s = ui.settings
        return lens.supportsManualSensor && s.iso == null && s.shutterNs == null && !ui.locks.iso && !ui.locks.shutter && !ui.locks.ev &&
            !(s.flash && lens.flashAvailable) && !s.format.needsRaw && s.format != ImageFormat.ULTRA_HDR
    }

    /** Auto Scene or Night with what may be the moon in view: the focal length in use, for its size in the photo. */
    private fun moonFocal(ui: CameraUiState, lens: LensInfo): Double? {
        val s = ui.settings
        val single = s.drive == DriveMode.SINGLE || s.drive == DriveMode.TIMER
        if (!(ui.mode == CameraMode.AUTO_SCENE && single) && !(ui.mode == CameraMode.NIGHT && s.drive == DriveMode.NIGHT_STACK)) return null
        if (ui.facing != LensFacing.BACK || !autoMayChoose(ui, lens) || onScreen(ui)) return null
        val focal = focalInUse(lens) ?: return null
        return focal.takeIf { com.s25studio.engine.director.AutoSceneGuard.maybeMoon(lastObs, ui.report?.subject?.value, ui.report?.sceneEv100, focal) }
    }

    /** A sunset is worth the three-exposure merge even when only the sun itself is washed out. */
    private fun onSunset(ui: CameraUiState): Boolean = com.s25studio.engine.director.AutoSceneGuard.sunset(lastObs, ui.report?.lighting?.value, ui.report?.sceneEv100)

    /** The camera is pointed at a screen or projection: a moving picture that a merge would smear. */
    private fun onScreen(ui: CameraUiState): Boolean = ui.report?.let { com.s25studio.engine.director.AutoSceneGuard.screen(lastObs, it.subject.value, it.subject.confidence, it.sceneEv100) } == true

    /** True in HDR mode (and presets that use it), when its frames are the app's to choose. */
    fun hdrMode(): Boolean = activeLens()?.let { hdrPlan(_ui.value, it) != null } == true

    /** HDR mode's frames: none slower than the hand can hold, and short merged ones in dim light. */
    private fun hdrPlan(ui: CameraUiState, lens: LensInfo): com.s25studio.engine.exposure.HdrPlan.Plan? {
        val s = ui.settings; val r = cameraState.value.readout
        if (s.drive != DriveMode.HDR_STACK || !lens.supportsManualSensor) return null
        val iso = s.iso ?: r.iso ?: return null; val t = s.shutterNs ?: r.exposureNs ?: return null
        return com.s25studio.engine.exposure.HdrPlan.plan(iso, t, lens, focalInUse(lens), handheldNightPlan(ui, lens), peopleShutterPlan(ui, lens), steady = motion.value?.onTripod == true)
    }

    /** The view changes by more than the hand's own movement explains. */
    private fun viewMoving(): Boolean = (lastStats?.frameDifference ?: 0f) - (motion.value?.angularVelocity ?: 0f) * 0.02f > 0.04f

    /** This photo goes to the phone's own Night processing. */
    private fun phoneNight(ui: CameraUiState, lens: LensInfo): Boolean = com.s25studio.engine.exposure.PhoneNight.use(nightSituation(ui, lens))

    /** For the photo's record: why a dim photo was not taken with the phone's own Night processing. */
    private fun phoneNightSkipReason(ui: CameraUiState, lens: LensInfo): String? = nightSituation(ui, lens)
        .takeIf { com.s25studio.engine.exposure.PhoneNight.dim(it) }?.let { com.s25studio.engine.exposure.PhoneNight.whyNot(it) }

    private fun nightSituation(ui: CameraUiState, lens: LensInfo): com.s25studio.engine.exposure.PhoneNight.Situation {
        val s = ui.settings; val l = ui.locks
        return com.s25studio.engine.exposure.PhoneNight.Situation(
            offered = g.camera.offersPhoneNight(lens), enabled = appSettings.phoneNight, mode = ui.mode, settings = s,
            dimHandheld = handheldNightPlan(ui, lens) != null, onScreen = onScreen(ui), flash = s.flash && lens.flashAvailable,
            peopleMoving = viewMoving() && com.s25studio.engine.director.AutoSceneGuard.people(lastObs, ui.report?.subject?.value),
            locked = l.iso || l.shutter || l.ev || l.whiteBalance || l.focus, directLens = g.camera.boundPhysicalId != null, meteredEv = lastMeteredEv)
    }

    private fun handheldNightPlan(ui: CameraUiState, lens: LensInfo): com.s25studio.engine.exposure.HandheldNight.Plan? {
        val s = ui.settings
        // Night mode and presets that stack frames ask for the merge themselves.
        val stacking = s.drive == DriveMode.NIGHT_STACK
        if (!appSettings.lowLightMerge && !stacking) return null
        if (stacking && (s.iso != null || s.shutterNs != null || !lens.supportsManualSensor)) return null
        // The user chose the flash for the dark: one flash frame, not a merge of unlit ones.
        if (s.flash && lens.flashAvailable) return null
        if (onScreen(ui)) return null
        if (s.drive != DriveMode.SINGLE && s.drive != DriveMode.TIMER && s.drive != DriveMode.HDR_STACK && !stacking) return null
        if (s.drive == DriveMode.HDR_STACK && (s.iso != null || s.shutterNs != null)) return null
        if (s.format.needsRaw || s.format == ImageFormat.ULTRA_HDR) return null
        if (ui.mode == CameraMode.PRO_MANUAL || ui.mode == CameraMode.ASTRO || ui.mode == CameraMode.RAW_STUDIO) return null
        val steady = motion.value?.onTripod == true
        if (steady && !stacking) return null
        val r = cameraState.value.readout
        val people = com.s25studio.engine.director.AutoSceneGuard.people(lastObs, ui.report?.subject?.value)
        val focal = lens.equivalentFocalLength35mm.toDouble() * cameraState.value.zoomRatio
        return com.s25studio.engine.exposure.HandheldNight.plan(r.iso, r.exposureNs, lens, people, focal.takeIf { it > 0 }, lastStats?.highlightClipFraction ?: 0f,
            moving = viewMoving(),
            // Not for the moon or a night sky: their dark is meant to stay dark.
            missingEv = lastStats?.takeIf { ui.report?.subject?.value != com.s25studio.core.model.SubjectType.NIGHT_SKY && moonFocal(ui, lens) == null }
                ?.let { com.s25studio.engine.exposure.HandheldNight.missingEv(it.p50, it.p95, it.highlightClipFraction) } ?: 0.0,
            handSpeed = motion.value?.angularVelocity, steady = steady)
    }

    /** The live view at the press: what auto exposure had settled on and how bright that looked, which every exposure choice starts from. */
    private fun viewLine(): String? {
        val r = cameraState.value.readout; val st = lastStats
        return listOfNotNull(
            r.iso?.let { "ISO $it" }, r.exposureNs?.let { ShutterFormat.format(it) },
            lastMeteredEv?.let { "EV100 %.1f".format(it) },
            st?.let { "middle tone %d%%, bright parts %d%%, washed out %.1f%%, black %.1f%%".format((it.p50 * 100).toInt(), (it.p95 * 100).toInt(), it.highlightClipFraction * 100, it.shadowClipFraction * 100) },
            st?.let { "change between views %.3f".format(it.frameDifference) },
        ).takeIf { it.isNotEmpty() }?.let { "Live view: " + it.joinToString(" · ") }
    }

    /** How the phone was held, and the lens that took the picture. */
    private fun phoneLine(lens: LensInfo): String? {
        val r = cameraState.value.readout; val m = motion.value
        return listOfNotNull(
            m?.let { if (it.onTripod) "resting still" else "hand movement %.3f rad/s".format(it.angularVelocity) },
            m?.let { "tilt %.0f, roll %.0f degrees".format(it.pitchDegrees, it.rollDegrees) },
            "camera ${r.activePhysicalCameraId ?: lens.cameraId}",
            r.focusDistanceDiopters?.let { if (it < 0.05f) "focus far away" else "focus at %.2f m".format(1f / it) },
            "digital zoom %.1fx".format(digitalZoomNow(_ui.value)),
        ).joinToString(" · ").let { "Phone: $it" }
    }

    /**
     * What the app asked the camera for at the moment of the press: preset, mode, scene and every
     * capture setting. The camera's actual values are read back from the photo itself when it is
     * saved (see CapturePipeline.actualSettings), so the photo records both.
     */
    private fun meta(ui: CameraUiState, lens: LensInfo): CaptureMeta {
        val st = ui.settings
        val eq = (lens.equivalentFocalLength35mm * cameraState.value.zoomRatio).toInt()
        // The record says what the screen said: when the scene was unclear, it says so, with the guess.
        val scene = ui.report?.let { r ->
            val unsure = r.preset == null && r.overallConfidence < com.s25studio.engine.director.SmartDirector.MIN_SUGGEST_CONFIDENCE
            (if (unsure) "unclear (best guess ${r.subject.value.label})" else r.subject.value.label) + " · ${r.lighting.value.label}"
        }
        val wb = when (val w = st.whiteBalance) {
            WhiteBalance.Auto -> "auto"
            is WhiteBalance.Kelvin -> "${w.kelvin} K"
            is WhiteBalance.Preset -> w.mode.name.lowercase().replace('_', ' ')
        }
        val focus = when (val f = st.focus) {
            is FocusStrategy.Manual -> "manual %.1f dpt".format(f.diopters)
            else -> f::class.simpleName.orEmpty().replace(Regex("([a-z])([A-Z])"), "$1 $2").lowercase()
        }
        val lines = listOfNotNull(
            "App: ${com.s25studio.camera.BuildConfig.BUILD_ID}",
            lowLightSkipReason(ui, lens)?.let { "Low light: one frame ($it)" },
            phoneNightSkipReason(ui, lens)?.let { "Phone's own night processing: not used ($it)" },
            aiLine(),
            "Preset: " + (ui.preset?.let { "${it.name} (${it.category.title})" } ?: "none"),
            "Mode: ${ui.mode.title}" + (scene?.let { " · Scene: $it" } ?: ""),
            colourScene(ui)?.let { "Auto colours: ${it.label.lowercase()}" },
            lastSeen.ifBlank { null }?.let { "Labels seen: $it" },
            viewLine(),
            phoneLine(lens),
            listOfNotNull("sharp low-light shots".takeIf { !appSettings.lowLightMerge }, "auto HDR".takeIf { !appSettings.autoHdr }, "finishing touches".takeIf { !appSettings.autoTouches }, "grain cleaning and light balance".takeIf { !appSettings.photoFinish })
                .takeIf { it.isNotEmpty() }?.let { "Switched off in Settings: ${it.joinToString(", ")}" },
            "Asked for: " + listOfNotNull(
                "ISO " + (st.iso?.toString() ?: "auto"),
                "shutter " + (st.shutterNs?.let { ShutterFormat.format(it) } ?: "auto"),
                if (st.iso == null) "EV %+.1f".format(st.exposureCompensationEv) else null,
                "WB $wb", "metering ${st.metering.label.lowercase()}", "focus $focus",
                "%.1f× (%d mm eq)".format(cameraState.value.zoomRatio, eq), st.format.label,
                "look ${st.look.title} ${(st.lookIntensity * 100).toInt()}%",
                if (st.flash) "flash on" else null,
            ).joinToString(" · "),
        )
        return CaptureMeta(ui.mode, ui.preset?.id, lines.joinToString("\n"), appSettings.stripLocation, appSettings.keepOriginals, st.jpegQuality, png = appSettings.capturePng, meteredEv100 = lastMeteredEv,
            digitalZoom = digitalZoomNow(ui),
            photoFinish = com.s25studio.engine.imaging.FinishPlan.plan(appSettings.photoFinish, ui.mode, st.drive, ui.preset?.id,
                handSet = ui.locks.iso || ui.locks.shutter || ui.locks.ev, sceneEv100 = lastMeteredEv, sunset = onSunset(ui)),
            finish = com.s25studio.engine.imaging.PortraitFinish.plan(ui.mode, ui.preset?.id, st.drive, st.look, ui.facing == LensFacing.FRONT,
                appSettings.portraitBlur, appSettings.skinFinish, appSettings.mirrorSelfies, autoPortrait(ui)),
            grade = com.s25studio.engine.imaging.SceneColour.grade(colourScene(ui)))
    }

    private fun panorama() {
        val lens = activeLens() ?: return
        val hfov = Panorama.horizontalFov(lens.primaryFocalLengthMm * cameraState.value.zoomRatio, lens.sensorWidthMm.coerceAtLeast(1f))
        val ui = _ui.value
        if (!ui.panoramaRunning) {
            _ui.update { it.copy(panoramaRunning = true, busy = true, message = "Pan slowly to the right. Tap again to finish.") }
            viewModelScope.launch {
                runCatching { g.pipeline.panoramaStart() }
                while (_ui.value.panoramaRunning) {
                    runCatching { if (g.pipeline.panoramaTick(hfov)) _ui.update { it.copy(progress = CaptureProgress.Frames(0, 0, "Panorama frame captured")) } }
                    delay(100)
                }
            }
        } else {
            _ui.update { it.copy(panoramaRunning = false, progress = CaptureProgress.Processing("Stitching panorama")) }
            viewModelScope.launch {
                val o = runCatching { g.pipeline.panoramaFinish(hfov, ui.settings, meta(ui, lens)) }
                _ui.update { it.copy(busy = false, progress = null, message = o.getOrNull()?.message ?: "Panorama failed: ${o.exceptionOrNull()?.message}") }
                o.getOrNull()?.photoIds?.lastOrNull()?.let { loadThumb(it); _ui.update { s -> s.copy(lastPhotoId = it) } }
            }
        }
    }

    private fun loadThumb(id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            val p = g.db.photos().get(id) ?: return@launch
            val bmp = runCatching { BitmapIO.decodeUprightFromUri(g.context, Uri.parse(p.displayUri), 256) }.getOrNull()
            _ui.update { it.copy(lastThumb = bmp) }
        }
    }

    fun consumeMessage() = _ui.update { it.copy(message = null) }

    fun setWhiteBalanceKelvin(k: Int?) = updateSettings({ it.copy(whiteBalance = k != null) }) {
        it.copy(whiteBalance = k?.let { kv -> WhiteBalance.Kelvin(kv) } ?: WhiteBalance.Auto)
    }

    fun setDrive(d: DriveMode) = updateSettings { it.copy(drive = d) }

    fun lensRoleLabel(): String = activeLens()?.role?.label ?: LensRole.UNKNOWN.label

    override fun onCleared() {
        directorJob?.cancel()
        analyzer.close()
        lutEffect.processor.release()
        g.camera.unbind()
        g.motion.stop()
    }

    // The S25 switches between its main lens and the 3x lens at 3x and beyond by itself (close up or
    // in dim light it crops the main lens). Each has its own focus range, so a manual focus distance
    // is sent again, clamped to the new lens, whenever the phone reports a different lens.
    init {
        viewModelScope.launch {
            var lastPhys: String? = cameraState.value.readout.activePhysicalCameraId
            cameraState.collect { st ->
                val id = st.readout.activePhysicalCameraId
                if (id == lastPhys) return@collect
                lastPhys = id
                val f = _ui.value.settings.focus
                if (f is FocusStrategy.Manual || f == FocusStrategy.Infinity || f == FocusStrategy.Hyperfocal) scheduleApply()
            }
        }
    }
}
