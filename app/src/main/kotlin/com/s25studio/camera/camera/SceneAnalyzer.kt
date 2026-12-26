package com.s25studio.camera.camera

import android.graphics.Bitmap
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import com.s25studio.core.model.DetectedObject
import com.s25studio.core.model.FaceBox
import com.s25studio.core.model.FrameStats
import com.s25studio.core.model.SceneLabel
import com.s25studio.engine.imaging.FrameStatistics
import com.s25studio.engine.imaging.Overlays

data class MlResult(val labels: List<SceneLabel>, val objects: List<DetectedObject>, val faces: List<FaceBox>, val timestampMs: Long, val latencyMs: Long)

data class AssistConfig(val zebra: Boolean, val zebraThreshold: Float, val peaking: Boolean, val ml: Boolean)

/**
 * Scene Analyzer: runs on the camera analysis stream (YUV, ~640x480).
 *  - every frame: luma statistics (histogram, clipping, sharpness, noise, motion)
 *  - ~8 fps: zebra / focus-peaking overlay masks
 *  - ~5 fps: the app's own scene model, which names what the view is of (see [onFrameForScene])
 *  - ~2.5 fps: on-device ML Kit image labeling, object detection+tracking and face detection
 *    (bundled models; no network). Face detection returns geometry only; no recognition.
 */
