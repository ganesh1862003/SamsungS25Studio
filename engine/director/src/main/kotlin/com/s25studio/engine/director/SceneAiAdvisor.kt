package com.s25studio.engine.director

import com.s25studio.core.model.SceneAiHint
import com.s25studio.core.model.SubjectType

/**
 * When to ask the on-phone language model (Gemini Nano, or another local model) what the scene is,
 * how to ask, and how to read its answer.
 *
 * The real-time models (ML Kit labels, ImageNet, faces, segmentation) run several times a second and
 * stay in charge. A language model takes about a second or more, Android limits how much each app may
 * use it (battery quota), and it only works while the app is on screen. So it is asked rarely: only
 * when the view has been steady for a moment and the real-time models are unsure, at most every
 * [minIntervalMs], and never again soon after Android said no. Its answer must name one of the app's
 * own scenes; anything else is thrown away. The answer is one more piece of evidence for
 * [SceneClassifier]; exposure, focus and shutter always stay with the real-time code.
 */
class SceneAiAdvisor(
    private val minIntervalMs: Long = 20_000,
    private val steadyMs: Long = 1_200,
    /** How long an answer is trusted for the same (steady) view; the camera drops it at once when the phone swings away. */
    val freshMs: Long = 60_000,
    /** While the shown scene rests on the model's answer, it is checked again this often, before it goes stale. */
    private val confirmIntervalMs: Long = 45_000,
) {
    enum class Failure { BUSY, QUOTA, BACKGROUND, UNUSABLE_ANSWER, TIMEOUT, OTHER }

    private var lastAskMs = Long.MIN_VALUE / 2
    private var blockedUntilMs = Long.MIN_VALUE / 2
    private var busyStreak = 0
    private var steadySinceMs: Long? = null
    var inFlight = false
        private set
    /** Why the model isn't being asked right now, for the photo's record and the self-test; null when it may be. */
    var lastSkip: String? = null
        private set

    /** Call for every director frame; true when the model should be asked about this frame. */
    @Synchronized
    fun shouldAsk(nowMs: Long, available: Boolean, subject: SubjectType, confidence: Float, angularVelocity: Float?, frameDifference: Float?,
                  /** The shown scene rests on the model's last answer (so its confidence is the model's, not the scene models'). */
                  aiBacked: Boolean = false): Boolean {
        val steady = (angularVelocity ?: 0f) < STEADY_RAD_S && (frameDifference ?: 0f) < STEADY_DIFF
        steadySinceMs = if (steady) steadySinceMs ?: nowMs else null
        lastSkip = when {
            !available -> "model not available on this phone"
            inFlight -> "waiting for the last answer"
            nowMs < blockedUntilMs -> "paused after Android said no (${(blockedUntilMs - nowMs) / 1000} s left)"
            nowMs - lastAskMs < (if (aiBacked) confirmIntervalMs else minIntervalMs) -> "asked ${(nowMs - lastAskMs) / 1000} s ago"
            !steady || nowMs - (steadySinceMs ?: nowMs) < steadyMs -> "view not steady"
            !aiBacked && confidence >= SURE && subject != SubjectType.GENERAL -> "scene models are sure"
            else -> null
        }
        return lastSkip == null
    }

    @Synchronized
    fun started(nowMs: Long) { inFlight = true; lastAskMs = nowMs }

    /** Reads the model's [answer]; null (and counted as a failure) when it doesn't follow the format. */
    @Synchronized
    fun finished(nowMs: Long, answer: String, model: String): SceneAiHint? {
        inFlight = false
        val hint = parse(answer, model, nowMs)
        if (hint == null) failed(nowMs, Failure.UNUSABLE_ANSWER) else busyStreak = 0
        return hint
    }

    @Synchronized
    fun failed(nowMs: Long, why: Failure) {
        inFlight = false
        blockedUntilMs = nowMs + when (why) {
            // Google: retry BUSY with backoff; pause an hour after the battery quota.
            Failure.BUSY -> (10_000L shl busyStreak.coerceAtMost(5)).also { busyStreak++ }
            Failure.QUOTA -> 3_600_000L
            Failure.BACKGROUND -> 5_000L
            Failure.TIMEOUT -> 60_000L
            Failure.UNUSABLE_ANSWER -> 30_000L
            Failure.OTHER -> 120_000L
        }
    }

    companion object {
        /** Below this the real-time models count as unsure. */
        const val SURE = 0.6f
        const val STEADY_RAD_S = 0.08f
        const val STEADY_DIFF = 0.04f

        /** The scenes the model may choose from: the app's own list, so its answer maps to presets and tips. */
        val choices: List<SubjectType> = SubjectType.entries.toList()

        /**
         * The question. [seen] is what the real-time models found (labels, faces), so the model can
         * correct them rather than start from nothing.
         */
        fun prompt(seen: String, evDescription: String, faces: String? = null): String = buildString {
            append("You help a camera app pick settings. Look at this camera view and decide what the main subject of the photo is: ")
            append("the thing the photographer is pointing the camera at, not everything that is visible.\n")
            append("Choose exactly one scene from this list: ")
            append(choices.joinToString(", ") { it.name })
            append(".\nNotes: SCREEN means a cinema screen, TV, monitor or projection showing a picture; people shown on a screen or poster are SCREEN, not PERSON. ")
            append("If a person is clearly in view near the middle, the photo is of them (PERSON, or GROUP for three or more), even while they eat, drink or hold something; ")
            append("FOOD or DRINK only when the dish or glass fills the view and people are absent or at the edges. GENERAL means none of the others fits.\n")
            if (faces != null) append("The face detector found: ").append(faces).append(".\n")
            append("The camera's own detectors saw: ").append(seen.ifBlank { "nothing confident" }).append(". Light: ").append(evDescription).append(".\n")
            append("Answer in exactly three lines and nothing else:\nSCENE: <one name from the list>\nCONFIDENCE: <0 to 100>\nWHY: <at most 12 words>")
        }

        private val sceneRe = Regex("""(?im)^\W*scene\W*[:=]\s*\**\s*([A-Za-z_ ]+?)\s*\**\s*$""")
        private val confRe = Regex("""(?im)^\W*confidence\W*[:=]\s*(\d{1,3})""")
        private val whyRe = Regex("""(?im)^\W*why\W*[:=]\s*(.+)$""")

        /** Strict reading: an unknown scene name, or no scene line, gives null rather than a guess. */
        fun parse(answer: String, model: String, nowMs: Long = 0L): SceneAiHint? {
            val name = sceneRe.find(answer)?.groupValues?.get(1)?.trim()?.uppercase()?.replace(' ', '_') ?: return null
            val subject = choices.firstOrNull { it.name == name } ?: return null
            val conf = (confRe.find(answer)?.groupValues?.get(1)?.toIntOrNull() ?: 50).coerceIn(0, 100) / 100f
            val why = whyRe.find(answer)?.groupValues?.get(1)?.trim()?.take(120).orEmpty().ifBlank { "no reason given" }
            return SceneAiHint(subject, conf, why, model, nowMs)
        }
    }
}
