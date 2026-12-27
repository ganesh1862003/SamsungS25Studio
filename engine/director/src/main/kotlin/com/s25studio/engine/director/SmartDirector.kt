package com.s25studio.engine.director

import com.s25studio.core.model.CameraMode
import com.s25studio.core.model.CaptureSettings
import com.s25studio.core.model.EnvironmentProfile
import com.s25studio.core.model.FocusStrategy
import com.s25studio.core.model.ImageFormat
import com.s25studio.core.model.LensFacing
import com.s25studio.core.model.LightingProfile
import com.s25studio.core.model.ManualLocks
import com.s25studio.core.model.MeteringMode
import com.s25studio.core.model.SceneObservation
import com.s25studio.core.model.ShutterFormat
import com.s25studio.core.model.SubjectType
import com.s25studio.core.model.WhiteBalance
import com.s25studio.engine.exposure.ExposureEngine
import com.s25studio.engine.preset.Conditions
import com.s25studio.engine.preset.Preset
import com.s25studio.engine.preset.PresetCategory
import com.s25studio.engine.preset.PresetEngine
import com.s25studio.engine.preset.ResolvedPreset
import kotlin.math.abs

enum class Severity { INFO, ADVICE, WARNING }

data class Recommendation(
    val key: String,
    val title: String,
    val value: String,
    val confidence: Float,
    val explanation: String,
    /** Source of the reasoning, shown to the user for transparency. */
    val source: String,
)

/** One-tap fix the viewfinder can offer next to a warning. */
enum class QuickFix(val label: String) { NIGHT_MODE("Night mode"), ZOOM_1X("Use 1x"), MATCH_LIGHT("Match light"), EXPOSE_MOON("Expose moon"),
    ZOOM_2X("Use 2x"), ZOOM_3X("Use 3x"), HDR_MODE("HDR"), EV_UP("+0.7 EV"), EV_DOWN("-0.7 EV"),
    /** Switch to the tip's [ExpertTip.mode]. */
    SWITCH_MODE("Switch mode"),
    /** Sports mode: a fast shutter and a burst for a moving subject. */
    SPORTS_MODE("Sports mode");

    /** The mode this button switches to, if it always switches to the same one. */
    val mode: CameraMode? get() = when (this) {
        NIGHT_MODE -> CameraMode.NIGHT
        HDR_MODE -> CameraMode.HDR
        SPORTS_MODE -> CameraMode.SPORTS
        else -> null
    }

    /**
     * True when tapping the button would change something: the zoom isn't there already, and the mode is another one.
     * The viewfinder shows a button only then. [zoomStops] are the lens buttons; [available] says if a mode can run.
     */
    fun usable(zoom: Float, currentMode: CameraMode, zoomStops: List<Float>, tipMode: CameraMode? = null, available: (CameraMode) -> Boolean = { true }): Boolean {
        fun zoomTo(z: Float) = abs(zoom - z) > 0.2f && zoomStops.any { abs(it - z) < 0.1f }
        fun switchTo(m: CameraMode) = m != currentMode && available(m)
        return when (this) {
            NIGHT_MODE, HDR_MODE, SPORTS_MODE -> this.mode?.let(::switchTo) == true
            SWITCH_MODE -> tipMode != null && switchTo(tipMode)
            ZOOM_1X -> zoom > 1.2f || zoom < 0.9f
            ZOOM_2X -> zoomTo(2f)
            // From below and from above: at 10x the card said "tap Use 3x" with no such button (S25, preview.44).
            ZOOM_3X -> zoomTo(3f)
            MATCH_LIGHT, EXPOSE_MOON, EV_UP, EV_DOWN -> true
        }
    }
}

data class Warning(val severity: Severity, val message: String, val fix: String?, val action: QuickFix? = null, val shake: Boolean = false)

data class CompositionTip(val message: String, val confidence: Float)

