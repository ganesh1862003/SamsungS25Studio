package com.s25studio.engine.director

import com.s25studio.core.model.LightSpot
import com.s25studio.core.model.LightingProfile
import com.s25studio.core.model.SceneObservation
import com.s25studio.core.model.SubjectType

/**
 * What Auto Scene lets the scene label change in a capture. A label is a guess from a classifier that
 * misreads dark, round or glossy things (S25, 25 Dec: a chocolate cake came out "Vehicle 88%"), so a
 * label alone never changes how a photo is exposed. It counts only when other evidence agrees:
 * faces or people pixels for people, a dark room for a screen, and a confident scene for anything.
 * Otherwise Auto Scene stays neutral: the phone's own metering and the stock-like low-light merge.
 */
object AutoSceneGuard {
    private val peopleTypes = setOf(SubjectType.PERSON, SubjectType.GROUP, SubjectType.EVENT)

    /** People in view, for a faster people shutter and the merge's frame time: needs faces or people pixels. */
    fun people(obs: SceneObservation?, subject: SubjectType?): Boolean {
        if (obs == null) return false
        if (obs.faces.isNotEmpty()) return true
        val pixels = (obs.regions?.person ?: 0f) >= PEOPLE_REGION
        val bigPersonObject = obs.objects.any { o -> o.area >= 0.05f && o.labels.any { it.confidence >= 0.5f && it.text.equals("person", true) } }
        return (pixels || bigPersonObject) && (subject in peopleTypes || pixels)
    }

    /**
     * A screen or projection, which a merge would smear: needs the label to be the confident scene and
     * the room to be dark (a screen in a lit room exposes like anything else).
     */
    fun screen(obs: SceneObservation?, subject: SubjectType?, confidence: Float, sceneEv100: Double?): Boolean {
        if (subject != SubjectType.SCREEN || confidence < SmartDirector.MIN_SUGGEST_CONFIDENCE || (sceneEv100 ?: 99.0) >= SCREEN_MAX_EV) return false
        // A lit picture in a darker surround: the centre brighter than the edges, or a bright box in view.
        val st = obs?.stats ?: return false
        return st.surroundToCenterRatio < 0.8f || st.brightSpotBox >= 0.05f
    }

    /**
     * The moon may be in view, so the shot starts with a frame exposed for it. Only a reason to look: that
     * frame then has to show a shape of the moon's exact size (MoonShot.find), or the shot carries on as usual.
     */
    fun maybeMoon(obs: SceneObservation?, subject: SubjectType?, sceneEv100: Double?, focalEq35: Double? = null): Boolean {
        val st = obs?.stats ?: return false
        // A light of the moon's size, alone in a dark patch of the view, blown out or not, whatever else is lit.
        if ((sceneEv100 ?: 99.0) < MOON_MAX_EV && st.p50 < 0.5f && obs.faces.none { it.area >= PORTRAIT_FACE } && moonSpots(obs, focalEq35).isNotEmpty()) return true
        if (obs.faces.isNotEmpty() || st.p50 >= 0.3f || (sceneEv100 ?: 99.0) >= MOON_MAX_EV || st.highlightClipFraction > 0.06f) return false
        if (obs.labels.any { it.confidence >= 0.4f && it.text.equals("moon", true) }) return true
        if (!skyInView(obs)) return false
        if (st.highlightClipFraction <= 0f) return false
        val nightSky = subject == SubjectType.NIGHT_SKY || (obs.sceneModel?.shares?.get(SubjectType.NIGHT_SKY) ?: 0f) >= 0.25f
        // One small bright spot in the upper part of a dark view.
        return nightSky || (st.brightSpotY in 0f..0.6f && st.p50 < 0.2f && st.brightSpotBox < 0.006f)
    }

