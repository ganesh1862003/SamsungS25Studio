package com.s25studio.engine.director

import com.s25studio.core.model.CameraMode
import com.s25studio.core.model.CaptureSettings
import com.s25studio.core.model.EnvironmentProfile
import com.s25studio.core.model.LightingProfile
import com.s25studio.core.model.SceneObservation
import com.s25studio.core.model.SubjectType
import kotlin.math.abs

/** One piece of photographer's advice for the frame as it is now, most useful first. */
data class ExpertTip(
    val message: String, val why: String, val action: QuickFix? = null, val priority: Int = 50,
    /** The mode a [QuickFix.SWITCH_MODE] tip switches to. */
    val mode: CameraMode? = null,
)

/**
 * What an experienced photographer would say looking at this frame. Every tip is triggered by
 * something measured in the live view (where the bright and dark parts are, faces and their place,
 * zoom, light level, movement), not by the scene name alone, and every tip says what it saw.
 *
 * Covered situations: the moon or another small bright light in a dark sky; glare from a light at
 * the frame edge; a smudged lens or haze (glow around lights); backlit people; a sunset with the
 * sun in view; a bright sky over dark ground; snow, sand and other bright scenes that fool the
 * meter; dark scenes that fool it the other way; faces stretched at the ultra-wide's edges;
 * portraits taken too wide; people in low light; subjects too small in the frame.
 *
 * Setup tips follow published pro settings translated to the S25 (docs/PRO_SETTINGS.md): moving
 * subjects (1/500-1/3200 s, burst), food (45 degree angle), stage (meter for the lit performer),
 * tripod scenes (fireworks, light trails, water, stars), groups, too-close focus and documents.
 */
