package com.s25studio.engine.director

import com.s25studio.core.model.SceneAiHint
import com.s25studio.core.model.SceneObservation
import com.s25studio.core.model.SubjectType
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/**
 * Names the scene by weighing everything the on-device models saw with weights learned from labelled
 * photos (tools/auto-scene-score), instead of hand-set ones. It is one small table: a row per label or
 * measurement, a column per scene. The confidence is a probability over all scenes, so "0.5" means the
 * scene is as likely as all the others together. There is no starting preference for any scene, and faces and
 * people pixels can only speak for a person or a group.
 *
 * Exposure, light level and the picture's brightness are deliberately not used.
 */
internal object SceneWeights {
    private val classes = SceneWeightsTable.CLASSES.split(' ').map { SubjectType.valueOf(it) }
    private val rows: Map<String, FloatArray> = SceneWeightsTable.ROWS.trim().lines().associate { l ->
        val (name, w) = l.split('|')
        name to w.split(' ').map { it.toInt() / 10f }.toFloatArray()
    }

    private data class Feature(var value: Float, var why: String)

    /** Must stay the same as features() in learn.py. */
    private fun features(obs: SceneObservation): Map<String, Feature> {
        val out = LinkedHashMap<String, Feature>()
        fun top(name: String, v: Float, why: String) {
            val f = out[name]
            if (f == null) out[name] = Feature(v, why) else if (v > f.value) { f.value = v; f.why = why }
        }
        for (l in obs.labels) {
            val net = l.source.startsWith("EfficientNet")
            if (l.confidence < (if (net) 0.15f else 0.3f)) continue
            val source = if (net) "net" else "ml"
            val text = l.text.lowercase()
            val why = "${l.source}: '${l.text}' ${(l.confidence * 100).toInt()}%"
            top("$source:$text", l.confidence, why)
            for (t in SceneClassifier.typesNamedBy(text)) top("$source=$t", l.confidence, why)
        }
        if (obs.faces.isNotEmpty()) {
            val biggest = obs.faces.maxOf { it.area }
            val why = "Face detector: ${obs.faces.size} face(s), largest ${(biggest * 100).toInt()}% of frame"
            top("face", 1f, why)
            top("facesFew", if (obs.faces.size < 3) 1f else 0f, why)
            top("faces3", if (obs.faces.size >= 3) 1f else 0f, why)
            top("faceArea", (biggest * 5f).coerceAtMost(1f), why)
            val f = obs.faces.maxBy { it.area }
            if (f.area >= 0.015f && abs((f.left + f.right) / 2f - 0.5f) < 0.2f && abs((f.top + f.bottom) / 2f - 0.45f) < 0.25f)
                top("faceCentre", 1f, "Face detector: a face near the centre of the frame")
        }
        obs.regions?.let { r ->
            top("sky", r.sky, "Segmentation model: sky covers ${(r.sky * 100).toInt()}% of frame")
            if (r.sky >= 0.2f) top("skySeen", 1f, "Segmentation model: sky covers ${(r.sky * 100).toInt()}% of frame")
            top("water", r.water, "Segmentation model: water covers ${(r.water * 100).toInt()}% of frame")
            if (r.water >= 0.12f) top("waterSeen", 1f, "Segmentation model: water covers ${(r.water * 100).toInt()}% of frame")
            top("people", r.person, "Segmentation model: people cover ${(r.person * 100).toInt()}% of frame")
            if (r.person >= 0.08f) top("peopleSeen", 1f, "Segmentation model: people cover ${(r.person * 100).toInt()}% of frame")
        }
        return out
    }

