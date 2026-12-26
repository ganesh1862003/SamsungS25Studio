package com.s25studio.camera

import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.media.Image
import android.media.ImageReader
import android.media.ImageWriter
import android.os.Bundle
import android.util.Log
import androidx.camera.core.ImageProxy
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.s25studio.camera.camera.AssistConfig
import com.s25studio.camera.camera.MlResult
import com.s25studio.camera.camera.SceneAnalyzer
import com.s25studio.camera.processing.SceneModels
import com.s25studio.core.model.FrameStats
import com.s25studio.core.model.SceneObservation
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Records what the app's own live scene analysis sees in each test photo, for tools/auto-scene-score.
 *
 * Every photo is played to the real [SceneAnalyzer] as YUV camera frames at the preview's size, so the
 * labels, objects, faces and frame statistics come from the models and settings the app ships. The
 * observations are written as JSON lines; the rules are scored on them separately (SceneScoreTest).
 * Skipped unless the instrumentation argument "sceneScoreDir" names a folder of JPEGs.
 */
@RunWith(AndroidJUnit4::class)
class SceneScoreRecorder {
    @Test fun recordWhatTheSceneModelsSee() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val dir = InstrumentationRegistry.getArguments().getString("sceneScoreDir")
        assumeTrue("no sceneScoreDir given", dir != null)
        val photos = File(dir!!).listFiles { f -> f.extension == "jpg" }.orEmpty().sortedBy { it.name }
        assertTrue("no photos in $dir", photos.isNotEmpty())

        val ctx = inst.targetContext
        // The ML Kit libraries sometimes crash the emulator's app. A second run then goes on after the photos
        // already recorded, and leaves out a photo that was being analysed in two crashes.
        val out = File(ctx.filesDir, "scene-score.jsonl"); val started = File(ctx.filesDir, "scene-score-started.txt")
        if (InstrumentationRegistry.getArguments().getString("sceneScoreResume") != "true") { out.delete(); started.delete() }
        val done = if (out.exists()) out.readLines().mapNotNull { Regex("^\\{\"id\":\"([^\"]+)\".*\\}$").find(it)?.groupValues?.get(1) }.toSet() else emptySet()
        val tries = if (started.exists()) started.readLines().groupingBy { it }.eachCount() else emptyMap()
        if (done.isNotEmpty()) out.appendText("\n") // in case the crash cut the last line short
        val results = LinkedBlockingQueue<MlResult>()
        val stats = AtomicReference<FrameStats>()
        val models = SceneModels(ctx)
        val analyzer = SceneAnalyzer(
            config = { AssistConfig(zebra = false, zebraThreshold = 0.95f, peaking = false, ml = true) },
            onStats = { s, _ -> stats.set(s) },
            onMl = { results.add(it) },
            needImageNet = { models.sceneBroken },
        )
        val failed = mutableListOf<String>()
        for ((n, photo) in photos.withIndex()) {
            val id = photo.nameWithoutExtension
            if (id in done) continue
            if ((tries[id] ?: 0) >= 2) { Log.w("SceneScore", "left out after two crashes: $id"); continue }
            started.appendText("$id\n")
            val bmp = BitmapFactory.decodeFile(photo.path)
            val w = bmp.width; val h = bmp.height
            val px = IntArray(w * h).also { bmp.getPixels(it, 0, w, 0, 0, w, h) }
            val reader = ImageReader.newInstance(w, h, ImageFormat.YUV_420_888, 2)
            val writer = ImageWriter.newInstance(reader.surface, 2)
            var last: MlResult? = null
            // The object detector follows a video stream, so it needs a few frames of the same view.
            repeat(FRAMES) {
                results.clear()
                val img = writer.dequeueInputImage()
                fillYuv(img, px, w, h)
                writer.queueInputImage(img)
                analyzer.analyze(proxy(acquire(reader)))
                last = results.poll(30, TimeUnit.SECONDS)
                Thread.sleep(ML_GAP_MS)
            }
            writer.close(); reader.close()
            val ml = last
            if (ml == null) { failed += photo.name; continue }
            val regions = runBlocking { models.regions(bmp) }
            val vote = models.scene(bmp)?.let { com.s25studio.engine.director.SceneVoteAverager().add(it, 0L) }
            val obs = SceneObservation(timestampMs = 0L, labels = ml.labels, objects = ml.objects, faces = ml.faces, stats = stats.get(), regions = regions, sceneModel = vote)
            out.appendText("{\"id\":\"$id\",\"obs\":${Json.encodeToString(obs)}}\n")
            bmp.recycle()
            if (n % 20 == 0) { Log.i("SceneScore", "$n of ${photos.size}"); inst.sendStatus(0, Bundle().apply { putString("sceneScore", "$n of ${photos.size}") }) }
        }
        analyzer.close()
        assertFalse("the scene model did not run", models.sceneBroken)
        assertEquals("photos without a model answer", emptyList<String>(), failed)
    }

    private fun acquire(reader: ImageReader): Image {
        repeat(200) { reader.acquireNextImage()?.let { return it }; Thread.sleep(5) }
        error("the frame never arrived")
    }

    /** CameraX's own wrapper around a camera frame; it isn't public, so it is made by reflection. */
    private fun proxy(image: Image): ImageProxy =
        Class.forName("androidx.camera.core.AndroidImageProxy").getDeclaredConstructor(Image::class.java)
            .apply { isAccessible = true }.newInstance(image) as ImageProxy

    /** Full-range BT.601, as Android cameras deliver YUV_420_888. */
    private fun fillYuv(img: Image, px: IntArray, w: Int, h: Int) {
        val (yp, up, vp) = img.planes
        for (y in 0 until h) for (x in 0 until w) {
            val p = px[y * w + x]; val r = p shr 16 and 255; val g = p shr 8 and 255; val b = p and 255
            yp.buffer.put(y * yp.rowStride + x * yp.pixelStride, (0.299f * r + 0.587f * g + 0.114f * b + 0.5f).toInt().coerceIn(0, 255).toByte())
        }
        for (y in 0 until h / 2) for (x in 0 until w / 2) {
            var r = 0; var g = 0; var b = 0
            for (d in 0..3) { val p = px[(2 * y + d / 2) * w + 2 * x + d % 2]; r += p shr 16 and 255; g += p shr 8 and 255; b += p and 255 }
            val i = y * up.rowStride + x * up.pixelStride; val j = y * vp.rowStride + x * vp.pixelStride
            up.buffer.put(i, ((-0.168736f * r - 0.331264f * g + 0.5f * b) / 4f + 128.5f).toInt().coerceIn(0, 255).toByte())
            vp.buffer.put(j, ((0.5f * r - 0.418688f * g - 0.081312f * b) / 4f + 128.5f).toInt().coerceIn(0, 255).toByte())
        }
    }

    private companion object {
        const val FRAMES = 5
        /** The analyzer runs its models at most every 400 ms. */
        const val ML_GAP_MS = 410L
    }
}
