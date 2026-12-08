package com.s25studio.engine.director

import com.s25studio.core.model.EnvironmentProfile
import com.s25studio.core.model.LightingProfile
import com.s25studio.core.model.SceneObservation
import com.s25studio.core.model.SubjectType
import com.s25studio.engine.color.ColorMath
import com.s25studio.engine.exposure.ExposureEngine

/** A classification with its confidence and the evidence behind it. */
data class Scored<T>(val value: T, val confidence: Float, val evidence: List<String>)

/**
 * Maps real on-device ML outputs (ML Kit image labels, object detector categories, face boxes) and
 * camera metadata onto photographic concepts. The ML models do the perception; this class is a
 * transparent, rule-based interpretation layer, and every result lists its evidence.
 */
object SceneClassifier {

    /** Keyword table for ML Kit base image-labeling vocabulary (and object detector coarse classes). */
    private val subjectKeywords: List<Pair<SubjectType, List<String>>> = listOf(
        SubjectType.BIRD to listOf("bird", "feather", "beak", "duck", "parrot", "owl", "eagle", "swan", "penguin", "pigeon", "goose", "flamingo"),
        SubjectType.PET to listOf("dog", "cat", "puppy", "kitten", "pet"),
        SubjectType.ANIMAL to listOf("animal", "horse", "cattle", "insect", "butterfly", "wildlife", "zoo", "reptile", "fish", "bear", "deer", "elephant", "monkey", "lion", "tiger"),
        SubjectType.FOOD to listOf("food", "cuisine", "dish", "meal", "dessert", "cake", "pizza", "bread", "fruit", "vegetable", "baked goods", "sushi", "burger", "noodle", "salad", "breakfast", "lunch", "dinner", "cookie", "chocolate"),
        SubjectType.DRINK to listOf("drink", "cocktail", "coffee", "tea", "wine", "beer", "juice", "cup", "glass"),
        SubjectType.PERSON to listOf("person", "selfie", "smile", "face", "skin", "hair", "beard", "eyelash", "portrait", "child", "baby"),
        SubjectType.GROUP to listOf("team", "crowd", "group", "family", "friends", "audience"),
        SubjectType.EVENT to listOf("wedding", "bride", "party", "celebration", "concert", "stage", "festival", "ceremony", "dance", "event"),
        SubjectType.SPORT to listOf("sport", "sports", "football", "soccer", "basketball", "tennis", "running", "cycling", "skateboard", "surfing", "athlete", "racing", "gym"),
        SubjectType.VEHICLE to listOf("car", "vehicle", "motorcycle", "bicycle", "bus", "train", "boat", "aircraft", "airplane", "truck"),
        SubjectType.BUILDING to listOf("building", "skyscraper", "architecture", "tower", "church", "temple", "bridge", "castle", "monument", "facade", "column"),
        SubjectType.INTERIOR to listOf("room", "interior", "furniture", "couch", "bed", "kitchen", "ceiling", "shelf", "lamp", "living room", "home good"),
        SubjectType.CITYSCAPE to listOf("city", "skyline", "downtown", "metropolis", "street light", "road"),
        SubjectType.STREET to listOf("street", "alley", "sidewalk", "market", "crosswalk"),
        SubjectType.LANDSCAPE to listOf("mountain", "landscape", "hill", "valley", "field", "desert", "canyon", "forest", "nature", "place", "cliff", "rock"),
        SubjectType.WATER to listOf("beach", "sea", "ocean", "lake", "river", "waterfall", "water", "coast", "wave"),
        SubjectType.SNOW to listOf("snow", "ice", "glacier", "ski", "winter"),
        SubjectType.SKY to listOf("sky", "cloud", "sunset", "sunrise", "dusk", "dawn"),
        SubjectType.NIGHT_SKY to listOf("star", "galaxy", "milky way", "moon", "astronomy", "night sky"),
        SubjectType.FIREWORKS to listOf("fireworks"),
        SubjectType.PLANT to listOf("flower", "plant", "petal", "garden", "tree", "leaf", "bonsai", "rose"),
        SubjectType.PRODUCT to listOf("product", "fashion good", "jewelry", "jewellery", "watch", "shoe", "bag", "bottle", "cosmetics", "gadget", "mobile phone", "computer", "toy"),
        SubjectType.TEXT_DOCUMENT to listOf("text", "paper", "document", "receipt", "book", "menu", "poster"),
    )

