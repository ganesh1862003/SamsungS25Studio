package com.s25studio.camera.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.camera.core.Preview
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.s25studio.camera.AppGraph
import com.s25studio.camera.camera.AssistConfig
import com.s25studio.camera.camera.LutPreviewEffect
import com.s25studio.camera.camera.MlResult
import com.s25studio.camera.camera.SceneAnalyzer
import com.s25studio.camera.data.AppSettings
import com.s25studio.camera.processing.BitmapIO
import com.s25studio.camera.processing.CaptureMeta
import com.s25studio.camera.processing.CaptureProgress
import com.s25studio.core.model.CameraMode
import com.s25studio.core.model.CaptureSettings
import com.s25studio.core.model.DriveMode
import com.s25studio.core.model.FocusStrategy
import com.s25studio.core.model.FrameStats
import com.s25studio.core.model.ImageFormat
import com.s25studio.core.model.LensFacing
import com.s25studio.core.model.LensInfo
import com.s25studio.core.model.LensRole
import com.s25studio.core.model.LightingProfile
import com.s25studio.core.model.LookId
import com.s25studio.core.model.ManualLocks
import com.s25studio.core.model.ModeAvailability
import com.s25studio.core.model.SceneObservation
import com.s25studio.core.model.ShutterFormat
import com.s25studio.core.model.WhiteBalance
import com.s25studio.engine.color.Lut3D
import com.s25studio.engine.color.SignatureLooks
import com.s25studio.engine.director.DirectorReport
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

data class LensOption(val label: String, val zoomRatio: Float, val optical: Boolean, val detail: String)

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
    val lensOptions: List<LensOption> = emptyList(),
    val facing: LensFacing = LensFacing.BACK,
    val panoramaRunning: Boolean = false,
    val mlLatencyMs: Long = 0,
)

class CameraViewModel(private val g: AppGraph) : ViewModel() {
    private val _ui = MutableStateFlow(CameraUiState())
    val ui: StateFlow<CameraUiState> = _ui.asStateFlow()
    val cameraState = g.camera.state
    val motion = g.motion.motion

    private var appSettings = AppSettings()
    private val director = SmartDirector({ PresetLibrary.all }, g.presetEngine)
    private var lastMl: MlResult? = null
    private var lastStats: FrameStats? = null
    private var directorJob: Job? = null
    private var applyJob: Job? = null
    private var boundFacing: LensFacing? = null
    val lutEffect: LutPreviewEffect = LutPreviewEffect.create()

    private val analyzer = SceneAnalyzer(
        config = { AssistConfig(appSettings.zebra, appSettings.zebraThreshold, appSettings.focusPeaking, appSettings.smartDirector) },
        onStats = { s, ov -> lastStats = s; _ui.update { it.copy(stats = s, overlay = ov ?: if (appSettings.zebra || appSettings.focusPeaking) it.overlay else null) } },
        onMl = { r -> lastMl = r; _ui.update { it.copy(mlLatencyMs = r.latencyMs) } },
    )

    init {
        _ui.update { it.copy(availability = g.compatibility.evaluateAll().associateBy { a -> a.mode }, lensOptions = lensOptions(LensFacing.BACK)) }
        viewModelScope.launch {
            g.settings.settings.collect { s ->
                val first = appSettings == AppSettings() && s != appSettings
                appSettings = s
                if (first) _ui.update { it.copy(settings = it.settings.copy(look = s.defaultLook, lookIntensity = s.defaultLookIntensity, jpegQuality = s.jpegQuality)) }
                refreshLut()
            }
        }
        directorJob = viewModelScope.launch(Dispatchers.Default) {
            while (isActive) {
                delay(500)
                if (appSettings.smartDirector && !_ui.value.busy) runDirector()
            }
        }
    }

    private fun activeLens(): LensInfo? = cameraState.value.activeLens

    fun bind(owner: LifecycleOwner, surfaceProvider: Preview.SurfaceProvider) {
        viewModelScope.launch {
            val facing = _ui.value.facing
            val lens = pickLens(facing) ?: run { _ui.update { it.copy(message = "No camera available") }; return@launch }
            runCatching {
                g.camera.bind(owner, surfaceProvider, lens, _ui.value.settings.format, analyzer, lutEffect)
                boundFacing = facing
                g.camera.apply(_ui.value.settings)
            }.onFailure { e -> _ui.update { it.copy(message = "Camera error: ${e.message}") } }
        }
        g.motion.start()
    }

