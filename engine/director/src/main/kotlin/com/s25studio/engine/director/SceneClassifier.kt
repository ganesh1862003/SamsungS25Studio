package com.s25studio.engine.director

import com.s25studio.core.model.EnvironmentProfile
import com.s25studio.core.model.LightingProfile
import com.s25studio.core.model.SceneLabel
import com.s25studio.core.model.SceneObservation
import com.s25studio.core.model.SubjectType
import com.s25studio.engine.color.ColorMath
import com.s25studio.engine.exposure.ExposureEngine

/**
 * A classification with its confidence and the evidence behind it. [calibrated] marks a confidence that
 * is a learned probability ([SceneWeights]) rather than a rule's score.
 */
data class Scored<T>(val value: T, val confidence: Float, val evidence: List<String>, val calibrated: Boolean = false)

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
        SubjectType.FOOD to listOf("food", "cuisine", "dish", "meal", "dessert", "cake", "pizza", "bread", "fruit", "vegetable", "baked goods", "sushi", "burger", "noodle", "salad", "breakfast", "lunch", "dinner", "cookie", "chocolate",
            "tableware", "plate", "bowl", "cutlery", "saucer", "snack", "biscuit", "baking", "fast food", "dishware", "kitchenware", "recipe", "produce"),
        SubjectType.DRINK to listOf("drink", "cocktail", "coffee", "tea", "wine", "beer", "juice", "cup", "glass", "mug", "drinkware", "teacup", "coffee cup"),
        SubjectType.PERSON to listOf("person", "selfie", "smile", "face", "skin", "hair", "beard", "eyelash", "portrait", "child", "baby",
            "jeans", "denim", "clothing", "shirt", "t-shirt", "sleeve", "jacket", "trousers", "pants", "standing", "arm", "leg", "hand", "gesture", "human", "eating", "drinking"),
        SubjectType.GROUP to listOf("team", "crowd", "group", "family", "friends", "audience"),
        SubjectType.EVENT to listOf("wedding", "bride", "party", "celebration", "concert", "stage", "festival", "ceremony", "dance", "event"),
        SubjectType.SPORT to listOf("sport", "sports", "football", "soccer", "basketball", "tennis", "running", "cycling", "skateboard", "surfing", "athlete", "racing", "gym"),
        SubjectType.VEHICLE to listOf("car", "vehicle", "motorcycle", "bicycle", "bus", "train", "boat", "aircraft", "airplane", "truck"),
        SubjectType.BUILDING to listOf("building", "skyscraper", "architecture", "tower", "church", "temple", "bridge", "castle", "monument", "facade", "column"),
        SubjectType.INTERIOR to listOf("room", "interior", "furniture", "couch", "bed", "kitchen", "ceiling", "shelf", "lamp", "living room", "home good",
            "desk", "chair", "cabinetry", "drawer", "whiteboard", "blackboard", "curtain", "countertop", "cushion", "pillow", "lampshade", "loveseat", "armrest", "office"),
        SubjectType.CITYSCAPE to listOf("city", "skyline", "downtown", "metropolis", "street light", "road"),
        SubjectType.STREET to listOf("street", "alley", "sidewalk", "market", "crosswalk"),
        SubjectType.LANDSCAPE to listOf("mountain", "landscape", "hill", "valley", "field", "desert", "canyon", "forest", "nature", "place", "cliff", "rock"),
        SubjectType.WATER to listOf("beach", "sea", "ocean", "lake", "river", "waterfall", "water", "coast", "wave"),
        SubjectType.SNOW to listOf("snow", "ice", "glacier", "ski", "winter"),
        SubjectType.SKY to listOf("sky", "cloud", "sunset", "sunrise", "dusk", "dawn"),
        SubjectType.NIGHT_SKY to listOf("star", "galaxy", "milky way", "moon", "astronomy", "night sky"),
        SubjectType.FIREWORKS to listOf("fireworks"),
        SubjectType.PLANT to listOf("flower", "plant", "petal", "garden", "tree", "leaf", "bonsai", "rose"),
        SubjectType.PRODUCT to listOf("product", "fashion good", "jewelry", "jewellery", "watch", "shoe", "bag", "bottle", "cosmetics", "gadget", "mobile phone", "computer", "television", "subwoofer", "laptop", "monitor", "toy"),
        SubjectType.TEXT_DOCUMENT to listOf("text", "paper", "document", "receipt", "book", "menu", "poster"),
    )

    /** Labels that mean the frame shows a picture of something (poster, painting, screen), not the thing itself. */
    private val artworkWords = listOf("poster", "painting", "art", "visual arts", "modern art", "picture frame", "illustration", "drawing",
        "cartoon", "comics", "mural", "sculpture", "statue", "museum", "graphic design", "advertising", "billboard", "television", "screen", "monitor")

    /** Labels for a screen showing a picture. */
    private val screenWords = listOf("cinema", "movie theater", "home theater", "projection screen", "projector", "screen", "television", "monitor", "display device", "led display")

    /** Labels that place the camera inside a room (from ML Kit's base vocabulary). */
    private val indoorObjectWords = listOf("desk", "computer", "television", "chair", "couch", "shelf", "cabinetry", "drawer",
        "whiteboard", "blackboard", "curtain", "countertop", "cushion", "pillow", "lampshade", "loveseat", "bunk bed", "room", "presentation", "furniture", "kitchen")

    private val outdoorWords = listOf("sky", "cloud", "tree", "mountain", "beach", "sea", "field", "grass", "street", "road", "building", "skyscraper", "sunset", "snow", "garden", "lake", "river", "forest", "park")
    private val indoorWords = listOf("computer", "chair", "cabinetry", "whiteboard", "television", "room", "ceiling", "furniture", "couch", "bed", "kitchen", "shelf", "lamp", "table", "curtain", "restaurant", "interior", "window blind", "desk")

    /** Whole-word match, so "ice cream" is not snow and "fireplace" is not a landscape "place". */
    private fun matches(text: String, word: String): Boolean {
        if (text == word) return true
        val words = text.split(' ', '-', '/', ',').filter { it.isNotEmpty() }
        val parts = word.split(' ')
        if (parts.size == 1) return words.any { it == word || it == word + "s" || it == word + "es" }
        return words.windowed(parts.size).any { it == parts }
    }

    /** Background-type subjects lose to a foreground subject in the same frame. */
    private val backgroundTypes = setOf(SubjectType.SNOW, SubjectType.SKY, SubjectType.LANDSCAPE, SubjectType.WATER, SubjectType.INTERIOR, SubjectType.CITYSCAPE)
    private val outdoorOnly = setOf(SubjectType.SNOW, SubjectType.SKY, SubjectType.LANDSCAPE, SubjectType.WATER, SubjectType.CITYSCAPE)

    /** The scenes whose keywords appear in a label. */
    internal fun typesNamedBy(text: String): List<SubjectType> = subjectKeywords.filter { (_, words) -> words.any { matches(text, it) } }.map { it.first }

    /**
     * What the photo is of. Special cases the photos taught us stay as rules (a frame too dark to read, a
     * bright picture in a dark room, the night sky); everything else is weighed by [SceneWeights].
     */
    fun subject(obs: SceneObservation): Scored<SubjectType> {
        val doubts = HashMap<SubjectType, Float>()
        val rules = subjectByRules(obs, doubts)
        if (rules.value == SubjectType.SCREEN || rules.value == SubjectType.NIGHT_SKY) return rules
        val p95 = obs.stats?.p95
        if (p95 != null && p95 < 0.15f && obs.faces.isEmpty()) return rules
        // Sure rules are right about these two at least as often as the weights are (95% or more of the learning photos).
        if (obs.sceneModel == null && (rules.value == SubjectType.VEHICLE || rules.value == SubjectType.PLANT) && rules.confidence >= SURE_RULES) return rules
        // Hardly any scene stands out: the weights have not learned anything like it, so the rules decide.
        return SceneWeights.subject(obs, rules, doubts)?.takeIf { obs.sceneModel != null || it.confidence >= UNFAMILIAR } ?: rules
    }

    /**
     * The hand-written rules: the special cases, and the fallback when the learned weights know nothing in
     * view. [doubts] collects how far each scene was discounted as a likely misread.
     */
    internal fun subjectByRules(obs: SceneObservation, doubts: MutableMap<SubjectType, Float> = HashMap()): Scored<SubjectType> {
        fun doubt(t: SubjectType, k: Float) { doubts[t] = (doubts[t] ?: 1f) * k }
        val scores = HashMap<SubjectType, Float>()
        val evidence = HashMap<SubjectType, MutableList<String>>()
        fun add(t: SubjectType, s: Float, why: String) {
            scores[t] = (scores[t] ?: 0f) + s
            evidence.getOrPut(t) { mutableListOf() } += why
        }
        // Ignore ice cream as SNOW etc. via whole-word matching; ignore very weak labels.
        // Synonyms ("Car" and "Vehicle", "Food" and "Dish") describe one thing: the strongest label
        // counts in full and the rest only a little, so a pair of weak guesses can't outvote the scene.
        val labelScores = HashMap<SubjectType, MutableList<Float>>()
        for (l in obs.labels) {
            // The ImageNet model spreads its belief over 1000 fine classes, so its scores run lower.
            if (l.confidence < (if (l.source.startsWith("EfficientNet")) 0.15f else 0.3f)) continue
            val text = l.text.lowercase()
            for ((type, words) in subjectKeywords) {
                if (words.any { matches(text, it) }) {
                    labelScores.getOrPut(type) { mutableListOf() } += l.confidence
                    evidence.getOrPut(type) { mutableListOf() } += "${l.source}: '${l.text}' ${(l.confidence * 100).toInt()}%"
                }
            }
        }
        for ((type, list) in labelScores) {
            val top = list.max()
            scores[type] = (scores[type] ?: 0f) + top + 0.3f * (list.sum() - top)
        }
        // Prominent detected objects weigh by area; a small one (a passing motorbike at the edge,
        // under 3% of the frame) says little about what the photo is of.
        for (o in obs.objects) for (l in o.labels) {
            val text = l.text.lowercase()
            for ((type, words) in subjectKeywords) if (words.any { matches(text, it) }) {
                val k = if (o.area < SMALL_OBJECT) 0.25f else (0.5f + o.area * 2f).coerceAtMost(1.5f)
                add(type, l.confidence * k, "${l.source}: object '${l.text}' covering ${(o.area * 100).toInt()}% of frame")
            }
        }
        // Pixel regions from the segmentation model: a real measurement of how much of the frame is
        // sky, water or people, independent of the whole-image labels.
        obs.regions?.let { rg ->
            if (rg.sky >= 0.2f) add(SubjectType.SKY, 0.3f + rg.sky, "Segmentation model: sky covers ${(rg.sky * 100).toInt()}% of frame")
            if (rg.water >= 0.12f) add(SubjectType.WATER, 0.3f + rg.water * 1.5f, "Segmentation model: water covers ${(rg.water * 100).toInt()}% of frame")
            if (rg.person >= 0.08f) add(SubjectType.PERSON, 0.3f + rg.person * 2f, "Segmentation model: people cover ${(rg.person * 100).toInt()}% of frame")
        }
        // Faces are strong evidence for people; several faces -> group.
        if (obs.faces.isNotEmpty()) {
            val biggest = obs.faces.maxOf { it.area }
            val s = (0.6f + biggest * 6f).coerceAtMost(1.6f)
            if (obs.faces.size >= 3) add(SubjectType.GROUP, s, "Face detector: ${obs.faces.size} faces")
            else add(SubjectType.PERSON, s, "Face detector: ${obs.faces.size} face(s), largest ${(biggest * 100).toInt()}% of frame")
            // A clear face near the middle is what the photo is of, even with a plate in front (S25, 25 Dec:
            // a child eating pizza by a window, face centred, came out "Food").
            val f = obs.faces.maxBy { it.area }
            val cx = (f.left + f.right) / 2f; val cy = (f.top + f.bottom) / 2f
            if (f.area >= 0.015f && kotlin.math.abs(cx - 0.5f) < 0.2f && kotlin.math.abs(cy - 0.45f) < 0.25f)
                add(if (obs.faces.size >= 3) SubjectType.GROUP else SubjectType.PERSON, (0.6f + f.area * 12f).coerceAtMost(1.2f), "Face detector: a face near the centre of the frame")
        }
        // The on-phone language model's answer, when there is a fresh one: strong evidence, still weighed.
        obs.aiHint?.takeIf { it.confidence >= 0.4f && it.subject != SubjectType.GENERAL }?.let { h -> add(h.subject, 0.4f + h.confidence * 0.8f, "On-phone AI (${h.model}): ${h.reason}") }
        // Night sky: very dark, tripod-steady, upward-facing labels.
        val ev = sceneEv(obs)
        // A screen or projection: a picture (a poster-like label, or a screen label) that is the bright part
        // of a dark room (S25 in a cinema: an advert's face came out "Person", and the hall "Scene unclear"
        // with Night mode offered, which would smear the moving picture).
        val st0 = obs.stats
        val darkRoomBrightPicture = ev != null && ev < 7.0 && st0 != null && (st0.surroundToCenterRatio < 0.5f || (st0.p05 < 0.04f && st0.p95 > 0.5f))
        val screenLabel = obs.labels.firstOrNull { it.confidence >= (if (it.source.startsWith("EfficientNet")) 0.2f else 0.5f) && screenWords.any { w -> matches(it.text.lowercase(), w) } }
        val pictureLabel = obs.labels.firstOrNull { it.confidence >= 0.5f && artworkWords.any { w -> matches(it.text.lowercase(), w) } }
        val screenVote = obs.sceneModel?.shares?.get(SubjectType.SCREEN)?.takeIf { it >= 0.4f }?.let { SceneLabel("Screen", it, "Scene model") }
        val l = screenLabel ?: pictureLabel ?: screenVote
        if (darkRoomBrightPicture && l != null) {
            add(SubjectType.SCREEN, 1.3f, "A bright picture in a dark room ('${l.text}' ${(l.confidence * 100).toInt()}%, EV100 ${"%.1f".format(ev)})")
            for (t in listOf(SubjectType.PERSON, SubjectType.GROUP)) scores[t]?.let { v -> scores[t] = v * 0.2f; evidence[t]?.add("discounted: the people are on a screen") }
        }
        // Sky pixels in a very dark frame with a star, moon or space label are the night sky
        // (10 of 28 openly licensed moon and star photos were named "Sky").
        val nightSkyLabel = obs.labels.any { l -> l.confidence >= 0.4f && listOf("star", "moon", "space", "astronomy").any { w -> matches(l.text.lowercase(), w) } }
        val fireworks = obs.labels.any { l -> l.confidence >= 0.4f && matches(l.text.lowercase(), "fireworks") }
        if (ev != null && ev < 1.0 && nightSkyLabel && !fireworks) scores.remove(SubjectType.SKY)?.let { v ->
            add(SubjectType.NIGHT_SKY, v, "Sky in a very dark frame with a star or moon label (EV100 %.1f)".format(ev))
        }
        // A nearly black preview gives the labeler nothing to work with (it guesses "sky" or "night"),
        // so don't name a subject from labels alone. Faces are still trusted.
        val p95 = obs.stats?.p95
        if (p95 != null && p95 < 0.15f && obs.faces.isEmpty())
            return Scored(SubjectType.GENERAL, 0.25f, listOf("Too dark to recognise the scene (brightest 5%% of the frame at %.0f%%)".format(p95 * 100)))
        // Night sky only from a steady, very dark, upward scene; a dark room handheld is not the sky.
        if (ev != null && ev < 0 && (p95 ?: 1f) < 0.35f && scores.isEmpty() && obs.motion?.onTripod == true)
            add(SubjectType.NIGHT_SKY, 0.4f, "Camera metadata: very dark scene on a steady phone (EV100 %.1f)".format(ev))
        if (scores.isEmpty()) return Scored(SubjectType.GENERAL, 0.3f, listOf("No confident labels; using general settings"))
        // A face on a poster, painting or screen is not a live person: discount people when the
        // labeler sees artwork. (A face detector alone cannot tell a printed face from a real one.)
        val art = obs.labels.filter { it.confidence >= 0.5f && artworkWords.any { w -> matches(it.text.lowercase(), w) } }.maxByOrNull { it.confidence }
        if (art != null) for (t in listOf(SubjectType.PERSON, SubjectType.GROUP)) scores[t]?.let { v ->
            scores[t] = v * 0.3f; evidence[t]?.add("discounted: looks like artwork ('${art.text}' ${(art.confidence * 100).toInt()}%)")
        }
        // Context: snow, sky, landscape, water and cityscape are outdoor scenes. Indoors (EV100 below 10)
        // a bright white floor or wall is far more likely than snow, so these are heavily discounted.
        // A sunrise or sunset is naturally dim (EV 8-12) and is often shot through a window, so it is
        // not evidence of being indoors (seen on the S25: Sky 93%, Sunset 69% came out "not sure").
        // Sky actually seen by the segmentation model means the camera is outdoors (or facing out of a
        // window), so outdoor subjects are not discounted for being dim.
        val sunInView = hasSunLabel(obs) || (obs.regions?.sky ?: 0f) >= 0.1f
        if (ev != null && ev < 10.0 && !sunInView) for (t in outdoorOnly) scores[t]?.let { v ->
            scores[t] = v * 0.25f; if (t != SubjectType.CITYSCAPE) doubt(t, 0.25f); evidence[t]?.add("discounted: indoor brightness (EV100 %.1f)".format(ev))
        }
        // Sky, snow, water and landscape seen indoors (discounted above) need strong evidence: on the
        // S25 a tiled floor at EV 2.7 came out as "Sky" because the labeler's weak guess was the only
        // label. Without other evidence the honest answer is a general scene.
        if (ev != null && ev < 10.0 && !sunInView) {
            val weakOutdoor = setOf(SubjectType.SKY, SubjectType.SNOW, SubjectType.WATER, SubjectType.LANDSCAPE)
            for (t in weakOutdoor) scores[t]?.let { if (it < 0.3f) { scores.remove(t) } }
            if (scores.isEmpty()) return Scored(SubjectType.GENERAL, 0.3f, listOf("Outdoor-looking labels at indoor brightness (EV100 %.1f); using general settings".format(ev)))
        }
                // ML Kit's base vocabulary (~400 labels) has no "laptop", "monitor" or "office", and guesses
        // "Car"/"Vehicle" or "Building" for dark glossy panels and ceilings. On the S25 a desk with a
        // monitor and laptop came out as "Vehicle". When the frame also shows indoor things (desk,
        // computer, chair, shelf...), vehicles and buildings are almost certainly misreads.
        val indoorThings = obs.labels.filter { it.confidence >= (if (it.source.startsWith("EfficientNet")) 0.2f else 0.5f) && indoorObjectWords.any { w -> matches(it.text.lowercase(), w) } }
        if (indoorThings.isNotEmpty() || (ev != null && ev < 8.0)) {
            val k = if (indoorThings.isNotEmpty()) 0.2f else 0.5f
            val why = if (indoorThings.isNotEmpty()) "indoor objects in view (${indoorThings.joinToString { it.text }})"
                else "low light (EV100 %.1f), when the labeler often misreads dark shapes".format(ev)
            for (t in listOf(SubjectType.VEHICLE, SubjectType.BUILDING)) scores[t]?.let { v ->
                scores[t] = v * k; if (indoorThings.isNotEmpty() || t == SubjectType.VEHICLE) doubt(t, k); evidence[t]?.add("discounted: $why")
            }
        }
        // "Car"/"Vehicle" is ML Kit's habitual guess for dark, glossy or blurry frames (S25: a dim
        // restaurant, and a night street with the moon). A vehicle only decides the scene with real
        // evidence: a vehicle object of a decent size, or a very confident label.
        scores[SubjectType.VEHICLE]?.let { v ->
            val bigObject = obs.objects.any { o -> o.area >= VEHICLE_MIN_AREA && o.labels.any { l -> l.confidence >= 0.5f && subjectKeywords.first { it.first == SubjectType.VEHICLE }.second.any { w -> matches(l.text.lowercase(), w) } } }
            val sureLabel = obs.labels.any { l -> l.confidence >= (if (l.source.startsWith("EfficientNet")) 0.45f else 0.8f) &&
                subjectKeywords.first { it.first == SubjectType.VEHICLE }.second.any { w -> matches(l.text.lowercase(), w) } }
            if (!bigObject && !sureLabel) { scores[SubjectType.VEHICLE] = v * 0.35f; doubt(SubjectType.VEHICLE, 0.35f); evidence[SubjectType.VEHICLE]?.add("discounted: no clear vehicle in view (only a weak or small match)") }
        }
        // A vehicle needs a vehicle's surroundings: a road, a street, a car park, the outdoors, or a big
        // vehicle object. Parts alone ("Wheel", "Tire", "Bumper", "Car") are what the labeler says for
        // round, dark, glossy things (S25, 25 Dec: a chocolate cake on a plate at 3x, Vehicle 88%).
        scores[SubjectType.VEHICLE]?.let { v ->
            val context = obs.labels.any { l -> l.confidence >= 0.4f && vehicleContextWords.any { w -> matches(l.text.lowercase(), w) } }
            val bigObject = obs.objects.any { o -> o.area >= VEHICLE_MIN_AREA && o.labels.any { l -> l.confidence >= 0.5f && subjectKeywords.first { it.first == SubjectType.VEHICLE }.second.any { w -> matches(l.text.lowercase(), w) } } }
            // Only in dim light, and not when the ImageNet model agrees: in good light the parts rule cost
            // real cars, bikes and wheels most of their correct names (1,015 openly licensed photos).
            val netSaysVehicle = obs.labels.any { l -> l.source.startsWith("EfficientNet") && l.confidence >= 0.15f &&
                subjectKeywords.first { it.first == SubjectType.VEHICLE }.second.any { w -> matches(l.text.lowercase(), w) } }
            if (!context && !bigObject && ev != null && ev < 8.0 && !netSaysVehicle) { scores[SubjectType.VEHICLE] = v * 0.3f; doubt(SubjectType.VEHICLE, 0.1f); if (SubjectType.FOOD in scores) doubt(SubjectType.PRODUCT, 0.3f); evidence[SubjectType.VEHICLE]?.add("discounted: vehicle parts with no road, street or outdoors in view") }
        }
        // Seen through a car's windscreen (S25: a figure on the dashboard at 10x came out "Vehicle"):
        // the car and the traffic are the surroundings, not the subject.
        // (ML Kit also says "Windshield" for a car's outside, but the S25 windscreen shot above had
        // Motorcycle, Wheel and Tire labels too, from the road ahead, so parts can't tell them apart.)
        val throughWindscreen = obs.labels.any { it.confidence >= 0.5f && listOf("windshield", "windscreen", "dashboard").any { w -> matches(it.text.lowercase(), w) } }
        if (throughWindscreen) scores[SubjectType.VEHICLE]?.let { v -> scores[SubjectType.VEHICLE] = v * 0.25f; doubt(SubjectType.VEHICLE, 0.1f); evidence[SubjectType.VEHICLE]?.add("discounted: shooting through a windscreen, so the car is the surroundings") }
        // Two or more pieces of clothing are being worn (S25: a person in a lift, seen from behind).
        if (obs.labels.count { it.confidence >= 0.5f && it.text.lowercase() in clothes } >= 2) doubt(SubjectType.PRODUCT, 0.5f)
        // A plate of food with a drink is a food scene.
        val drink = scores[SubjectType.DRINK]
        val food = scores[SubjectType.FOOD]
        if (drink != null && food != null) { doubt(SubjectType.DRINK, 0.3f); scores[SubjectType.FOOD] = food + drink * 0.5f; evidence[SubjectType.FOOD]?.add("food served with a drink") }
        // A TV, computer or chair seen together with "Room" is the room's furniture, not a product shot
        // (S25: a living room with a TV came out "Product / object"). The room is the scene then.
        val roomSeen = obs.labels.any { it.confidence >= 0.6f && matches(it.text.lowercase(), "room") } && indoorThings.size >= 2
        if (roomSeen) scores[SubjectType.PRODUCT]?.let { v -> scores[SubjectType.PRODUCT] = v * 0.4f; evidence[SubjectType.PRODUCT]?.add("discounted: furniture of a room in view") }
        // Foreground subjects (food, people, products...) beat backgrounds they sit on, except a room
        // that the labelers clearly see as a room.
        if (scores.keys.any { it !in backgroundTypes }) for (t in backgroundTypes) if (!(roomSeen && t == SubjectType.INTERIOR)) scores[t]?.let { scores[t] = it * 0.5f }
        val total = scores.values.sum()
        val best = scores.maxBy { it.value }
        val conf = (best.value / total.coerceAtLeast(1f)).coerceIn(0f, 1f) * (best.value.coerceAtMost(1f))
        return Scored(best.key, conf.coerceIn(0.05f, 0.99f), evidence[best.key].orEmpty().take(3))
    }

    private val clothes = setOf("jeans", "denim", "shirt", "t-shirt", "sleeve", "jacket", "trousers", "pants")

    private const val SURE_RULES = 0.6f
    private const val UNFAMILIAR = 0.35f

    /** Objects smaller than this share of the frame barely count towards the scene. */
    const val SMALL_OBJECT = 0.03f
    private val vehicleContextWords = listOf("road", "street", "highway", "parking", "parking lot", "traffic", "lane", "asphalt", "sky", "tree",
        "building", "city", "town", "race", "racing", "motorsport", "garage", "showroom", "driving", "dashboard", "windshield", "steering wheel", "sidewalk", "crosswalk")

    /** A vehicle object must cover at least this share of the frame to make the scene a vehicle scene. */
    const val VEHICLE_MIN_AREA = 0.06f

    private val sunWords = listOf("sunset", "sunrise", "dusk", "dawn", "afterglow", "red sky at morning", "evening")

    /** A confident sunrise/sunset label from either model. */
    fun hasSunLabel(obs: SceneObservation): Boolean =
        obs.labels.any { it.confidence >= 0.55f && sunWords.any { w -> matches(it.text.lowercase(), w) } }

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
        obs.regions?.let { rg -> if (rg.sky >= 0.1f) { outdoor += 0.8f + rg.sky; ev += "segmentation model: sky ${(rg.sky * 100).toInt()}% of frame" } }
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
        // With AWB off the gains reflect the requested Kelvin, not the light, so ignore them.
        val cct = obs.sensor.awbCct.takeIf { obs.sensor.awbOff != true }
        val why = mutableListOf<String>()
        ev?.let { why += "EV100 %.1f".format(it) }
        // Described, not quoted: the live readout shows the exact number, which moves frame to frame.
        cct?.let { why += if (it < 3900) "camera white balance is warm (below 3900K)" else if (it > 6000) "camera white balance is cool (above 6000K)" else "camera white balance is neutral" }
        // Backlight: bright surround with dark centre or clipped background behind faces.
        if (st != null) {
            val faceDark = obs.faces.isNotEmpty() && st.surroundToCenterRatio > 1.4f
            if ((st.surroundToCenterRatio > 1.8f && st.highlightClipFraction > 0.03f) || (faceDark && st.highlightClipFraction > 0.02f)) {
                why += "bright surround %.1fx centre, %.0f%% clipped".format(st.surroundToCenterRatio, st.highlightClipFraction * 100)
                return Scored(LightingProfile.BACKLIT, 0.75f, why)
            }
        }
        if (ev == null) return Scored(LightingProfile.MIXED, 0.2f, listOf("No exposure metadata from camera"))
        // Dim foreground with clipped daylight in the same frame (inside a vehicle, a doorway, a
        // window): neither "indoor" nor "outdoor" light describes it.
        if (st != null && ev in 5.0..11.0 && st.highlightClipFraction > 0.03f) {
            why += "%.0f%% of the frame is clipped daylight while the metered scene is dim".format(st.highlightClipFraction * 100)
            return Scored(LightingProfile.MIXED, 0.55f, why)
        }
        // The labeler sees the sun low on the horizon: golden hour, whatever the white balance says
        // (haze and window glass make the camera's AWB read neutral or cool).
        if (hasSunLabel(obs) && ev in 5.0..15.0) {
            why += "the scene labeler sees a sunrise or sunset"
            return Scored(LightingProfile.GOLDEN_HOUR, 0.8f, why)
        }
        val outdoor = env == EnvironmentProfile.OUTDOOR
        val indoor = env == EnvironmentProfile.INDOOR
        val result = when {
            indoor && ev < 3.0 -> LightingProfile.LOW_LIGHT
            indoor && ev < 10.5 -> if (cct != null && cct < 3900) LightingProfile.INDOOR_WARM else LightingProfile.INDOOR_COOL
            ev < 2.5 -> LightingProfile.NIGHT
            ev < 6.0 && outdoor && (cct ?: 0) >= 6500 -> LightingProfile.BLUE_HOUR
            ev < 6.5 -> LightingProfile.LOW_LIGHT
            !outdoor && ev < 10.5 -> if (cct != null && cct < 3900) LightingProfile.INDOOR_WARM else LightingProfile.INDOOR_COOL
            // Low sun: warm daylight. Midday sun is ~5500K, so colour separates the two even at similar EV.
            !indoor && cct != null && cct < 4800 && ev < 14.5 -> LightingProfile.GOLDEN_HOUR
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
