package com.s25studio.camera.processing

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.s25studio.engine.imaging.FloatPlane
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.exp

/**
 * The two bundled on-device models used by the editor (see assets/models/NOTICE.txt):
 * - Depth Anything V2 Small: relative depth, returned as 0 (far) .. 1 (near).
 * - SegFormer-B2 sky/water/person: returned as the probability of sky.
 * Both run on the phone's CPU with ONNX Runtime; no image leaves the device.
 */
class SceneModels(private val context: Context) {
    private val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }
    private val lock = Mutex()
    private var depthSession: OrtSession? = null
    private var skySession: OrtSession? = null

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

    /** Frees the models' memory (about 100 MB each while loaded). */
    suspend fun release() = lock.withLock {
        depthSession?.close(); depthSession = null
        skySession?.close(); skySession = null
    }

    private suspend fun <T> run(name: String, block: () -> T?): T? = withContext(Dispatchers.Default) {
        lock.withLock {
            val t0 = System.nanoTime()
            val r = runCatching(block).onFailure { Log.w(TAG, "$name model failed", it) }.getOrNull()
            Log.i(TAG, "$name model ${(System.nanoTime() - t0) / 1_000_000} ms")
            r
        }
    }

    private fun open(asset: String): OrtSession {
        // Copy once to app storage so ONNX Runtime reads the file directly instead of a 50 MB heap array.
        val f = File(context.noBackupFilesDir, "models/$asset")
        if (!f.exists() || f.length() == 0L) {
            f.parentFile?.mkdirs()
            val tmp = File(f.path + ".tmp")
            context.assets.open("models/$asset").use { i -> tmp.outputStream().use { i.copyTo(it, 1 shl 16) } }
            tmp.renameTo(f)
        }
        val opts = OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(2, 6))
        }
        return env.createSession(f.path, opts)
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
        private const val DEPTH_SIZE = 518
        private const val SKY_SIZE = 384
    }
}