    private val outdoorWords = listOf("sky", "cloud", "tree", "mountain", "beach", "sea", "field", "grass", "street", "road", "building", "skyscraper", "sunset", "snow", "garden", "lake", "river", "forest", "park")
    private val indoorWords = listOf("room", "ceiling", "furniture", "couch", "bed", "kitchen", "shelf", "lamp", "table", "curtain", "restaurant", "interior", "window blind", "desk")

    fun subject(obs: SceneObservation): Scored<SubjectType> {
        val scores = HashMap<SubjectType, Float>()
        val evidence = HashMap<SubjectType, MutableList<String>>()
        fun add(t: SubjectType, s: Float, why: String) {
            scores[t] = (scores[t] ?: 0f) + s
            evidence.getOrPut(t) { mutableListOf() } += why
        }
        for (l in obs.labels) {
            val text = l.text.lowercase()
            for ((type, words) in subjectKeywords) {
                if (words.any { text == it || text.contains(it) }) add(type, l.confidence, "${l.source}: '${l.text}' ${(l.confidence * 100).toInt()}%")
            }
        }
        // Prominent detected objects weigh by area.
        for (o in obs.objects) for (l in o.labels) {
            val text = l.text.lowercase()
            for ((type, words) in subjectKeywords) if (words.any { text.contains(it) }) {
                add(type, l.confidence * (0.5f + o.area * 2f).coerceAtMost(1.5f), "${l.source}: object '${l.text}' covering ${(o.area * 100).toInt()}% of frame")
            }
        }
        // Faces are strong evidence for people; several faces -> group.
        if (obs.faces.isNotEmpty()) {
            val biggest = obs.faces.maxOf { it.area }
            val s = (0.6f + biggest * 6f).coerceAtMost(1.6f)
            if (obs.faces.size >= 3) add(SubjectType.GROUP, s, "Face detector: ${obs.faces.size} faces")
            else add(SubjectType.PERSON, s, "Face detector: ${obs.faces.size} face(s), largest ${(biggest * 100).toInt()}% of frame")
        }
        // Night sky: very dark, tripod-steady, upward-facing labels.
        val ev = sceneEv(obs)
        if (ev != null && ev < 0 && (obs.stats?.p95 ?: 1f) < 0.35f && scores.isEmpty()) add(SubjectType.NIGHT_SKY, 0.4f, "Camera metadata: very dark scene (EV100 %.1f)".format(ev))
        if (scores.isEmpty()) return Scored(SubjectType.GENERAL, 0.3f, listOf("No confident labels; using general settings"))
        val total = scores.values.sum()
        val best = scores.maxBy { it.value }
        val conf = (best.value / total.coerceAtLeast(1f)).coerceIn(0f, 1f) * (best.value.coerceAtMost(1f))
        return Scored(best.key, conf.coerceIn(0.05f, 0.99f), evidence[best.key].orEmpty().take(3))
    }

    fun sceneEv(obs: SceneObservation): Double? {
        obs.meteredEv100?.let { return it }
        val s = obs.sensor
        val iso = s.iso ?: return null
        val t = s.exposureNs ?: return null
        val n = s.apertureF ?: obs.activeLens?.apertures?.firstOrNull() ?: return null
        return ExposureEngine.sceneEv100FromReadout(n, t, iso)
    }

