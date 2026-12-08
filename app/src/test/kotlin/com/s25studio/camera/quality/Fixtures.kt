package com.s25studio.camera.quality

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import com.s25studio.camera.data.PhotoEntity
import com.s25studio.core.model.CaptureSettings
import com.s25studio.core.model.FaceBox
import com.s25studio.core.model.FrameStats
import com.s25studio.core.model.ManualLocks
import com.s25studio.core.model.ModeCompatibility
import com.s25studio.core.model.SceneLabel
import com.s25studio.core.model.SceneObservation
import com.s25studio.core.model.SensorReadout
import com.s25studio.core.model.TestDevices
import com.s25studio.engine.director.DirectorReport
import com.s25studio.engine.director.SmartDirector
import com.s25studio.engine.imaging.EditRecipe
import com.s25studio.engine.preset.PresetEngine
import com.s25studio.engine.preset.PresetLibrary
import java.io.File

/** Realistic data for the UI quality suite (no camera needed). */
object Fixtures {
    val device = TestDevices.flagship

    fun stats(mean: Float = 0.45f, hi: Float = 0f) = FrameStats(
        meanLuma = mean, histogram = List(64) { i -> (1f + kotlin.math.sin(i / 6f)) / 64 }, highlightClipFraction = hi, shadowClipFraction = 0f,
        p05 = 0.05f, p50 = mean, p95 = 0.9f, sharpness = 0.4f, noiseSigma = 0.005f, meanR = mean, meanG = mean, meanB = mean,
        surroundToCenterRatio = 2.4f, topToBottomRatio = 1f, frameDifference = 0f,
    )

    /** A backlit portrait: produces warnings, recommendations and composition tips. */
    fun directorReport(): DirectorReport {
        val d = SmartDirector({ PresetLibrary.all }, PresetEngine(device, ModeCompatibility(device, true)), stabilityFrames = 3)
        val sunny = SensorReadout(iso = 50, exposureNs = 250_000L, apertureF = 1.8f, awbCct = 5600)
        var r: DirectorReport? = null
        repeat(4) {
            r = d.analyze(SceneObservation(it * 100L, listOf(SceneLabel("Person", 0.8f, "ML Kit labeling"), SceneLabel("Sky", 0.7f, "ML Kit labeling")),
                emptyList(), listOf(FaceBox(0.4f, 0.3f, 0.6f, 0.55f)), stats(hi = 0.12f), sunny, null, TestDevices.flagshipWide),
                CaptureSettings(), ManualLocks())
        }
        return r!!
    }

    /** Writes a small gradient JPEG and returns a library row pointing at it. */
    fun photo(dir: File, n: Int, favourite: Boolean = false, raw: Boolean = false): PhotoEntity {
        val f = File(dir, "fixture_$n.jpg")
        val bmp = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
        val colors = listOf(0xFF1E88E5.toInt() to 0xFFFFB300.toInt(), 0xFF43A047.toInt() to 0xFF5E35B1.toInt(), 0xFFE53935.toInt() to 0xFF00ACC1.toInt())
        val (a, b) = colors[n % colors.size]
        Canvas(bmp).drawRect(0f, 0f, 400f, 300f, Paint().apply { shader = LinearGradient(0f, 0f, 400f, 300f, a, b, Shader.TileMode.CLAMP) })
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return PhotoEntity(displayUri = android.net.Uri.fromFile(f).toString(), originalPath = f.absolutePath, rawUri = if (raw) "content://fixture/raw$n" else null,
            createdAt = 1_765_000_000_000L + n * 60_000L, width = 400, height = 300, mode = "AUTO_SCENE", look = "NAT",
            recipeJson = EditRecipe.NONE.toJson(), summary = "ISO 100 · 1/120 s · Wide · Landscape", favourite = favourite)
    }
}