object ExpertAdvisor {
    fun advise(
        obs: SceneObservation, subject: SubjectType, lighting: LightingProfile, env: EnvironmentProfile,
        ev: Double?, current: CaptureSettings, subjectSpeed: Float = 0f, currentMode: CameraMode? = null,
    ): List<ExpertTip> {
        val st = obs.stats ?: return emptyList()
        val tips = mutableListOf<ExpertTip>()
        val zoom = obs.zoomRatio
        val manualExposure = current.iso != null && current.shutterNs != null
        val moonLabel = obs.labels.any { it.confidence >= 0.4f && it.text.equals("moon", ignoreCase = true) }

        // ---- A small, very bright subject in a dark frame: the moon, a lamp, a lit window at night ----
        val spot = st.brightSpotX >= 0f && st.brightSpotBox in 0.00002f..0.02f && st.p50 < 0.3f
        if (spot) {
            val moonSure = moonLabel || subject == SubjectType.NIGHT_SKY
            // Without a moon label, a small round bright spot high in a dark frame is still most likely the moon.
            val moonLikely = moonSure || (st.brightSpotY < 0.6f && st.p50 < 0.2f && st.brightSpotBox < 0.006f)
            if (moonSure && zoom < 2.5f) tips += ExpertTip("The moon is tiny at %.1fx. Use 3x: the telephoto lens shows it bigger and sharper than cropping.".format(zoom),
                "A bright disc covers %.2f%% of the frame in a dark sky.".format(st.brightSpotBox * 100), QuickFix.ZOOM_3X, 90)
            if (moonLikely && st.highlightClipFraction > 0.00002f) tips += ExpertTip(
                if (moonSure) "Expose for the moon, not the sky: base ISO and a fast shutter keep its craters."
                else "That bright spot is blown out. If it's the moon, expose for it: base ISO and a fast shutter keep its detail.",
                "The meter averages the dark sky, so the bright spot comes out a white disc.", QuickFix.EXPOSE_MOON, 85)
            if (st.glow > 0.35f) tips += ExpertTip("Strong haze around the light: wipe the lens with a soft cloth. A fingerprint smudge does this.",
                "%.0f%% of the area around the bright spot is lit, a halo rather than a clean edge.".format(st.glow * 100), null, 80)
        }

        // ---- Glare from a light source at the frame edge ----
        // A lamp or the sun just outside the frame, not a bright window that is part of the view (a large
        // washed-out area; S25 restaurant by a window got this tip).
        if (st.edgeGlare > 0.03f && st.p50 < 0.5f && st.glareSide.isNotEmpty() && st.highlightClipFraction < 0.05f && st.edgeGlare < 0.5f)
            tips += ExpertTip("Bright light at the ${st.glareSide} edge is throwing glare across the picture. Turn a little away from it, or shade the lens with your hand.",
                "%.0f%% of the ${st.glareSide} border is near white while the scene is darker.".format(st.edgeGlare * 100), null, 75)

        // ---- People ----
        val faces = obs.faces
        if (faces.isNotEmpty()) {
            val biggest = faces.maxBy { it.area }
            if (lighting == LightingProfile.BACKLIT || st.surroundToCenterRatio > 1.8f)
                tips += ExpertTip("Your subject is backlit: tap the face to expose for it, or use HDR to keep the background too.",
                    "The surroundings are %.1fx brighter than the centre.".format(st.surroundToCenterRatio), QuickFix.HDR_MODE, 78)
            if (zoom < 0.8f && faces.any { f -> val cx = (f.left + f.right) / 2; val cy = (f.top + f.bottom) / 2; cx < 0.2f || cx > 0.8f || cy < 0.15f || cy > 0.85f })
                tips += ExpertTip("Faces near the edge stretch on the ultra-wide. Move them to the centre, or use 1x.",
                    "A face is in the outer part of a %.1fx frame.".format(zoom), QuickFix.ZOOM_1X, 70)
            else if (faces.size == 1 && zoom in 0.95f..1.3f && biggest.area > 0.04f)
                tips += ExpertTip("For a flattering portrait, use 2x and step back: a longer lens keeps the nose and face in proportion.",
                    "One face fills %.0f%% of a 1x frame, so the phone is close.".format(biggest.area * 100), QuickFix.ZOOM_2X, 55)
            if (ev != null && ev < 4.0) tips += ExpertTip("People in dim light: ask them to hold still for a moment after you tap. The phone merges several frames.",
                "Scene EV %.1f.".format(ev), null, 50)
        }

        // ---- Big bright areas and big dark areas ----
        val sunset = lighting == LightingProfile.GOLDEN_HOUR && st.highlightClipFraction > 0.002f
        if (sunset && current.exposureCompensationEv > -0.5f && !manualExposure)
            tips += ExpertTip("Sun in the frame: expose for the sky (-0.7 EV). The colours deepen and the foreground becomes a silhouette.",
                "Golden-hour light with the sun's disc blown out.", QuickFix.EV_DOWN, 72)
        else if (env != EnvironmentProfile.INDOOR && st.topToBottomRatio > 2.5f && st.highlightClipFraction > 0.01f && !manualExposure)
            tips += ExpertTip("Bright sky over darker ground: HDR keeps both the clouds and the shadows.",
                "The top third is %.1fx brighter than the bottom and %.0f%% is clipped.".format(st.topToBottomRatio, st.highlightClipFraction * 100), QuickFix.HDR_MODE, 68)
        if ((subject == SubjectType.SNOW || subject == SubjectType.WATER) && st.meanLuma > 0.55f && current.exposureCompensationEv < 0.5f && !manualExposure)
            tips += ExpertTip("Bright snow or sand fools the meter into grey: +0.7 EV keeps it white.",
                "Average brightness %.0f%% on a bright scene.".format(st.meanLuma * 100), QuickFix.EV_UP, 65)

        // ---- Framing ----
        val main = obs.objects.maxByOrNull { it.area }
        if (main != null && main.area < 0.01f && faces.isEmpty() && zoom < 2f && abs(main.centerX - 0.5f) < 0.25f && abs(main.centerY - 0.5f) < 0.25f)
            tips += ExpertTip("Your subject is small and central: zoom in (3x is optical) to fill the frame.",
                "The main object covers %.1f%% of the frame.".format(main.area * 100), QuickFix.ZOOM_3X, 45)

        setups(obs, subject, ev, subjectSpeed, tips)
        return tips.filterNot { it.action == QuickFix.SWITCH_MODE && it.mode == currentMode }.sortedByDescending { it.priority }
    }

