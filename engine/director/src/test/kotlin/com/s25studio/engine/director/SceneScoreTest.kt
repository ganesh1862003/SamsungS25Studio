package com.s25studio.engine.director

import com.s25studio.core.model.SceneObservation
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
        val light = File(System.getenv("S25_SCENE_MANIFEST")).readLines().drop(1).associate { l -> l.split(",").let { it[0] to it[4].toDouble() } }
        File(out!!).printWriter().use { w ->
            w.println("id,ev_shift,subject,confidence,evidence")
            for (f in File(dir!!).walk().filter { it.extension == "jsonl" }.sorted()) for (line in f.readLines()) {
                val o = json.parseToJsonElement(line).jsonObject
                val id = o.getValue("id").jsonPrimitive.content
                val obs = json.decodeFromJsonElement(SceneObservation.serializer(), o.getValue("obs"))
                // The photos carry no exposure data, so the light level was judged by eye; the shifts show how much that matters.
                for (shift in listOf(0.0, -2.0, 2.0)) {
                    val s = SceneClassifier.subject(obs.copy(meteredEv100 = light.getValue(id) + shift))
                    w.println("$id,$shift,${s.value},${"%.3f".format(s.confidence)},\"${s.evidence.joinToString(" | ").replace('"', '\'')}\"")
                }
            }
        }
    }
}