    /** The lights in view that are as big as the moon is at [focalEq35] mm, with nothing but even sky around them, evenest first: leaves
     *  in lamp light and windows are the same size, but never stand alone (S25, 27 Dec: the moon 0.014-0.018, 38 other lights 0.036 up). It also
     *  needs sky around it: one bulb of a string of lights can be exactly the moon's size, and alone in the dark (S25, 30 Dec: 0.019). */
    fun moonSpots(obs: SceneObservation?, focalEq35: Double?): List<LightSpot> {
        if (!skyInView(obs)) return emptyList()
        return discs(obs, focalEq35).filter { (obs?.regions?.skyNear(it.x, it.y) ?: 1f) >= MOON_SKY && it.around < 0.5f && it.level - it.around >= 0.15f && it.clutter < (if (it.peak >= 0.95f) 0.1f else 0.05f) }.take(2)
    }

    /** False only when the view was measured and has next to no sky. The model finds the sky at night too: half the view or more around a moon in black. */
    private fun skyInView(obs: SceneObservation?): Boolean = (obs?.regions?.sky ?: 1f) >= MOON_SKY

    /** Lights in the view as wide as the moon or the sun: seen from the earth both are half a degree. */
    private fun discs(obs: SceneObservation?, focalEq35: Double?): List<LightSpot> {
        val want = (focalEq35 ?: return emptyList()) * MOON_SHARE_PER_MM
        // At 1x and 2x it is a dot in the live view, too small to measure.
        if (want < 0.012) return emptyList()
        return obs?.stats?.spots.orEmpty().filter { it.size >= want * 0.6 - VIEW_CELL && it.size <= want * 1.4 + 2 * VIEW_CELL && it.y < 0.75f }.sortedBy { it.clutter }
    }

    /** The moon by day: a disc or crescent of its size, only a little paler than a smooth sky. Exposed right as it is, but it needs contrast. */
    fun paleMoon(obs: SceneObservation?, sceneEv100: Double?, focalEq35: Double?): LightSpot? {
        if ((sceneEv100 ?: 0.0) < DAY_EV || (obs?.regions?.sky ?: 0f) < 0.3f || people(obs, null)) return null
        return discs(obs, focalEq35).firstOrNull { it.peak < 0.9f && it.level - it.around < 0.4f && it.clutter < 0.03f }
    }

    /**
     * A sunset or sunrise, whose sky is worth merging three exposures for: the label has to be backed by a bright sky over darker
     * ground, measured in the view, with nobody in front of it who would go dark.
     */
    fun sunset(obs: SceneObservation?, lighting: LightingProfile?, sceneEv100: Double?): Boolean {
        val st = obs?.stats ?: return false
        if (lighting != LightingProfile.GOLDEN_HOUR || !SceneClassifier.hasSunLabel(obs) || (sceneEv100 ?: 0.0) < 6.0) return false
        if (obs.faces.isNotEmpty() || (obs.regions?.person ?: 0f) >= 0.03f) return false
        return (obs.regions?.sky ?: 0f) >= 0.15f && st.topToBottomRatio > 1.3f && st.p95 > 0.6f
    }

    /**
     * A selfie or portrait: one or two people are the picture, so Auto Scene blurs what is behind them a little. A place
     * behind them (a wide sky, a landmark, a landscape), a meal, a party or a group stays sharp: that is part of the picture,
     * and a background wrongly left sharp is a smaller fault than one wrongly blurred.
     */
    fun portrait(obs: SceneObservation?, subject: SubjectType?, confidence: Float): Boolean {
        if (obs == null || subject != SubjectType.PERSON || confidence < SmartDirector.MIN_SUGGEST_CONFIDENCE) return false
        val main = obs.faces.maxByOrNull { it.area }?.takeIf { it.area >= PORTRAIT_FACE } ?: return false
        if (obs.faces.count { it.area >= main.area * 0.3f } > 2) return false
        if ((obs.regions?.sky ?: 0f) >= 0.12f || (obs.regions?.water ?: 0f) >= 0.12f) return false
        val shares = obs.sceneModel?.shares.orEmpty()
        return keepSharp.sumOf { (shares[it] ?: 0f).toDouble() } < 0.2
    }

    /**
     * The scene whose colours Auto Scene may touch up a little, or null. Colour only, never exposure, and not with
     * people in view: skin stays as the look renders it. A sky or plant also needs daylight.
     */
    fun colourScene(obs: SceneObservation?, subject: SubjectType?, confidence: Float, sceneEv100: Double?): SubjectType? {
        if (obs == null || subject == null || confidence < COLOUR_CONFIDENCE || people(obs, subject)) return null
        return subject.takeIf { it == SubjectType.FOOD || (it in outdoors && (sceneEv100 ?: 0.0) >= 8.0) }
    }