    fun unbind() {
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
    private fun lensOptions(facing: LensFacing): List<LensOption> {
        val dev = g.device
        val base = pickLens(facing) ?: return emptyList()
        val baseEq = base.equivalentFocalLength35mm.takeIf { it > 0f } ?: return listOf(LensOption("1x", 1f, true, "Main"))
        val range = base.zoomRatioRange
        val out = mutableListOf<LensOption>()
        val lenses = if (facing == LensFacing.BACK) dev.backLenses else dev.frontLenses
        lenses.filter { it.equivalentFocalLength35mm > 0f }.forEach { l ->
            val r = l.equivalentFocalLength35mm / baseEq
            if (r in (range.lower - 0.05f)..(range.upper + 0.05f) && out.none { kotlin.math.abs(it.zoomRatio - r) < 0.15f }) {
                out += LensOption(fmtZoom(r), r.coerceIn(range.lower, range.upper), true, "${l.role.label} · ${l.equivalentFocalLength35mm.toInt()}mm eq · optical")
            }
        }
        if (out.none { kotlin.math.abs(it.zoomRatio - 1f) < 0.1f }) out += LensOption("1x", 1f, true, "Main · ${baseEq.toInt()}mm eq")
        if (range.upper >= 2f && out.none { kotlin.math.abs(it.zoomRatio - 2f) < 0.2f }) {
            val hiRes = base.pixelArray.megapixels >= 40.0
            out += LensOption("2x", 2f, false, if (hiRes) "${(baseEq * 2).toInt()}mm eq · sensor crop of ${base.pixelArray.megapixels.toInt()} MP" else "${(baseEq * 2).toInt()}mm eq · digital")
        }
        val maxOptical = out.filter { it.optical }.maxOfOrNull { it.zoomRatio } ?: 1f
        if (range.upper > maxOptical * 2.5f) {
            val r = minOf(range.upper, 10f)
            out += LensOption(fmtZoom(r), r, false, "${(baseEq * r).toInt()}mm eq · digital zoom")
        }
        return out.sortedBy { it.zoomRatio }
    }

    private fun fmtZoom(r: Float) = if (r < 1f) "%.1fx".format(r) else if (r % 1f < 0.05f) "${r.toInt()}x" else "%.1fx".format(r)

    // ---------------- Settings & modes ----------------

    fun updateSettings(lockChange: (ManualLocks) -> ManualLocks = { it }, change: (CaptureSettings) -> CaptureSettings) {
        _ui.update { it.copy(settings = change(it.settings), locks = lockChange(it.locks)) }
        scheduleApply()
        refreshLut()
    }

    fun setLocks(locks: ManualLocks) = _ui.update { it.copy(locks = locks) }

    private fun scheduleApply() {
        applyJob?.cancel()
        applyJob = viewModelScope.launch {
            delay(40)
            val s = _ui.value.settings
            g.camera.apply(s)
        }
    }

    fun setZoom(r: Float) { updateSettings { it.copy(zoomRatio = r) } }

    fun tapFocus(x: Float, y: Float) = g.camera.focusAt(x, y, _ui.value.settings.metering)

    fun setLook(look: LookId, intensity: Float = _ui.value.settings.lookIntensity) =
        updateSettings({ it.copy(look = true) }) { it.copy(look = look, lookIntensity = intensity) }

    private fun refreshLut() {
        val s = _ui.value.settings
        viewModelScope.launch(Dispatchers.Default) {
            val lut = Lut3D.bake(SignatureLooks.gradeAt(s.look, 1f), 25)
            lutEffect.processor.setLut(lut)
            lutEffect.processor.intensity = s.lookIntensity.coerceIn(0f, 1f)
            lutEffect.processor.enabled = s.look != LookId.NONE && s.format != ImageFormat.ULTRA_HDR
        }
    }

    fun setMode(mode: CameraMode, owner: LifecycleOwner? = null, sp: Preview.SurfaceProvider? = null) {
        val av = g.compatibility.evaluate(mode)
        val target = if (av.available) mode else av.alternative ?: CameraMode.AUTO_SCENE
        val msg = if (!av.available) "${mode.title}: ${av.note}" else av.note
        val cur = _ui.value.settings
        val readout = cameraState.value.readout
        var s = cur.copy(drive = target.defaultDrive, timerSeconds = 0)
        var preset: Preset? = null
        when (target) {
            CameraMode.AUTO_SCENE -> s = s.copy(iso = null, shutterNs = null, focus = FocusStrategy.Continuous)
            CameraMode.PRO_MANUAL -> s = s.copy(iso = readout.iso ?: 100, shutterNs = readout.exposureNs ?: 8_000_000L)
            CameraMode.RAW_STUDIO -> s = s.copy(format = ImageFormat.RAW_PLUS_JPEG)
            CameraMode.TIMER -> s = s.copy(timerSeconds = 3)
            CameraMode.INTERVAL -> s = s.copy(intervalSeconds = 5, intervalCount = 20)
            CameraMode.HDR, CameraMode.NIGHT, CameraMode.BURST, CameraMode.BRACKETING, CameraMode.PANORAMA -> {}
            else -> preset = defaultPresetFor(target)
        }
        _ui.update { it.copy(mode = target, settings = s, message = msg, preset = null, presetNotes = emptyList()) }
        if (preset != null) applyPreset(preset) else scheduleApply()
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
        val r = g.presetEngine.resolve(p, Conditions(lighting, env, ev, onTripod = motion.value.onTripod))
        val (merged, skipped) = director.applyLocks(r.capture, _ui.value.settings, _ui.value.locks)
        val notes = r.notes + if (skipped.isNotEmpty()) listOf("Kept your locked settings: ${skipped.joinToString()}") else emptyList()
        _ui.update { it.copy(settings = merged, preset = p, presetNotes = notes, mode = r.mode, message = "Preset: ${p.name}") }
        scheduleApply(); refreshLut()
        if (owner != null && sp != null && g.camera.needsRebind(merged.format)) bind(owner, sp)
    }

    fun applyPresetById(id: String) {
        viewModelScope.launch { g.presetManager.get(id)?.let { applyPreset(it) } }
    }

    private fun sceneEvNow(): Double? {
        val st = cameraState.value
        val obs = SceneObservation(0, sensor = st.readout, activeLens = st.activeLens)
        return SceneClassifier.sceneEv(obs)
    }

    // ---------------- Smart Director ----------------

    private suspend fun runDirector() {
        val st = cameraState.value
        val ml = lastMl
        val obs = SceneObservation(
            timestampMs = System.currentTimeMillis(),
            labels = ml?.labels.orEmpty(), objects = ml?.objects.orEmpty(), faces = ml?.faces.orEmpty(),
            stats = lastStats, sensor = st.readout, motion = motion.value, activeLens = st.activeLens, zoomRatio = st.zoomRatio,
        )
        val report = runCatching { director.analyze(obs, _ui.value.settings, _ui.value.locks) }.getOrNull() ?: return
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
        scheduleApply(); refreshLut()
    }

    // ---------------- Capture ----------------

    fun shutter() {
        val ui = _ui.value
        if (ui.busy && !ui.panoramaRunning) return
        if (ui.mode == CameraMode.PANORAMA) { panorama(); return }
        val lens = activeLens() ?: return
        _ui.update { it.copy(busy = true, progress = null) }
        viewModelScope.launch {
            val outcome = runCatching {
                g.pipeline.capture(ui.settings, lens, meta(ui, lens)) { p -> _ui.update { it.copy(progress = p) } }
            }
            outcome.onSuccess { o ->
                _ui.update { it.copy(busy = false, progress = null, message = o.message, lastPhotoId = o.photoIds.lastOrNull() ?: it.lastPhotoId) }
                o.photoIds.lastOrNull()?.let { loadThumb(it) }
            }.onFailure { e ->
                _ui.update { it.copy(busy = false, progress = null, message = "Capture failed: ${e.message}") }
            }
        }
    }

    private fun meta(ui: CameraUiState, lens: LensInfo): CaptureMeta {
        val r = cameraState.value.readout
        val iso = ui.settings.iso ?: r.iso
        val t = ui.settings.shutterNs ?: r.exposureNs
        val eq = (lens.equivalentFocalLength35mm * cameraState.value.zoomRatio).toInt()
        val scene = ui.report?.let { "${it.subject.value.label} · ${it.lighting.value.label}" } ?: ""
        val summary = listOfNotNull(iso?.let { "ISO $it" }, t?.let { ShutterFormat.format(it) }, "${eq}mm eq", ui.settings.look.code, scene.ifBlank { null }).joinToString(" · ")
        return CaptureMeta(ui.mode, ui.preset?.id, summary, appSettings.stripLocation, appSettings.keepOriginals, ui.settings.jpegQuality)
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
}
