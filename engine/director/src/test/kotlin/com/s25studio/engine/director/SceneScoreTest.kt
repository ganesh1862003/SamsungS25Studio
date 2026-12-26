package com.s25studio.engine.director

import com.s25studio.core.model.CameraMode
import com.s25studio.core.model.CaptureSettings
import com.s25studio.core.model.ManualLocks
import com.s25studio.core.model.ModeCompatibility
import com.s25studio.core.model.SceneObservation
import com.s25studio.core.model.SceneModelVote
import com.s25studio.core.model.SensorReadout
import com.s25studio.core.model.SubjectType
import com.s25studio.core.model.TestDevices
import com.s25studio.engine.preset.PresetEngine
import com.s25studio.engine.preset.PresetLibrary
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Runs the scene rules on what the app's models saw in the Auto Scene test photos (recorded by
 * SceneScoreRecorder on the emulator) and writes each photo's scene to a CSV for tools/auto-scene-score.
 * Skipped unless S25_SCENE_OBS names the folder of recordings; S25_SCENE_OUT names the CSV.
 */
class SceneScoreTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test fun sceneForEachRecordedPhoto() {
        val dir = System.getenv("S25_SCENE_OBS"); val out = System.getenv("S25_SCENE_OUT")
        assumeTrue("no recordings given", dir != null && out != null)
        val photos = File(System.getenv("S25_SCENE_MANIFEST")).readLines().drop(1).associate { l -> l.split(",").let { it[0] to it } }
        // What the scene model said about each photo, when S25_SCENE_VOTES names its file (id, then one share per scene).
        val votes = System.getenv("S25_SCENE_VOTES")?.let { f ->
            val lines = File(f).readLines(); val scenes = lines[0].split(",").drop(1).map { SubjectType.valueOf(it) }
            lines.drop(1).associate { l -> l.split(",").let { c -> c[0] to SceneModelVote(scenes.zip(c.drop(1).map { it.toFloat() }).toMap()) } }
        }.orEmpty()
        val engine = PresetEngine(TestDevices.flagship, ModeCompatibility(TestDevices.flagship, true))
        File(out!!).printWriter().use { w ->
            w.println("id,ev_shift,subject,confidence,shown,overall,lighting,evidence")
            for (f in File(dir!!).walk().filter { it.extension == "jsonl" }.sorted()) for (line in f.readLines()) {
                val o = json.parseToJsonElement(line).jsonObject
                val id = o.getValue("id").jsonPrimitive.content
                val photo = photos[id] ?: continue
                val obs = json.decodeFromJsonElement(SceneObservation.serializer(), o.getValue("obs"))
                // The photos carry no exposure data, so the light level was judged by eye (the colour of the
                // light follows from it); the shifts show how much that matters.
                for (shift in listOf(0.0, -2.0, 2.0)) {
                    val seen = obs.copy(meteredEv100 = photo[4].toDouble() + shift, sensor = SensorReadout(awbCct = LIGHT_KELVIN.getValue(photo[3])), sceneModel = votes[id] ?: obs.sceneModel)
                    val s = SceneClassifier.subject(seen)
                    val r = SmartDirector({ PresetLibrary.all }, engine).analyze(seen, CaptureSettings(), ManualLocks(), CameraMode.AUTO_SCENE)
                    // Same test as the camera card: below this it says "Scene unclear" and suggests nothing.
                    val unclear = r.preset == null && r.overallConfidence < SmartDirector.MIN_SUGGEST_CONFIDENCE
                    w.println(listOf(id, shift, s.value, "%.3f".format(s.confidence), if (unclear) "UNCLEAR" else r.subject.value, "%.3f".format(r.overallConfidence), r.lighting.value,
                        "\"" + s.evidence.joinToString(" | ").replace('"', '\'') + "\"").joinToString(","))
                }
            }
        }
    }

    private companion object {
        /** Typical white balance for the manifest's light codes: sun, overcast, golden, indoor, dim, night, night sky. */
        val LIGHT_KELVIN = mapOf("S" to 5500, "O" to 6200, "G" to 4200, "I" to 4200, "D" to 3300, "N" to 3300, "K" to 5000)
    }
}
