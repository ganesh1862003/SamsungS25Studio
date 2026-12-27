package com.s25studio.camera.processing

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.s25studio.engine.director.SceneModelInput
import com.s25studio.engine.imaging.FloatPlane
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.exp

/**
 * The bundled on-device models. For finished photos (see assets/models/NOTICE.txt):
 * - Depth Anything V2 Small: relative depth, returned as 0 (far) .. 1 (near).
 * - SegFormer-B2 sky/water/person: returned as the probability of sky.
 * - MODNet: cuts people out of a photo, with hair, for portrait blur and person masks.
 * And one for the live camera: the app's own scene model, which names what the view is of.
 * All run on the phone's CPU with ONNX Runtime; no image leaves the device.
 */
class SceneModels(private val context: Context) {
    private val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }
    private val lock = Mutex()
    private var depthSession: OrtSession? = null
    private var skySession: OrtSession? = null
    private var personSession: OrtSession? = null

    /** Depth map at 518x518 (stretched to the photo's aspect when sampled), or null if the model fails. */
    suspend fun depth(bmp: Bitmap): FloatPlane? = run("depth") {
        val s = depthSession ?: open(DEPTH_ASSET).also { depthSession = it }
        val n = DEPTH_SIZE
        val input = chw(bmp, n, n, normalise = false)
        OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, 3, n.toLong(), n.toLong())).use { t ->
            s.run(mapOf("image" to t)).use { r ->
                val out = (r[0] as OnnxTensor).floatBuffer
                val d = FloatArray(n * n); out.get(d)
                // Relative depth: robust min/max (1st and 99th percentile) so a few outliers don't flatten it.
                val sorted = d.copyOf().also { it.sort() }
                val lo = sorted[(d.size * 0.01f).toInt()]; val hi = sorted[(d.size * 0.99f).toInt()]
                val span = (hi - lo).takeIf { it > 1e-6f } ?: return@use null
                for (i in d.indices) d[i] = ((d[i] - lo) / span).coerceIn(0f, 1f)
                FloatPlane(n, n, d)
            }
        }
    }

    /**
     * How much of each pixel belongs to a person (0..1, soft at hair), or null if the model fails. It
     * always picks out something, so ask only when a person was found (see [PeopleFinder]).
     */
    suspend fun person(bmp: Bitmap): FloatPlane? = run("person") {
        val s = personSession ?: open(PERSON_ASSET).also { personSession = it }
        // Short side 512 and both sides a multiple of 32, as the model was trained; very long photos are capped.
        val k = PERSON_SIZE.toFloat() / minOf(bmp.width, bmp.height)
        fun side(v: Int) = (Math.round(v * k / 32f) * 32).coerceIn(32, 1024)
        val w = side(bmp.width); val h = side(bmp.height)
        val input = chw(bmp, w, h, normalise = false)
        for (i in input.indices) input[i] = input[i] * 2f - 1f
        OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, 3, h.toLong(), w.toLong())).use { t ->
            s.run(mapOf("input" to t)).use { r ->
                val a = FloatArray(w * h); (r[0] as OnnxTensor).floatBuffer.get(a)
                for (i in a.indices) a[i] = a[i].coerceIn(0f, 1f)
                FloatPlane(w, h, a)
            }
        }
    }

    /** Sky probability at 384x384, or null if the model fails or finds no sky. */
    suspend fun sky(bmp: Bitmap): FloatPlane? = run("sky") {
        val s = skySession ?: open(SKY_ASSET).also { skySession = it }
        val n = SKY_SIZE
        val input = chw(bmp, n, n, normalise = true)
        OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, 3, n.toLong(), n.toLong())).use { t ->
            s.run(mapOf("input" to t)).use { r ->
                val out = (r[0] as OnnxTensor).floatBuffer
                val logits = FloatArray(4 * n * n); out.get(logits)
                val plane = n * n
                val p = FloatArray(plane) { i ->
                    val l0 = logits[i]; val l1 = logits[plane + i]; val l2 = logits[2 * plane + i]; val l3 = logits[3 * plane + i]
                    val m = maxOf(maxOf(l0, l1), maxOf(l2, l3))
                    val e0 = exp(l0 - m); val e1 = exp(l1 - m); val e2 = exp(l2 - m); val e3 = exp(l3 - m)
                    e1 / (e0 + e1 + e2 + e3)
                }
                val skyShare = p.count { it > 0.5f }.toFloat() / plane
                if (skyShare < 0.005f) null else FloatPlane(n, n, p)
            }
        }
    }

    /**
     * Live scene regions: share of the frame that is sky, water and people, from the same sky
     * model at a smaller input ([size] px) so it can run every few seconds on the preview.
     */
    suspend fun regions(bmp: Bitmap, size: Int = 256): com.s25studio.core.model.SceneRegions? = run("regions") {
        val s = skySession ?: open(SKY_ASSET).also { skySession = it }
        val input = chw(bmp, size, size, normalise = true)
        OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, 3, size.toLong(), size.toLong())).use { t ->
            s.run(mapOf("input" to t)).use { r ->
                val out = (r[0] as OnnxTensor).floatBuffer
                val plane = size * size
                val logits = FloatArray(4 * plane); out.get(logits)
                val counts = IntArray(4)
                for (i in 0 until plane) {
                    var best = 0; var bv = logits[i]
                    for (c in 1..3) { val v = logits[c * plane + i]; if (v > bv) { bv = v; best = c } }
                    counts[best]++
                }
                com.s25studio.core.model.SceneRegions(counts[1] / plane.toFloat(), counts[2] / plane.toFloat(), counts[3] / plane.toFloat(), System.currentTimeMillis())
            }
        }
    }

    // The live scene model has its own lock, so it never waits for the much slower sky or depth model.
    private val sceneLock = Any()
    private var sceneSession: OrtSession? = null
    /** True once the scene model failed to load or run; the labels then name the scene as before. */
    @Volatile var sceneBroken = false; private set

    /**
     * The app's own scene model on an upright preview frame: how likely each scene of
     * [com.s25studio.engine.director.SceneVoteAverager.scenes] is, or null when the model can't run.
     * Call it from a background thread.
     */
    fun scene(bmp: Bitmap): FloatArray? {
        if (sceneBroken) return null
        return synchronized(sceneLock) {
            runCatching {
                // Two threads: fast enough several times a second, and the camera keeps the other cores.
                val s = sceneSession ?: open(SCENE_ASSET, maxThreads = 2, reportEngine = false).also { sceneSession = it }
                val t0 = System.nanoTime()
                val w = bmp.width; val h = bmp.height
                val px = IntArray(w * h).also { bmp.getPixels(it, 0, w, 0, 0, w, h) }
                val n = SceneModelInput.SIZE
                OnnxTensor.createTensor(env, FloatBuffer.wrap(SceneModelInput.planarRgb(px, w, h)), longArrayOf(1, 3, n.toLong(), n.toLong())).use { t ->
                    s.run(mapOf("image" to t)).use { r ->
                        val out = (r[0] as OnnxTensor).floatBuffer
                        FloatArray(out.remaining()).also { out.get(it) }
                    }
                }.also { lastMs["scene"] = (System.nanoTime() - t0) / 1_000_000 }
            }.onFailure { Log.w(TAG, "scene model failed; the labels decide alone", it); sceneBroken = true }.getOrNull()
        }
    }

    /** Which engine runs the models on this phone, and the last run times (for the self-test). */
    @Volatile var engine: String = "not loaded"; private set
    val lastMs = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Frees the models' memory (about 100 MB each while loaded). */
    suspend fun release() = lock.withLock {
        depthSession?.close(); depthSession = null
        skySession?.close(); skySession = null
        personSession?.close(); personSession = null
        synchronized(sceneLock) { sceneSession?.close(); sceneSession = null }
    }

    private suspend fun <T> run(name: String, block: () -> T?): T? = withContext(Dispatchers.Default) {
        lock.withLock {
            val t0 = System.nanoTime()
            val r = runCatching(block).onFailure { Log.w(TAG, "$name model failed", it) }.getOrNull()
            val ms = (System.nanoTime() - t0) / 1_000_000
            lastMs[name] = ms
            Log.i(TAG, "$name model $ms ms on $engine")
            r
        }
    }

    private fun open(asset: String, maxThreads: Int = 6, reportEngine: Boolean = true): OrtSession {
        // Copy once to app storage so ONNX Runtime reads the file directly instead of a 50 MB heap array.
        val f = File(context.noBackupFilesDir, "models/$asset")
        if (!f.exists() || f.length() == 0L) {
            f.parentFile?.mkdirs()
            val tmp = File(f.path + ".tmp")
            OLD_ASSETS.forEach { File(context.noBackupFilesDir, "models/$it").delete() }
            context.assets.open("models/$asset").use { i -> tmp.outputStream().use { i.copyTo(it, 1 shl 16) } }
            tmp.renameTo(f)
        }
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, maxThreads)
        fun base() = OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setIntraOpNumThreads(threads)
        }
        // XNNPACK: ONNX Runtime's optimised engine for the phone's ARM cores (NEON/fp16 kernels).
        // The S25's Hexagon NPU would need Qualcomm's QNN build of ONNX Runtime and models prepared
        // for it; that is not used yet, so the models run on the CPU cores.
        runCatching {
            val o = base().apply { addXnnpack(mapOf("intra_op_num_threads" to threads.toString())); setIntraOpNumThreads(1) }
            return env.createSession(f.path, o).also { if (reportEngine) engine = "XNNPACK, $threads CPU threads" }
        }.onFailure { Log.w(TAG, "XNNPACK unavailable, using the default CPU engine", it) }
        return env.createSession(f.path, base()).also { if (reportEngine) engine = "CPU, $threads threads" }
    }

    /** Resizes to [w]x[h] and returns planar RGB floats (0..1, or ImageNet-normalised). */
    private fun chw(bmp: Bitmap, w: Int, h: Int, normalise: Boolean): FloatArray {
        val small = Bitmap.createScaledBitmap(bmp, w, h, true)
        val px = IntArray(w * h); small.getPixels(px, 0, w, 0, 0, w, h)
        if (small !== bmp) small.recycle()
        val plane = w * h; val out = FloatArray(3 * plane)
        for (i in 0 until plane) {
            val p = px[i]
            var r = ((p shr 16) and 0xFF) / 255f; var g = ((p shr 8) and 0xFF) / 255f; var b = (p and 0xFF) / 255f
            if (normalise) { r = (r - 0.485f) / 0.229f; g = (g - 0.456f) / 0.224f; b = (b - 0.406f) / 0.225f }
            out[i] = r; out[plane + i] = g; out[2 * plane + i] = b
        }
        return out
    }

    companion object {
        private const val TAG = "SceneModels"
        const val DEPTH_ASSET = "depth_anything_v2_small_fp16.onnx"
        const val SKY_ASSET = "sky_segformer_b2_fp16.onnx"
        const val PERSON_ASSET = "person_modnet_fp16.onnx"
        private const val PERSON_SIZE = 512
        /** Bump the number whenever the file changes: the copy in app storage is found by name. */
        const val SCENE_ASSET = "scene_v2.onnx"
        /** Earlier scene models, whose unpacked copies an updated app removes from the phone. */
        val OLD_ASSETS = listOf("scene_v1.onnx")
        private const val DEPTH_SIZE = 518
        private const val SKY_SIZE = 384
    }
}