    /**
     * The most likely scene, or null when the models saw nothing the table knows. [doubts] are the rules'
     * discounts (0..1) for scenes that real S25 photos showed to be misreads, such as a "vehicle" made of
     * wheel-like labels in a dim room; the web photos the weights come from don't contain those.
     * [rules] is the hand-written rules' answer, which counts as one more voice.
     */
    fun subject(obs: SceneObservation, rules: Scored<SubjectType>, doubts: Map<SubjectType, Float>): Scored<SubjectType>? {
        val seen = features(obs).filter { (name, f) -> name in rows && f.value > 0f }
        val vote = obs.sceneModel?.shares
        if (seen.isEmpty() && vote == null) return null
        val s = FloatArray(classes.size)
        for ((name, f) in seen) { val w = rows.getValue(name); for (i in s.indices) s[i] += w[i] * f.value }
        // The on-phone language model's answer, when there is a fresh one: strong evidence, still weighed.
        val hint = obs.aiHint?.takeIf { it.confidence >= 0.4f && it.subject != SubjectType.GENERAL }
        hint?.let { h -> classes.indexOf(h.subject).takeIf { it >= 0 }?.let { s[it] += HINT_WEIGHT * h.confidence } }
        if (rules.value != SubjectType.GENERAL) classes.indexOf(rules.value).takeIf { it >= 0 }?.let { s[it] += RULES_WEIGHT * rules.confidence }
        for ((t, k) in doubts) classes.indexOf(t).takeIf { it >= 0 }?.let { s[it] += DOUBT_WEIGHT * ln(k.coerceIn(0.01f, 1f)) }
        val p = if (vote == null) softmax(s) else withSceneModel(s, vote, hint)
        // Person and Group share their evidence, so together they compete with the other scenes; the face
        // count then says which of the two it is. One or two faces are never a "group".
        if (obs.faces.isNotEmpty()) {
            val person = classes.indexOf(SubjectType.PERSON); val group = classes.indexOf(SubjectType.GROUP)
            // Three or more people can be in view with only one or two faces found, so a scene model that is
            // sure of a group is believed.
            val sureGroup = (vote?.get(SubjectType.GROUP) ?: 0f) >= SURE_GROUP
            val name = if (!sureGroup && (obs.faces.size <= 2 || p[person] >= p[group])) person else group
            val both = p[person] + p[group]
            p[person] = 0f; p[group] = 0f; p[name] = both
        }
        val best = p.indices.maxBy { p[it] }
        // Evidence: what pushed this scene up most, compared with the average scene.
        val why = seen.map { (name, f) -> val w = rows.getValue(name); f.why to f.value * (w[best] - w.average().toFloat()) }
            .filter { it.second > 0f }.sortedByDescending { it.second }.map { it.first }.distinct()
        val hintWhy = listOfNotNull(vote?.let { modelWhy(classes[best], it) }, hint?.takeIf { it.subject == classes[best] }?.let { "On-phone AI (${it.model}): ${it.reason}" })
        return Scored(classes[best], p[best].coerceIn(0.05f, 0.99f), (hintWhy + why).take(3), calibrated = true)
    }

    private fun softmax(s: FloatArray): FloatArray {
        val top = s.max()
        val sum = s.sumOf { exp(it - top).toDouble() }.toFloat()
        return FloatArray(s.size) { exp(s[it] - top) / sum }
    }

    /** The scene model leads; the labels, faces and regions weighed above count as one more voice. */
    private fun withSceneModel(s: FloatArray, vote: Map<SubjectType, Float>, hint: SceneAiHint?): FloatArray {
        val p = softmax(s)
        return softmax(FloatArray(s.size) {
            MODEL_WEIGHT * ln((vote[classes[it]] ?: 0f) + 0.002f) + LABEL_WEIGHT * ln(p[it] + 0.002f) +
                (if (hint?.subject == classes[it]) (HINT_WEIGHT * (1f - LABEL_WEIGHT)) * hint.confidence else 0f)
        })
    }

    private fun modelWhy(t: SubjectType, vote: Map<SubjectType, Float>) = "Scene model: ${t.label.lowercase()} ${((vote[t] ?: 0f) * 100).toInt()}%"

    private const val MODEL_WEIGHT = 1f
    private const val LABEL_WEIGHT = 0.4f
    private const val SURE_GROUP = 0.6f
    private const val HINT_WEIGHT = 3f
    private const val DOUBT_WEIGHT = 3f
    private const val RULES_WEIGHT = 2f
}