    fun environment(obs: SceneObservation): Scored<EnvironmentProfile> {
        var outdoor = 0f; var indoor = 0f
        val ev = mutableListOf<String>()
        for (l in obs.labels) {
            val t = l.text.lowercase()
            if (outdoorWords.any { t.contains(it) }) { outdoor += l.confidence; ev += "label '${l.text}'" }
            if (indoorWords.any { t.contains(it) }) { indoor += l.confidence; ev += "label '${l.text}'" }
        }
        sceneEv(obs)?.let { e ->
            if (e >= 12.0) { outdoor += 1.2f; ev += "brightness EV100 %.1f (daylight)".format(e) }
            else if (e in 4.0..9.0) { indoor += 0.4f; ev += "brightness EV100 %.1f (typical interior)".format(e) }
        }
        if (outdoor == 0f && indoor == 0f) return Scored(EnvironmentProfile.UNKNOWN, 0.2f, listOf("Insufficient evidence"))
        val isOut = outdoor >= indoor
        val conf = (maxOf(outdoor, indoor) / (outdoor + indoor)).coerceIn(0.5f, 0.95f)
        return Scored(if (isOut) EnvironmentProfile.OUTDOOR else EnvironmentProfile.INDOOR, conf, ev.take(3))
    }

    /**
     * Estimates correlated colour temperature from the camera's AWB channel gains. Gains are in
     * sensor space, so this is an approximation used only to classify warm/neutral/cool light.
     */
    fun cctFromAwbGains(rGain: Float, bGain: Float): Int {
        val ratio = bGain / rGain.coerceAtLeast(1e-3f)
        var best = 5500; var bestErr = Float.MAX_VALUE
        var k = 2000
        while (k <= 12000) {
            val g = ColorMath.whiteBalanceGains(k.toFloat())
            val err = kotlin.math.abs(kotlin.math.ln(g[2] / g[0]) - kotlin.math.ln(ratio))
            if (err < bestErr) { bestErr = err; best = k }
            k += 100
        }
        return best
    }

    fun lighting(obs: SceneObservation, env: EnvironmentProfile): Scored<LightingProfile> {
        val ev = sceneEv(obs)
        val st = obs.stats
        val cct = obs.sensor.awbCct
        val why = mutableListOf<String>()
        ev?.let { why += "EV100 %.1f".format(it) }
        cct?.let { why += "white balance ~${it}K" }
        // Backlight: bright surround with dark centre or clipped background behind faces.
        if (st != null) {
            val faceDark = obs.faces.isNotEmpty() && st.surroundToCenterRatio > 1.4f
            if ((st.surroundToCenterRatio > 1.8f && st.highlightClipFraction > 0.03f) || (faceDark && st.highlightClipFraction > 0.02f)) {
                why += "bright surround %.1fx centre, %.0f%% clipped".format(st.surroundToCenterRatio, st.highlightClipFraction * 100)
                return Scored(LightingProfile.BACKLIT, 0.75f, why)
            }
        }
        if (ev == null) return Scored(LightingProfile.MIXED, 0.2f, listOf("No exposure metadata from camera"))
        val outdoor = env == EnvironmentProfile.OUTDOOR
        val indoor = env == EnvironmentProfile.INDOOR
        val result = when {
            indoor && ev < 3.0 -> LightingProfile.LOW_LIGHT
            indoor && ev < 10.5 -> if (cct != null && cct < 3900) LightingProfile.INDOOR_WARM else LightingProfile.INDOOR_COOL
            ev < 2.5 -> LightingProfile.NIGHT
            ev < 6.0 && outdoor && (cct ?: 0) >= 6500 -> LightingProfile.BLUE_HOUR
            ev < 6.5 -> LightingProfile.LOW_LIGHT
            !outdoor && ev < 10.5 -> if (cct != null && cct < 3900) LightingProfile.INDOOR_WARM else LightingProfile.INDOOR_COOL
            outdoor && cct != null && cct < 4300 && ev < 13.0 -> LightingProfile.GOLDEN_HOUR
            ev >= 13.5 -> LightingProfile.BRIGHT_SUN
            cct != null && cct >= 6800 -> LightingProfile.SHADE
            st != null && (st.p95 - st.p05) < 0.45f -> LightingProfile.OVERCAST
            else -> if (ev >= 12.0) LightingProfile.BRIGHT_SUN else LightingProfile.OVERCAST
        }
        val conf = when (result) {
            LightingProfile.NIGHT, LightingProfile.BRIGHT_SUN -> 0.85f
            LightingProfile.LOW_LIGHT -> 0.75f
            else -> if (cct != null) 0.65f else 0.45f
        }
        return Scored(result, conf, why)
    }
}
