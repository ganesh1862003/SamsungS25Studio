package com.s25studio.camera

import android.app.Application
import android.content.Context
import com.s25studio.camera.camera.CameraController
import com.s25studio.camera.camera.CapabilityProbe
import com.s25studio.camera.camera.MotionSensor
import com.s25studio.camera.data.AppDatabase
import com.s25studio.camera.data.LookStore
import com.s25studio.camera.data.MediaRepository
import com.s25studio.camera.data.RoomPresetStore
import com.s25studio.camera.data.SettingsRepository
import com.s25studio.camera.processing.CapturePipeline
import com.s25studio.camera.processing.Exporter
import com.s25studio.camera.processing.NanoPhotoAi
import com.s25studio.camera.processing.PhotoAi
import com.s25studio.camera.processing.SceneModels
import com.s25studio.core.model.DeviceCapabilities
import com.s25studio.core.model.ModeCompatibility
import com.s25studio.engine.preset.PresetEngine
import com.s25studio.engine.preset.PresetManager

/** Manual dependency graph (small app; no DI framework needed). */
class AppGraph(val context: Context) {
    val db: AppDatabase by lazy { AppDatabase.build(context) }
    val settings: SettingsRepository by lazy { SettingsRepository(context) }
    val media: MediaRepository by lazy { MediaRepository(context) }
    val presetManager: PresetManager by lazy { PresetManager(RoomPresetStore(db.presets())) }
    val device: DeviceCapabilities by lazy { CapabilityProbe(context).probe() }
    val motion: MotionSensor by lazy { MotionSensor(context) }
    val compatibility: ModeCompatibility by lazy { ModeCompatibility(device, motion.hasGyroscope) }
    val presetEngine: PresetEngine by lazy { PresetEngine(device, compatibility) }
    val camera: CameraController by lazy { CameraController(context) { device } }
    val pipeline: CapturePipeline by lazy { CapturePipeline(camera, media, db.photos(), motion, people, sceneModels) }
    val exporter: Exporter by lazy { Exporter(context, media) }
    val looks: LookStore by lazy { LookStore(context) }
    val sceneModels: SceneModels by lazy { SceneModels(context) }
    val people: com.s25studio.camera.processing.PeopleFinder by lazy { com.s25studio.camera.processing.PeopleFinder(sceneModels) }
    val photoAi: PhotoAi by lazy { NanoPhotoAi() }
}

class S25App : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
        // Crash recovery: clear half-written temporary work files from a previous session.
        runCatching { graph.media.tempDir().listFiles()?.forEach { it.delete() } }
    }
}

val Context.graph: AppGraph get() = (applicationContext as S25App).graph