    /**
     * The sun in the sky, white and high, golden, or red in haze, often behind clouds (or the moon at dusk): only a small
     * part is washed out, but it is the part one looks at, and anything on the ground goes black. Worth merging darker
     * exposures. All measured, no label needed.
     */
    fun sunInSky(obs: SceneObservation?, sceneEv100: Double?, focalEq35: Double? = null): Boolean {
        val st = obs?.stats ?: return false
        if ((obs.regions?.sky ?: 0f) < 0.3f || (sceneEv100 ?: 0.0) < MOON_MAX_EV || people(obs, null)) return false
        // A red sun loses its red long before it looks white: at 0.7 in brightness it is already flat.
        if (discs(obs, focalEq35).any { it.peak >= 0.7f && it.level - it.around >= 0.1f }) return true
        // Zoomed out it is a dot: a few washed-out cells close together, high in the view.
        if (st.highlightClipFraction > 0f && st.highlightClipFraction < 0.002f && st.brightSpotBox < 0.001f && st.brightSpotY in 0f..0.6f && st.p95 < 0.9f) return true
        return st.highlightClipFraction >= 0.002f && st.brightSpotBox in 0.0005f..0.2f && st.brightSpotY < 0.75f
    }

    /**
     * The exposures to merge for the sun, in stops from the normal one. A white or golden disc is far above the sky; a red
     * one in haze is only a little, and a much darker frame would draw a dark ring around it. [ground]: brighten the land too.
     */
    fun sunBracket(obs: SceneObservation?, focalEq35: Double?, ground: Boolean): List<Float> {
        val red = (obs?.stats?.highlightClipFraction ?: 0f) <= 0f && discs(obs, focalEq35).any { it.peak >= 0.7f && it.peak < 0.95f }
        return if (red) listOf(-2f, -1f, 0f) else if (ground) listOf(-4f, -2f, 0f, 2f) else SUN
    }
    private val SUN = listOf(-4f, -2f, -1f, 0f)

    /** A bright sky washing out: worth the three-exposure merge sooner than a window or a lamp, because the sky is the picture. */
    fun paleSky(obs: SceneObservation?): Boolean = (obs?.regions?.sky ?: 0f) >= 0.2f && (obs?.stats?.highlightClipFraction ?: 0f) > 0.03f

    private val keepSharp = setOf(SubjectType.LANDSCAPE, SubjectType.CITYSCAPE, SubjectType.BUILDING, SubjectType.WATER, SubjectType.SNOW, SubjectType.SKY,
        SubjectType.GROUP, SubjectType.EVENT, SubjectType.FOOD, SubjectType.DRINK, SubjectType.SCREEN, SubjectType.FIREWORKS)
    private val outdoors = setOf(SubjectType.LANDSCAPE, SubjectType.CITYSCAPE, SubjectType.BUILDING, SubjectType.WATER, SubjectType.SKY, SubjectType.PLANT)

    /** A face at least this share of the view: head and shoulders, or closer. */
    const val PORTRAIT_FACE = 0.02f
    const val COLOUR_CONFIDENCE = 0.7f
    /** Darker than this the moon gets frames of its own; from here on exposures of the whole view are merged. */
    const val MOON_MAX_EV = 7.0
    const val DAY_EV = 10.0
    /** The least sky in the view, and around a light, for that light to be the moon. Real moons measured 0.25 up, lamps under trees or roofs 0 to 0.05. */
    private const val MOON_SKY = 0.1f
    /** The moon's width (0.52 degrees) as a share of a 4:3 picture's long edge, per mm of focal length. */
    private const val MOON_SHARE_PER_MM = 0.0002623
    /** One cell of the live view's measuring grid, as a share of the long edge. */
    private const val VIEW_CELL = 1.0 / 160
    const val PEOPLE_REGION = 0.08f
    const val SCREEN_MAX_EV = 8.0
}