    private val moving = setOf(SubjectType.PERSON, SubjectType.GROUP, SubjectType.PET, SubjectType.ANIMAL, SubjectType.BIRD, SubjectType.SPORT, SubjectType.VEHICLE)

    private fun setups(obs: SceneObservation, subject: SubjectType, ev: Double?, speed: Float, tips: MutableList<ExpertTip>) {
        val st = obs.stats ?: return
        val m = obs.motion
        val still = m?.onTripod == true
        val shake = m?.angularVelocity ?: 0f
        val tilt = m?.let { abs(it.pitchDegrees) }
        val faces = obs.faces

        // Moving subject: pros freeze running animals at 1/2000 s, tennis at 1/3200 s, dogs at 1/500 s or faster.
        val sceneMotion = st.frameDifference - shake * 0.02f
        if (subject in moving && (speed > 0.15f || sceneMotion > 0.05f)) {
            val bird = subject == SubjectType.BIRD
            tips += ExpertTip(
                if (bird) "The bird is moving: Birds mode uses a very fast shutter and a burst, so one frame is sharp."
                else "Your subject is moving: Sports mode uses 1/1000 s or faster and a burst, so one frame is sharp.",
                if (speed > 0.15f) "The subject crosses %.0f%% of the frame per second.".format(speed * 100) else "%.0f%% of the frame changes between views.".format(sceneMotion * 100),
                QuickFix.SWITCH_MODE, 74, if (bird) CameraMode.BIRDS else CameraMode.SPORTS)
        }

        // Groups: several frames give a better chance that nobody blinks.
        if (faces.size >= 3)
            tips += ExpertTip("Group of ${faces.size}: take a burst, so at least one frame has everyone's eyes open.",
                "${faces.size} faces in view.", QuickFix.SWITCH_MODE, 52, CameraMode.BURST)

        // Food: 45 degrees is how we see a dish at the table; overhead suits flat dishes (Verdinelli, Nikon).
        if (subject == SubjectType.FOOD || subject == SubjectType.DRINK) {
            if (tilt != null && tilt < 20f)
                tips += ExpertTip("Tilt down to about 45 degrees: that's how we see food at the table, showing its top and side. Side light from a window adds texture.",
                    "The phone is level (%.0f degrees down).".format(tilt), QuickFix.SWITCH_MODE, 58, CameraMode.FOOD)
            else if (tilt != null && tilt > 70f && subject == SubjectType.DRINK)
                tips += ExpertTip("Drinks look best from the side, not from above: lower the phone to glass height.",
                    "The phone points straight down (%.0f degrees).".format(tilt), null, 58)
            else tips += ExpertTip("Food mode keeps colour natural and focus on the dish. Avoid ceiling light straight above: it casts hard shadows.",
                "A dish is in view.", QuickFix.SWITCH_MODE, 46, CameraMode.FOOD)
        }

        // A screen or projection: expose for the picture, not the dark hall, and shoot straight on.
        if (subject == SubjectType.SCREEN) {
            tips += if (st.highlightClipFraction > 0.01f)
                ExpertTip("Screen: expose for the picture (-0.7 EV) so its bright parts keep detail; the hall goes dark, as it should.",
                    "%.0f%% of the frame is clipping.".format(st.highlightClipFraction * 100), QuickFix.EV_DOWN, 72)
            else ExpertTip("Screen: hold the phone square to it, and wait for a still moment in the picture. One frame at about 1/50 s keeps it sharp.",
                "A bright picture in a dark room.", null, 60)
            return
        }
        // Stage or concert: a lit performer in a dark room. Meter for the light on them (Kamiiisaka: 1/250 s).
        if ((subject == SubjectType.EVENT || faces.isNotEmpty() || subject == SubjectType.PERSON) && st.p50 < 0.2f && st.surroundToCenterRatio < 0.35f && (ev ?: 10.0) < 7.0)
            tips += ExpertTip("Stage lighting: expose for the lit performer (-0.7 EV) so faces don't burn out; the dark room stays dark.",
                "The centre is %.0fx brighter than its surroundings.".format(1f / st.surroundToCenterRatio.coerceAtLeast(0.01f)), QuickFix.EV_DOWN, 70)

        // Tripod setups: only offered when the phone is resting still (all of them need it on the S25).
        val dark = (ev ?: 10.0) < 5.0
        val noMoon = st.brightSpotX < 0f && AutoSceneGuard.moonSpots(obs, obs.activeLens?.let { it.equivalentFocalLength35mm.toDouble() * obs.zoomRatio }).isEmpty()
        if (subject == SubjectType.FIREWORKS) tips += if (still)
            ExpertTip("Phone is steady: Long Exposure adds up about 5 s of bursts, the way pros shoot fireworks.",
                "Fireworks in view and the phone is still.", QuickFix.SWITCH_MODE, 82, CameraMode.LONG_EXPOSURE)
        else ExpertTip("Fireworks need the phone resting still: prop it on something, then use Long Exposure.",
            "Fireworks in view, but the phone is moving.", null, 60)
        if (subject == SubjectType.NIGHT_SKY && noMoon && dark) tips += if (still)
            ExpertTip("Phone is steady in a dark sky: Astrophotography stacks frames to bring out stars.",
                "Night sky, no moon in view, and the phone is still.", QuickFix.SWITCH_MODE, 80, CameraMode.ASTRO)
        else ExpertTip("Stars need the phone resting still for several seconds: use a tripod or prop it up, then Astrophotography.",
            "Night sky, but the phone is moving.", null, 58)
        if (still) {
            val water = subject == SubjectType.WATER || (obs.regions?.water ?: 0f) >= 0.12f
            if (water) tips += ExpertTip("Phone is steady: Long Exposure turns moving water silky (pros use 1-15 s).",
                "Water in view and the phone is still.", QuickFix.SWITCH_MODE, 66, CameraMode.LONG_EXPOSURE)
            else if (dark && (subject == SubjectType.CITYSCAPE || subject == SubjectType.STREET))
                tips += ExpertTip("Phone is steady at night: Long Exposure draws car lights as trails. Night mode keeps the city sharp instead.",
                    "Night street or city, phone still.", QuickFix.SWITCH_MODE, 64, CameraMode.LONG_EXPOSURE)
        }

        // Too close to focus: the lens reports its closest focus; at it, the subject is probably nearer.
        val lens = obs.activeLens
        val fd = obs.sensor.focusDistanceDiopters
        if (lens != null && fd != null && lens.minFocusDistanceDiopters > 0f && fd >= lens.minFocusDistanceDiopters * 0.95f && obs.zoomRatio < 1.5f)
            tips += ExpertTip("Too close to focus: this lens focuses from about %.0f cm. Step back a little and use 2x.".format(100f / lens.minFocusDistanceDiopters),
                "Focus is at its closest setting.", QuickFix.ZOOM_2X, 76)

        // Past the 3x lens the picture is a crop; Samsung's own camera merges several frames there, which
        // other apps can't use. Bracing the phone and getting closer beat more zoom.
        if (obs.zoomRatio > 4f)
            tips += ExpertTip("%.0fx is a crop of the 3x lens: brace the phone on something, or move closer and use 3x for the most detail.".format(obs.zoomRatio),
                "Zoom %.1fx, beyond the longest lens.".format(obs.zoomRatio), QuickFix.ZOOM_3X, 40)

        // Documents: the phone parallel to the page keeps lines straight.
        if (subject == SubjectType.TEXT_DOCUMENT && tilt != null && tilt in 15f..70f)
            tips += ExpertTip("Hold the phone flat over the page (or square to it) so the text isn't skewed, and keep your shadow off it.",
                "The phone is tilted %.0f degrees.".format(tilt), null, 56)
    }
}
