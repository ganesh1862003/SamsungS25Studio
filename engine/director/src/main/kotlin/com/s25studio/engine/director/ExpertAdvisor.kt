package com.s25studio.engine.director

import com.s25studio.core.model.CaptureSettings
import com.s25studio.core.model.EnvironmentProfile
import com.s25studio.core.model.LightingProfile
import com.s25studio.core.model.SceneObservation
import com.s25studio.core.model.SubjectType
import kotlin.math.abs

/** One piece of photographer's advice for the frame as it is now, most useful first. */
data class ExpertTip(val message: String, val why: String, val action: QuickFix? = null, val priority: Int = 50)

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
 */
object ExpertAdvisor {
    fun advise(
        obs: SceneObservation, subject: SubjectType, lighting: LightingProfile, env: EnvironmentProfile,
        ev: Double?, current: CaptureSettings,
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
        if (st.edgeGlare > 0.03f && st.p50 < 0.5f && st.glareSide.isNotEmpty())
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

        return tips.sortedByDescending { it.priority }
    }
}