class SceneAnalyzer(
    private val config: () -> AssistConfig,
    private val onStats: (FrameStats, Bitmap?) -> Unit,
    private val onMl: (MlResult) -> Unit,
    /** Called with an upright preview frame every few seconds, for the segmentation model. */
    private val onFrameForRegions: ((Bitmap) -> Unit)? = null,
    /** Runs the scene model on an upright preview frame. Called on this class's own thread, one frame at a time. */
    private val onFrameForScene: ((Bitmap) -> Unit)? = null,
    /** The ImageNet labeler is only a stand-in for the scene model: with both, the scores hardly change. */
    private val needImageNet: () -> Boolean = { true },
) : ImageAnalysis.Analyzer {
    private var lastRegions = 0L
    @Volatile var regionsBusy = false
    private val sceneThread = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "scene-model").apply { priority = Thread.NORM_PRIORITY - 1; isDaemon = true } }
    @Volatile private var sceneBusy = false
    private var lastScene = 0L
    private val stats = FrameStatistics(gridWidth = 160)
    private val labeler = ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(0.55f).build())
    /**
     * Stand-in for the scene model, for a phone that can't run it: EfficientNet-Lite2 (ImageNet, 1000 classes,
     * int8, bundled in the APK, Apache 2.0). It knows "laptop", "monitor", "desktop computer",
     * dog breeds, dishes and so on, which ML Kit's ~400-label base model does not. Runs locally
     * through ML Kit's custom-model labeler; no network.
     */
    private val imageNet by lazy { runCatching {
        val model = com.google.mlkit.common.model.LocalModel.Builder().setAssetFilePath("models/scene_imagenet_efficientnet_lite2_int8.tflite").build()
        ImageLabeling.getClient(com.google.mlkit.vision.label.custom.CustomImageLabelerOptions.Builder(model)
            .setConfidenceThreshold(0.15f).setMaxResultCount(5).build())
    }.getOrNull() }
    private val objects = ObjectDetection.getClient(
        ObjectDetectorOptions.Builder().setDetectorMode(ObjectDetectorOptions.STREAM_MODE).enableMultipleObjects().enableClassification().build())
    private val faces = FaceDetection.getClient(
        FaceDetectorOptions.Builder().setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL).setMinFaceSize(0.08f).build())
    /**
     * Second look when the fast detector finds no face. The fast mode misses noisy, dim or partly
     * cut-off faces (S25, 25 Dec: a face filling the top of a 10x frame at ISO 3193 was not found and
     * the scene came out "Interior"). Accurate mode is slower, so it runs only then.
     */
    private val facesAccurate = FaceDetection.getClient(
        FaceDetectorOptions.Builder().setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL).setMinFaceSize(0.08f).build())
    /** The last faces seen, held briefly so one missed frame doesn't drop the person from the scene. */
    private var heldFaces: List<FaceBox> = emptyList()
    private var heldFacesAt = 0L

    private var lastMl = 0L
    private var lastOverlay = 0L
    private var mlBusy = false
    private var yBuf = ByteArray(0)
    private var overlayPixels = IntArray(0)
    private var zebraPhase = 0

    @androidx.annotation.OptIn(ExperimentalGetImage::class)
    override fun analyze(image: ImageProxy) {
        val cfg = config()
        val now = System.currentTimeMillis()
        val w = image.width; val h = image.height
        val plane = image.planes[0]
        val rowStride = plane.rowStride
        val need = rowStride * h
        if (yBuf.size < need) yBuf = ByteArray(need)
        val buf = plane.buffer
        buf.rewind()
        buf.get(yBuf, 0, minOf(need, buf.remaining()))
        val rotation = image.imageInfo.rotationDegrees

        val fs = stats.analyzeLuma(yBuf, w, h, rowStride, plane.pixelStride, null, rotation)
        var overlay: Bitmap? = null
        if ((cfg.zebra || cfg.peaking) && now - lastOverlay > 120) {
            lastOverlay = now
            overlay = buildOverlay(w, h, rowStride, cfg, rotation)
        }
        onStats(fs, overlay)

        // Segmentation (sky/water/people) every ~3 s: heavier than the labelers, and regions change slowly.
        // The scene model is light enough for several frames a second.
        val wantRegions = cfg.ml && onFrameForRegions != null && !regionsBusy && now - lastRegions > 3000
        val wantScene = cfg.ml && onFrameForScene != null && !sceneBusy && now - lastScene >= SCENE_GAP_MS
        if (wantRegions || wantScene) runCatching {
            val bmp = image.toBitmap()
            val upright = if (rotation == 0) bmp else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height,
                android.graphics.Matrix().apply { postRotate(rotation.toFloat()) }, true)
            if (wantScene) {
                lastScene = now; sceneBusy = true
                runCatching { sceneThread.execute { try { onFrameForScene?.invoke(upright) } finally { sceneBusy = false } } }.onFailure { sceneBusy = false }
            }
            if (wantRegions) {
                lastRegions = now; regionsBusy = true
                onFrameForRegions?.invoke(upright)
            }
        }

        val media = image.image
        if (cfg.ml && !mlBusy && now - lastMl > 400 && media != null) {
            mlBusy = true; lastMl = now
            val input = InputImage.fromMediaImage(media, rotation)
            val rw = if (rotation % 180 == 0) w else h
            val rh = if (rotation % 180 == 0) h else w
            val t0 = System.currentTimeMillis()
            val tl: Task<List<com.google.mlkit.vision.label.ImageLabel>> = labeler.process(input)
            val to: Task<List<com.google.mlkit.vision.objects.DetectedObject>> = objects.process(input)
            val tf: Task<List<com.google.mlkit.vision.face.Face>> = faces.process(input)
            val tn: Task<List<com.google.mlkit.vision.label.ImageLabel>> = (if (needImageNet()) imageNet else null)?.process(input) ?: Tasks.forResult(emptyList())
            Tasks.whenAllComplete(tl, to, tf, tn).addOnCompleteListener {
                try {
                    val labels = (if (tl.isSuccessful) tl.result else emptyList()).map { SceneLabel(it.text, it.confidence, "ML Kit image labeling") } +
                        (if (tn.isSuccessful) tn.result else emptyList()).mapNotNull { l ->
                            // ImageNet classes are mapped to the classifier's vocabulary; the original name is kept for the record.
                            com.s25studio.engine.director.ImageNetVocabulary.canonical(l.index)?.let { SceneLabel(it, l.confidence, "EfficientNet: ${l.text}") }
                        }
                    val objs = (if (to.isSuccessful) to.result else emptyList()).map { o ->
                        val b = o.boundingBox
                        DetectedObject(
                            labels = o.labels.map { SceneLabel(it.text, it.confidence, "ML Kit object detection") },
                            left = b.left / rw.toFloat(), top = b.top / rh.toFloat(), right = b.right / rw.toFloat(), bottom = b.bottom / rh.toFloat(),
                            trackingId = o.trackingId,
                        )
                    }
                    fun boxes(list: List<com.google.mlkit.vision.face.Face>) = list.map { f ->
                        val b = f.boundingBox
                        val eyes = listOfNotNull(f.leftEyeOpenProbability, f.rightEyeOpenProbability).minOrNull()
                        FaceBox(b.left / rw.toFloat(), b.top / rh.toFloat(), b.right / rw.toFloat(), b.bottom / rh.toFloat(), f.smilingProbability, eyes)
                    }
                    fun finish(found: List<FaceBox>) {
                        val fcs = when {
                            found.isNotEmpty() -> found.also { heldFaces = it; heldFacesAt = now }
                            now - heldFacesAt <= FACE_HOLD_MS -> heldFaces
                            else -> emptyList()
                        }
                        onMl(MlResult(labels, objs, fcs, now, System.currentTimeMillis() - t0))
                    }
                    val fast = boxes(if (tf.isSuccessful) tf.result else emptyList())
                    if (fast.isNotEmpty()) { finish(fast); mlBusy = false; image.close() }
                    else facesAccurate.process(input).addOnCompleteListener { ta ->
                        try { finish(boxes(if (ta.isSuccessful) ta.result else emptyList())) }
                        finally { mlBusy = false; image.close() }
                    }
                } catch (e: Exception) {
                    mlBusy = false
                    image.close()
                }
            }
        } else {
            image.close()
        }
    }

    private fun buildOverlay(w: Int, h: Int, rowStride: Int, cfg: AssistConfig, rotation: Int): Bitmap {
        if (overlayPixels.size != w * h) overlayPixels = IntArray(w * h)
        overlayPixels.fill(0)
        if (cfg.peaking) {
            val m = Overlays.focusPeaking(yBuf, w, h, rowStride, 0.5f)
            for (i in m.indices) if (m[i].toInt() == 1) overlayPixels[i] = 0xFF3DFF7A.toInt()
        }
        if (cfg.zebra) {
            zebraPhase = (zebraPhase + 1) % 8
            val z = Overlays.zebra(yBuf, w, h, rowStride, cfg.zebraThreshold, zebraPhase)
            for (i in z.indices) if (z[i].toInt() == 1) overlayPixels[i] = 0xCCFF3B30.toInt()
        }
        val bmp = Bitmap.createBitmap(overlayPixels, w, h, Bitmap.Config.ARGB_8888)
        if (rotation == 0) return bmp
        val m = android.graphics.Matrix().apply { postRotate(rotation.toFloat()) }
        return Bitmap.createBitmap(bmp, 0, 0, w, h, m, false)
    }

    fun close() {
        labeler.close(); objects.close(); faces.close(); facesAccurate.close(); sceneThread.shutdown()
    }

    private companion object {
        const val FACE_HOLD_MS = 1500L
        const val SCENE_GAP_MS = 200L
    }
}