data class DirectorReport(
    val timestampMs: Long,
    val subject: Scored<SubjectType>,
    val lighting: Scored<LightingProfile>,
    val environment: Scored<EnvironmentProfile>,
    val sceneEv100: Double?,
    val preset: Preset?,
    val resolved: ResolvedPreset?,
    val recommendations: List<Recommendation>,
    val warnings: List<Warning>,
    val composition: List<CompositionTip>,
    /** Settings that would be applied by one-tap Apply (locks respected). */
    val proposed: CaptureSettings?,
    val skippedBecauseLocked: List<String>,
    /** True when the dominant scene changed since the previous stable report. */
    val sceneChanged: Boolean,
    val overallConfidence: Float,
    /** Photographer's advice for this frame, most useful first (see [ExpertAdvisor]). */
    val expert: List<ExpertTip> = emptyList(),
)

/**
 * Smart Director: turns live observations (ML labels, faces, frame statistics, camera metadata,
 * gyroscope) into explained, confidence-scored recommendations.
 *
 * Perception comes from on-device ML (ML Kit) and measured statistics; the photographic reasoning on
 * top is an explicit rule system, which keeps every recommendation explainable. Temporal smoothing
 * with hysteresis prevents flicker when the scene is ambiguous.
 */
class SmartDirector(
    private val presets: () -> List<Preset>,
    private val engine: PresetEngine,
    private val stabilityFrames: Int = 4,
) {
    companion object {
        /** Minimum overall confidence before a mode or preset is suggested. */
        const val MIN_SUGGEST_CONFIDENCE = 0.55f
        /** A learned scene must be more likely than all other scenes together. */
        const val MIN_SCENE_PROBABILITY = 0.55f
        /** Beyond this zoom the back camera is cropping its longest (3x) lens. */
        const val CROP_ZOOM = 3.5f
    }

    private var stableSubject: SubjectType? = null
    private var stableLighting: LightingProfile? = null
    private var candidateSubject: SubjectType? = null
    private var candidateLighting: LightingProfile? = null
    private var candidateCount = 0
    private val subjectEma = HashMap<SubjectType, Float>()
    private var lastObjectCenters: Map<Int, Pair<Float, Float>> = emptyMap()
    private var lastTs = 0L

    fun reset() {
        stableSubject = null; stableLighting = null; candidateSubject = null; candidateLighting = null
        candidateCount = 0; subjectEma.clear(); lastObjectCenters = emptyMap()
    }

    fun analyze(obs: SceneObservation, current: CaptureSettings, locks: ManualLocks, currentMode: CameraMode? = null): DirectorReport {
        val rawSubject = SceneClassifier.subject(obs)
        val env = SceneClassifier.environment(obs)
        val rawLighting = SceneClassifier.lighting(obs, env.value)
        val ev = SceneClassifier.sceneEv(obs)

        // EMA on subject evidence so a single noisy frame doesn't flip the scene.
        // The scene model's vote is already averaged over about a second of frames, so it needs less of this.
        val averaged = obs.sceneModel != null
        val keep = if (averaged) 0.5f else 0.7f
        subjectEma.keys.toList().forEach { subjectEma[it] = subjectEma[it]!! * keep }
        subjectEma[rawSubject.value] = (subjectEma[rawSubject.value] ?: 0f) + rawSubject.confidence * (1f - keep)
        val emaBest = subjectEma.maxBy { it.value }

        // Hysteresis: change only after N consistent frames.
        var changed = false
        if (emaBest.key != stableSubject || rawLighting.value != stableLighting) {
            if (emaBest.key == candidateSubject && rawLighting.value == candidateLighting) candidateCount++
            else { candidateSubject = emaBest.key; candidateLighting = rawLighting.value; candidateCount = 1 }
            if (candidateCount >= (if (averaged) minOf(2, stabilityFrames) else stabilityFrames) || stableSubject == null) {
                changed = stableSubject != null
                stableSubject = candidateSubject; stableLighting = candidateLighting; candidateCount = 0
            }
        } else candidateCount = 0
        val shownSubject = stableSubject ?: rawSubject.value
        val subject = if (shownSubject == rawSubject.value) rawSubject
            else Scored(shownSubject, rawSubject.confidence * 0.6f,
                listOf("Still showing ${shownSubject.label.lowercase()} from recent frames; this frame: ${rawSubject.value.label.lowercase()}") + rawSubject.evidence, rawSubject.calibrated)
        val lighting = Scored(stableLighting ?: rawLighting.value, rawLighting.confidence, rawLighting.evidence)

        // ---- Motion ----
        val shake = obs.motion?.angularVelocity ?: 0f
        val subjectSpeed = objectSpeed(obs)
        val sceneMotion = (obs.stats?.frameDifference ?: 0f) - shake * 0.02f

        // A learned confidence already says how likely the scene is; being sure of the light doesn't make
        // the scene any surer. It is put on this card's scale, where MIN_SUGGEST_CONFIDENCE is the limit.
        val conf = (if (subject.calibrated) subject.confidence + (MIN_SUGGEST_CONFIDENCE - MIN_SCENE_PROBABILITY)
            else subject.confidence * 0.5f + lighting.confidence * 0.5f).coerceIn(0f, 1f)
        // Below this the scene is a guess: show what was seen, but don't push a mode or preset.
        val preset = if (conf >= MIN_SUGGEST_CONFIDENCE) pickPreset(subject.value, lighting.value, env.value, subjectSpeed) else null
        val resolved = preset?.let {
            engine.resolve(it, Conditions(lighting.value, env.value, ev, onTripod = obs.motion?.onTripod == true, shakeRadS = obs.motion?.angularVelocity ?: 0f))
        }

        val recs = mutableListOf<Recommendation>()
        val warnings = mutableListOf<Warning>()
        val tips = mutableListOf<CompositionTip>()

        if (resolved != null) {
            val r = resolved
            recs += Recommendation("mode", "Mode", r.mode.title, conf,
                "Detected ${subject.value.label.lowercase()} in ${lighting.value.label.lowercase()}; ${r.mode.blurb}", "Rule engine over ML labels + metadata")
            recs += Recommendation("preset", "Preset", r.preset.name, conf, r.preset.description, "Adaptive preset library")
            r.lens?.let { recs += Recommendation("lens", "Lens", "${it.targetEquivMm.toInt()}mm eq · ${"%.1f".format(it.zoomRatio)}x", conf, it.note + " " + r.preset.lens.rationale, "Lens Manager (runtime capabilities)") }
            val c = r.capture
            val cIso = c.iso; val cShutter = c.shutterNs
            if (cIso != null && cShutter != null) {
                recs += Recommendation("iso", "ISO", cIso.toString(), conf * 0.9f, "Lowest ISO that still allows ${ShutterFormat.format(cShutter)} for this subject.", "Exposure Engine")
                recs += Recommendation("shutter", "Shutter", ShutterFormat.format(cShutter), conf * 0.9f, shutterReason(r.preset, subjectSpeed), "Exposure Engine")
            } else {
                recs += Recommendation("ev", "Exposure comp.", "%+.1f EV".format(c.exposureCompensationEv), conf * 0.8f,
                    "Auto exposure with bias suited to ${lighting.value.label.lowercase()}.", "Preset adaptation")
            }
            recs += Recommendation("wb", "White balance", when (val wb = c.whiteBalance) { is WhiteBalance.Kelvin -> "${wb.kelvin}K"; is WhiteBalance.Preset -> wb.mode.name; WhiteBalance.Auto -> "Auto" },
                lighting.confidence, r.preset.adaptations[lighting.value]?.advice?.takeIf { it.isNotBlank() } ?: "Auto white balance is reliable here.", "Preset adaptation")
            recs += Recommendation("focus", "Focus", focusLabel(c.focus), conf, focusReason(c.focus, obs), "Rule engine")
            recs += Recommendation("metering", "Metering", c.metering.label, conf, meteringReason(c.metering), "Rule engine")
            recs += Recommendation("look", "Look", "${c.look.code} ${(c.lookIntensity * 100).toInt()}%", conf, "Signature look matched to ${r.preset.category.title}.", "Preset library")
            recs += Recommendation("format", "Format", c.format.label, 0.8f, formatReason(c.format, lighting.value), "Rule engine")
        }

        // ---- Risks from real measurements ----
        val st = obs.stats
        val lens = obs.activeLens
        if (st != null) {
            // Plain words, and always a way out (S25, 25 Dec: a child by a bright window got
            // "22% of the frame is clipped white." with no button).
            if (st.highlightClipFraction > 0.04f) {
                val pct = (st.highlightClipFraction * 100).toInt()
                val people = obs.faces.isNotEmpty() || subject.value in setOf(SubjectType.PERSON, SubjectType.GROUP)
                warnings += if (people || st.highlightClipFraction > 0.1f)
                    Warning(Severity.WARNING,
                        if (people) "Bright background: $pct% of the picture is washed out to white behind your subject."
                        else "$pct% of the picture is washed out to white.",
                        "Auto takes 3 exposures and merges them to keep the bright parts (or tap HDR). Darker exposure would make faces too dark.",
                        QuickFix.HDR_MODE)
                else Warning(Severity.WARNING, "$pct% of the picture is washed out to white.",
                    "Tap to lower exposure by 0.7 EV and keep detail in the bright parts.", QuickFix.EV_DOWN)
            }
            else if (st.highlightClipFraction > 0.01f) warnings += Warning(Severity.ADVICE, "Small bright areas are washed out.", "Try -0.3 EV, or turn on zebra stripes to see them.")
            if (st.shadowClipFraction > 0.15f && st.highlightClipFraction < 0.01f) warnings += Warning(Severity.ADVICE,
                "Shadows are crushed (%.0f%% pure black).".format(st.shadowClipFraction * 100), "Raise exposure +0.3 to +0.7 EV.")
            if (st.noiseSigma > 0.025f || (obs.sensor.iso ?: 0) >= 3200) warnings += Warning(Severity.ADVICE,
                "High noise risk (ISO ${obs.sensor.iso ?: "?"}).", if (lighting.value in listOf(LightingProfile.NIGHT, LightingProfile.LOW_LIGHT)) "Night mode stacks frames to cut noise." else "Add light or steady the phone for a lower ISO.")
            if (st.sharpness < 0.08f && st.meanLuma > 0.08f) warnings += Warning(Severity.ADVICE, "The scene looks soft.", "Tap to focus on the subject, or check the lens is clean.")
        }
        // Very dark: point to the modes that actually help, whatever the subject confidence.
        // Only when the camera is actually struggling: at EV 2.7 the S25 still gave a clean, bright
        // preview at ISO 2019, 1/33 s, and the warning was just noise.
        val screen = subject.value == SubjectType.SCREEN
        val struggling = !screen && ev != null && ev < 3.0 && (ev < 1.0 || (obs.sensor.iso ?: 0) >= 3200 || (obs.stats?.meanLuma ?: 0f) < 0.18f)
        if (struggling) {
            warnings += Warning(Severity.WARNING, "Very dark: use Night mode for a brighter, cleaner photo.",
                "Scene EV100 %.1f. Night mode stacks frames; HDR brackets don't help in the dark.".format(ev), QuickFix.NIGHT_MODE)
            if (obs.zoomRatio > 1.2f) warnings += Warning(Severity.ADVICE, "Zoomed to %.1fx in the dark.".format(obs.zoomRatio),
                "Use 1x: the main camera gathers the most light. Crop afterwards if needed.", QuickFix.ZOOM_1X)
        }
        // Manual exposure that no longer fits the light (S25, 2026-12-23: Pro Manual kept ISO 99, 1/125 s
        // in a dim restaurant at EV 4.7, about 4 stops under, with no hint). The metered EV comes from
        // the frame's brightness, so the gap to the EV the settings expose for is the error in stops.
        val metered = obs.meteredEv100
        val sIso = obs.sensor.iso; val sT = obs.sensor.exposureNs; val sN = obs.sensor.apertureF ?: lens?.apertures?.firstOrNull()
        // A small, very bright subject in a dark frame (the moon): the average brightness meters the
        // dark sky, so "too dark" advice would blow the moon out further (S25, 3x at 1:06 am: ISO 937,
        // 1/33 s, the moon a white disc, and the card said 3 stops too dark). Expose for the moon instead.
        val st2 = obs.stats
        val smallBright = st2 != null && st2.highlightClipFraction in 0.00002f..0.03f && st2.p50 < 0.3f &&
            (st2.brightSpotX < 0f || st2.brightSpotBox <= 0.03f)
        if (current.iso != null && current.shutterNs != null && smallBright) {
            val moon = subject.value == SubjectType.NIGHT_SKY || obs.labels.any { it.confidence >= 0.4f && it.text.equals("moon", ignoreCase = true) }
            warnings.add(0, Warning(Severity.WARNING, if (moon) "The moon is blown out: this exposure is set for the dark sky." else "A small bright light is blown out at this exposure.",
                "Tap Expose moon for base ISO and a fast shutter that keep its detail; the sky goes dark, as it should.", QuickFix.EXPOSE_MOON))
        } else if (current.iso != null && current.shutterNs != null && metered != null && sIso != null && sT != null && sN != null) {
            val off = ExposureEngine.sceneEv100FromReadout(sN, sT, sIso) - metered
            if (off > 1.5) warnings.add(0, Warning(Severity.WARNING, "Manual exposure is about %.0f stops too dark for this light.".format(off),
                "Tap Match light to set ISO and shutter for this scene, or switch to Auto Scene.", QuickFix.MATCH_LIGHT))
            else if (off < -1.5) warnings.add(0, Warning(Severity.WARNING, "Manual exposure is about %.0f stops too bright for this light.".format(-off),
                "Tap Match light to set ISO and shutter for this scene.", QuickFix.MATCH_LIGHT))
        }
        val exposureNs = obs.sensor.exposureNs
        if (lens != null && exposureNs != null && shake > 0f) {
            val blurPx = ExposureEngine.shakeBlurPixels(shake.toDouble(), exposureNs / 1e9, lens, obs.zoomRatio, 4000) /
                (if (lens.opticalStabilization) 4.0 else 1.0)
            // Night mode only helps when it is actually dark. In decent light the fix is a faster shutter
            // at a higher ISO (S25 front camera, bright food court: ISO 47 at 1/33 s was offered Night mode).
            // A screen is a moving picture: merging frames would smear it.
            val dark = ev != null && ev < 5.0 && subject.value != SubjectType.SCREEN
            // The card shows only the message, so the remedy is in it, in plain words.
            // Past the longest lens the picture is a crop: every tremor is magnified and the noise with it
            // (S25, 25 Dec: 10x of a person in a dim room, ISO 3193, offered Night mode). The lens itself
            // is the first fix: at 3x the same shake blurs about three times less, with no crop.
            val crop = obs.zoomRatio > CROP_ZOOM && lens.facing == LensFacing.BACK
            if (blurPx > 3.0 && crop) warnings += Warning(Severity.WARNING,
                "At %.0fx the picture is a crop, so every shake shows: tap Use 3x and step closer for a sharp photo.".format(obs.zoomRatio),
                "At ${ShutterFormat.format(exposureNs)} the shake would smear the picture by about ${blurPx.toInt()} pixels; at 3x it is about %.0f.".format(blurPx * 3.0 / obs.zoomRatio),
                QuickFix.ZOOM_3X, shake = true)
            else if (blurPx > 3.0) warnings += Warning(Severity.WARNING,
                if (dark && obs.motion?.onTripod != true) "The phone is moving too much for this light: tap Night mode for a sharp photo."
                else "The phone is moving enough to blur this photo: hold it steady, or brace your arms.",
                "At ${ShutterFormat.format(exposureNs)} the shake would smear the picture by about ${blurPx.toInt()} pixels. " +
                    if (dark) "Night mode takes several short frames and merges them." else "A faster shutter (1/125 s) at a higher ISO also helps.",
                QuickFix.NIGHT_MODE.takeIf { dark && obs.motion?.onTripod != true }, shake = true)
            else if (blurPx > 1.5) warnings += Warning(Severity.ADVICE, "A little shake could soften this photo: hold steady as you press.", "Exhale and press gently, or use the 2 s timer.", shake = true)
        }
        if (subjectSpeed > 0.15f && exposureNs != null && exposureNs > 4_000_000L) warnings += Warning(Severity.WARNING,
            "Your subject is moving and may blur: Sports mode freezes it.", "At ${ShutterFormat.format(exposureNs)} the subject moves during the shot; Sports mode uses 1/500 s or faster and a burst.",
            QuickFix.SPORTS_MODE)
        if (sceneMotion > 0.08f && subjectSpeed == 0f) warnings += Warning(Severity.INFO, "The scene is changing quickly.", "Burst mode improves the odds of a sharp frame.")

        // Advice to use the mode that is already on: only holding still is left to say, the rest is done.
        warnings.replaceAll { w -> if (w.shake && w.action == QuickFix.NIGHT_MODE && currentMode == CameraMode.NIGHT)
            w.copy(message = "The phone is moving: hold it steady, or brace your arms, until all frames are taken.", action = null) else w }
        warnings.removeAll { w -> currentMode != null && w.action?.mode == currentMode }

        // ---- Composition ----
        compose(obs, subject.value, tips)

        // ---- One-tap apply proposal respecting manual locks ----
        val (proposed, skipped) = resolved?.let { applyLocks(it.capture, current, locks) } ?: (null to emptyList())

        lastTs = obs.timestampMs
        val expert = (listOfNotNull(ModeFit.tip(currentMode, obs, subject.value, conf)) +
            runCatching { ExpertAdvisor.advise(obs, subject.value, lighting.value, env.value, ev, current, subjectSpeed, currentMode) }.getOrDefault(emptyList()))
            // The manual-exposure moon warning above already offers the same fix.
            .filterNot { t -> warnings.any { it.action != null && it.action == t.action } }
        return DirectorReport(obs.timestampMs, subject, lighting, env, ev, preset, resolved, recs, warnings, tips, proposed, skipped, changed, conf, expert)
    }

    private fun clipFixEv(fraction: Float) = (0.3f + fraction * 6f).coerceAtMost(2f)

    private fun objectSpeed(obs: SceneObservation): Float {
        val now = obs.objects.mapNotNull { o -> o.trackingId?.let { it to (o.centerX to o.centerY) } }.toMap()
        val dt = ((obs.timestampMs - lastTs).coerceAtLeast(1)) / 1000f
        var maxSpeed = 0f
        for ((id, c) in now) {
            val p = lastObjectCenters[id] ?: continue
            val d = kotlin.math.sqrt((c.first - p.first) * (c.first - p.first) + (c.second - p.second) * (c.second - p.second))
            maxSpeed = maxOf(maxSpeed, d / dt) // frame-widths per second
        }
        lastObjectCenters = now
        return if (dt > 2f) 0f else maxSpeed
    }

    /** Score presets by subject, lighting, environment and motion fit. */
    private fun pickPreset(subject: SubjectType, light: LightingProfile, env: EnvironmentProfile, speed: Float): Preset? {
        val all = presets()
        val preferredCats = when (subject) {
            SubjectType.PERSON -> listOf(PresetCategory.PORTRAIT, PresetCategory.FASHION)
            SubjectType.GROUP -> listOf(PresetCategory.PORTRAIT, PresetCategory.WEDDING)
            SubjectType.EVENT -> listOf(PresetCategory.WEDDING)
            SubjectType.FOOD, SubjectType.DRINK -> listOf(PresetCategory.FOOD)
            SubjectType.PRODUCT, SubjectType.TEXT_DOCUMENT -> listOf(PresetCategory.PRODUCT)
            SubjectType.ANIMAL, SubjectType.BIRD, SubjectType.PET, SubjectType.PLANT -> listOf(PresetCategory.WILDLIFE, PresetCategory.MACRO_CREATIVE)
            SubjectType.SPORT, SubjectType.VEHICLE -> listOf(PresetCategory.SPORTS)
            SubjectType.BUILDING, SubjectType.INTERIOR -> listOf(PresetCategory.ARCHITECTURE)
            SubjectType.CITYSCAPE -> if (light in setOf(LightingProfile.NIGHT, LightingProfile.BLUE_HOUR)) listOf(PresetCategory.NIGHT_ASTRO, PresetCategory.ARCHITECTURE) else listOf(PresetCategory.ARCHITECTURE, PresetCategory.TRAVEL_LANDSCAPE)
            SubjectType.STREET -> listOf(PresetCategory.STREET)
            SubjectType.LANDSCAPE, SubjectType.WATER, SubjectType.SNOW, SubjectType.SKY -> listOf(PresetCategory.TRAVEL_LANDSCAPE)
            SubjectType.NIGHT_SKY, SubjectType.FIREWORKS -> listOf(PresetCategory.NIGHT_ASTRO)
            // A picture on a screen gets no genre preset: the person on it isn't posing for us.
            SubjectType.SCREEN -> return null
            SubjectType.GENERAL -> if (light in setOf(LightingProfile.NIGHT, LightingProfile.LOW_LIGHT)) listOf(PresetCategory.NIGHT_ASTRO) else listOf(PresetCategory.TRAVEL_LANDSCAPE, PresetCategory.STREET)
        }
        return all.maxByOrNull { p ->
            var s = 0f
            val ci = preferredCats.indexOf(p.category)
            if (ci >= 0) s += 3f - ci
            if (p.subject == subject) s += 2f
            if (p.lighting == light) s += 1.5f
            if (p.environment == env) s += 0.5f
            if (speed > 0.15f && (p.capture.maxShutterS ?: 1.0) <= 1.0 / 500) s += 1.5f
            if (speed < 0.05f && p.capture.drive == com.s25studio.core.model.DriveMode.BURST && subject !in setOf(SubjectType.BIRD, SubjectType.SPORT)) s -= 0.5f
            // Night-only presets should not win in daylight.
            if (p.lighting == LightingProfile.NIGHT && light !in setOf(LightingProfile.NIGHT, LightingProfile.LOW_LIGHT, LightingProfile.BLUE_HOUR)) s -= 3f
            if (p.capture.tripod) s -= 0.75f
            if (p.favourite) s += 0.5f
            s
        }
    }

    private fun shutterReason(p: Preset, speed: Float): String = when {
        speed > 0.15f -> "Subject is moving; a fast shutter freezes it."
        p.capture.minShutterS != null -> "Deliberately slow shutter for motion blur."
        p.capture.maxShutterS != null -> "Fast enough for ${p.subject.label.lowercase()} (limit 1/${(1 / p.capture.maxShutterS!!).toInt()} s)."
        else -> "Longest handheld-safe shutter to keep ISO low."
    }

    private fun focusLabel(f: FocusStrategy) = when (f) {
        FocusStrategy.Continuous -> "Continuous AF"; FocusStrategy.Single -> "Single AF"; FocusStrategy.SubjectTracking -> "Subject tracking"
        is FocusStrategy.Manual -> "Manual %.1f D".format(f.diopters); FocusStrategy.Hyperfocal -> "Hyperfocal"; FocusStrategy.Infinity -> "Infinity"
    }

    private fun focusReason(f: FocusStrategy, obs: SceneObservation) = when (f) {
        FocusStrategy.SubjectTracking -> if (obs.faces.isNotEmpty()) "Faces detected: focus follows the nearest face." else "Tracks the main subject as it moves."
        FocusStrategy.Hyperfocal -> "Everything from a couple of metres to infinity stays sharp."
        FocusStrategy.Infinity -> "Distant subject: lock focus at infinity."
        FocusStrategy.Single -> "Static subject: lock focus once for precision."
        is FocusStrategy.Manual -> "Close-up: manual focus with peaking is most precise."
        FocusStrategy.Continuous -> "General scene: continuous autofocus."
    }

    private fun meteringReason(m: MeteringMode) = when (m) {
        MeteringMode.SPOT -> "Meter the subject only; background brightness is ignored."
        MeteringMode.CENTER_WEIGHTED -> "Prioritises the centre where the subject is."
        MeteringMode.MATRIX -> "Balanced exposure across the whole frame."
    }

    private fun formatReason(f: ImageFormat, l: LightingProfile) = when {
        f.needsRaw -> "RAW keeps maximum latitude for ${l.label.lowercase()}."
        else -> "High-quality JPEG with the selected look applied."
    }

    private fun compose(obs: SceneObservation, subject: SubjectType, tips: MutableList<CompositionTip>) {
        obs.motion?.let { m ->
            if (abs(m.rollDegrees) in 1.5f..12f && subject in setOf(SubjectType.LANDSCAPE, SubjectType.WATER, SubjectType.BUILDING, SubjectType.CITYSCAPE, SubjectType.SKY, SubjectType.INTERIOR))
                tips += CompositionTip("Horizon is tilted %.1f°. Level the phone.".format(m.rollDegrees), 0.9f)
            if (subject == SubjectType.BUILDING && abs(m.pitchDegrees) > 12f)
                tips += CompositionTip("Tilting up causes converging verticals; step back or fix with Perspective later.", 0.7f)
        }
        val main = obs.faces.maxByOrNull { it.area }?.let { Triple((it.left + it.right) / 2, (it.top + it.bottom) / 2, it.area) }
            ?: obs.objects.maxByOrNull { it.area }?.let { Triple(it.centerX, it.centerY, it.area) }
        if (main != null) {
            val (cx, cy, area) = main
            if (area < 0.015f && subject != SubjectType.LANDSCAPE) tips += CompositionTip("Subject is small in the frame; zoom in or move closer.", 0.6f)
            if (cx < 0.08f || cx > 0.92f || cy < 0.06f || cy > 0.94f) tips += CompositionTip("Subject is at the edge; give it some space.", 0.7f)
            val thirds = listOf(1f / 3, 2f / 3)
            val nearThird = thirds.any { abs(cx - it) < 0.07f }
            if (!nearThird && abs(cx - 0.5f) > 0.08f && area < 0.25f) tips += CompositionTip("Place the subject on a thirds line for balance.", 0.4f)
        }
        obs.faces.maxByOrNull { it.area }?.let { f ->
            if (f.top < 0.03f) tips += CompositionTip("Too tight above the head; tilt down slightly.", 0.6f)
            if ((f.eyesOpen ?: 1f) < 0.3f) tips += CompositionTip("Eyes may be closed; use burst.", 0.5f)
        }
    }

    /** Merge recommended settings into current ones, leaving locked fields untouched. */
    fun applyLocks(rec: CaptureSettings, cur: CaptureSettings, locks: ManualLocks): Pair<CaptureSettings, List<String>> {
        val skipped = mutableListOf<String>()
        fun <T> pick(locked: Boolean, name: String, recV: T, curV: T): T { if (locked && recV != curV) skipped += name; return if (locked) curV else recV }
        val out = rec.copy(
            iso = pick(locks.iso, "ISO", rec.iso, cur.iso),
            shutterNs = pick(locks.shutter, "Shutter", rec.shutterNs, cur.shutterNs),
            exposureCompensationEv = pick(locks.ev, "Exposure compensation", rec.exposureCompensationEv, cur.exposureCompensationEv),
            whiteBalance = pick(locks.whiteBalance, "White balance", rec.whiteBalance, cur.whiteBalance),
            focus = pick(locks.focus, "Focus", rec.focus, cur.focus),
            metering = pick(locks.metering, "Metering", rec.metering, cur.metering),
            format = pick(locks.format, "Format", rec.format, cur.format),
            zoomRatio = pick(locks.lens, "Lens / zoom", rec.zoomRatio, cur.zoomRatio),
            look = pick(locks.look, "Look", rec.look, cur.look),
            lookIntensity = pick(locks.look, "Look intensity", rec.lookIntensity, cur.lookIntensity),
        )
        // If only one of ISO/shutter is locked, fall back to auto for the other to keep exposure correct.
        val fixed = if (locks.iso != locks.shutter && (out.iso == null) != (out.shutterNs == null)) out.copy(iso = cur.iso, shutterNs = cur.shutterNs) else out
        return fixed to skipped.distinct()
    }

    /** Mode-level guidance for the mode picker. */
    fun modeHint(mode: CameraMode): String = mode.blurb
}
