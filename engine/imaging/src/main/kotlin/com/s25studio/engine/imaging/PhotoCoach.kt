package com.s25studio.engine.imaging

import com.s25studio.core.model.FrameStats
import com.s25studio.engine.color.GlobalGrade
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Everything the language model is allowed to change in the editor. The model never touches the
 * recipe itself: it names one of these controls and an amount, and the app checks and applies it.
 */
enum class CoachControl(
    val key: String, val label: String, val hint: String,
    /** Other words a small model uses for the same control. */
    val aliases: Set<String> = emptySet(),
    /** True when it can be limited to the subject, background or sky. */
    val areas: Boolean = false,
    /** Controls with no negative side: asking for less only takes back what was added. */
    val min: Int = -100,
) {
    EXPOSURE("exposure", "Exposure", "brighter or darker", setOf("brightness"), areas = true),
    CONTRAST("contrast", "Contrast", "punchier or flatter", areas = true),
    HIGHLIGHTS("highlights", "Highlights", "bright parts; negative recovers them", areas = true),
    SHADOWS("shadows", "Shadows", "dark parts; positive opens them", areas = true),
    WARMTH("warmth", "Warmth", "positive is warmer, negative is cooler", setOf("temperature", "white balance"), areas = true),
    VIBRANCE("vibrance", "Vibrance", "muted colours only, safe for skin", areas = true),
    SATURATION("saturation", "Saturation", "all colours; -100 is black and white", areas = true),
    CLARITY("clarity", "Clarity", "local contrast"),
    SHARPENING("sharpening", "Sharpening", "0 to 100", setOf("sharpness"), min = 0),
    NOISE("noise_reduction", "Noise reduction", "0 to 100", setOf("denoise"), min = 0),
    DEHAZE("dehaze", "Dehaze", "positive cuts haze"),
    BLUR("background_blur", "Background blur", "0 to 100", setOf("blur", "lens blur"), min = 0),
    VIGNETTE("vignette", "Vignette", "0 to 100, darkens the edges", min = 0),
    GRAIN("grain", "Grain", "0 to 100, film grain", min = 0),
    ;

    companion object {
        fun find(word: String): CoachControl? {
            val w = word.trim().lowercase().replace('_', ' ').replace('-', ' ')
            return entries.firstOrNull { c -> w == c.key.replace('_', ' ') || w in c.aliases }
        }
    }
}

/** One change the coach proposes or the person asked for. [amount] is relative to the photo as it is now. */
data class CoachEdit(val control: CoachControl, val area: ApplyTarget, val amount: Int, val why: String = "") {
    /** "Sky: warmth +30". */
    val label: String get() {
        val n = "%+d".format(amount)
        return if (area == ApplyTarget.WHOLE) "${control.label} $n" else "${area.label}: ${control.label.lowercase()} $n"
    }

    fun applyTo(r: EditRecipe): EditRecipe {
        val a = amount / 100f
        fun unit(v: Float) = v.coerceIn(-1f, 1f)
        fun pos(v: Float) = v.coerceIn(0f, 1f)
        fun grade(f: (GlobalGrade) -> GlobalGrade) = ApplyTarget.withGrade(r, area, f)
        return when (control) {
            CoachControl.EXPOSURE -> grade { it.copy(exposureEv = (it.exposureEv + a * MAX_EV).coerceIn(-3f, 3f)) }
            CoachControl.CONTRAST -> grade { it.copy(contrast = unit(it.contrast + a)) }
            CoachControl.HIGHLIGHTS -> grade { it.copy(highlights = unit(it.highlights + a)) }
            CoachControl.SHADOWS -> grade { it.copy(shadows = unit(it.shadows + a)) }
            CoachControl.WARMTH -> grade { it.copy(temperature = (it.temperature + a * MAX_WARMTH).coerceIn(-60f, 60f)) }
            CoachControl.VIBRANCE -> grade { it.copy(vibrance = unit(it.vibrance + a)) }
            CoachControl.SATURATION -> grade { it.copy(saturation = unit(it.saturation + a)) }
            CoachControl.CLARITY -> r.copy(detail = r.detail.copy(clarity = unit(r.detail.clarity + a)))
            CoachControl.SHARPENING -> r.copy(detail = r.detail.copy(sharpening = pos(r.detail.sharpening + a)))
            CoachControl.NOISE -> r.copy(detail = r.detail.copy(noiseReduction = pos(r.detail.noiseReduction + a)))
            CoachControl.DEHAZE -> r.copy(effects = r.effects.copy(dehaze = unit(r.effects.dehaze + a)))
            // The depth model works for any subject; the person mask would miss food, pets and objects.
            CoachControl.BLUR -> r.copy(lensBlur = r.lensBlur.copy(amount = pos(r.lensBlur.amount + a),
                focus = if (r.lensBlur.active) r.lensBlur.focus else FocusArea.DEPTH))
            // The editor's vignette slider darkens towards -1.
            CoachControl.VIGNETTE -> r.copy(effects = r.effects.copy(vignette = unit(r.effects.vignette - a)))
            CoachControl.GRAIN -> r.copy(effects = r.effects.copy(grain = pos(r.effects.grain + a)))
        }
    }

    private companion object { const val MAX_EV = 1.5f; const val MAX_WARMTH = 40f }
}

/** What the coach said about a photo. */
data class CoachAdvice(val good: String?, val tips: List<String>, val edits: List<CoachEdit>) {
    val isEmpty get() = good == null && tips.isEmpty() && edits.isEmpty()
}

/** The model's reading of a typed request: the edits, or why it can't be done. */
data class CoachReply(val edits: List<CoachEdit>, val refusal: String?)

/** Prompts for the on-phone language model, and strict readers for what it answers. */
object PhotoCoach {
    const val MAX_REQUEST = 200
    private const val MAX_TIPS = 2
    private const val MAX_EDITS = 3
    private const val MAX_REQUEST_EDITS = 5
    private const val MAX_TEXT = 220

    private val controls = CoachControl.entries.joinToString("\n") { "- ${it.key}: ${it.hint}" }
    private val areaRule = "Area is whole, subject (people only), background or sky. Use an area other than whole only with " +
        CoachControl.entries.filter { it.areas }.joinToString(", ") { it.key } + "."

    /** Measurements the model can't make reliably itself, in plain words. */
    fun facts(stats: FrameStats, summary: String): List<String> = buildList {
        val line = summary.lineSequence().firstOrNull()?.removePrefix("Camera used: ")?.trim().orEmpty()
        if (line.isNotEmpty() && line != "Imported") add("Camera settings: ${line.take(120)}")
        add("Average brightness: ${(stats.meanLuma * 100).roundToInt()} out of 100")
        add("Pure white with no detail: ${percent(stats.highlightClipFraction)} of the photo")
        add("Pure black with no detail: ${percent(stats.shadowClipFraction)} of the photo")
    }

    private fun percent(f: Float) = if (f > 0f && f < 0.01f) "under 1%" else "${(f * 100).roundToInt()}%"

    fun coachPrompt(facts: List<String>): String = """
You are a friendly photography coach. Look at the photo and help the person take a better one.

## Measured by the app (trust these numbers)
${facts.joinToString("\n") { "- $it" }}

## Controls you can suggest
$controls
$areaRule

## Rules
- Talk about what is really in this photo. Do not guess names of people.
- Be specific and kind. One short sentence per line, plain words.
- If the photo is already good, suggest fewer edits.
- Amounts are changes from -100 to 100. Most good edits are between 10 and 40.

## Answer with only these lines
GOOD: what works in this photo
TIP: what to do differently when taking the next shot
TIP: a second tip, only if it matters
EDIT: control | area | amount | why
(up to $MAX_EDITS EDIT lines)

## Example of the format
GOOD: The window light shapes the face nicely.
TIP: Step left so the pole is not behind the head.
EDIT: shadows | whole | +25 | opens the dark jacket
""".trim()

    fun editPrompt(request: String): String = """
Turn the person's request about this photo into edits.

## Controls
$controls
$areaRule

## Rules
- Use only the controls above, and as few as possible.
- Amounts are changes from -100 to 100. "A bit" is about 15, normal is about 30, "a lot" is about 60.
- If the request needs something else, such as removing or adding an object, answer: NO: short reason

## Answer with only these lines
EDIT: control | area | amount

## Examples
Request: make the sky warmer
EDIT: warmth | sky | +30
Request: black and white, a lot of contrast
EDIT: saturation | whole | -100
EDIT: contrast | whole | +60

## Request
${cleanRequest(request)}
""".trim()

    /** One line, so typed text can't add sections to the prompt. */
    fun cleanRequest(s: String) = s.replace(Regex("\\s+"), " ").replace("#", "").trim().take(MAX_REQUEST)

    /** Reads the coach's answer. Lines it doesn't recognise are dropped, never shown or applied. */
    fun parseAdvice(answer: String, stats: FrameStats): CoachAdvice {
        var good: String? = null
        val tips = ArrayList<String>()
        for ((tag, text) in tagged(answer)) when (tag) {
            "GOOD" -> if (good == null) good = clean(text)
            "TIP" -> clean(text)?.let { if (tips.size < MAX_TIPS && it !in tips) tips += it }
        }
        return CoachAdvice(good, tips, edits(answer).filter { plausible(it, stats) }.take(MAX_EDITS))
    }

    fun parseEdits(answer: String): CoachReply {
        val found = edits(answer).take(MAX_REQUEST_EDITS)
        val no = tagged(answer).firstOrNull { it.first == "NO" }?.second?.let(::clean)
        return CoachReply(found, if (found.isEmpty()) no else null)
    }

    private val TAG = Regex("^[\\s*\\-•\\d.)]*(GOOD|TIP|EDIT|NO)\\b[\\s*]*\\d?[\\s*]*:[\\s*]*(.+)$", RegexOption.IGNORE_CASE)

    private fun tagged(answer: String): List<Pair<String, String>> = answer.lineSequence()
        .mapNotNull { TAG.find(it)?.let { m -> m.groupValues[1].uppercase() to m.groupValues[2].trim() } }.toList()

    private fun clean(s: String): String? = s.replace("**", "").replace("`", "").trim().take(MAX_TEXT)
        .takeIf { t -> t.length > 2 && t.any { it.isLetter() } }

    /** One edit per control and area; a repeat would otherwise double the change. */
    private fun edits(answer: String): List<CoachEdit> =
        tagged(answer).filter { it.first == "EDIT" }.mapNotNull { parseEdit(it.second) }.distinctBy { it.control to it.area }

    private fun parseEdit(line: String): CoachEdit? {
        val parts = line.replace("**", "").replace("`", "").split('|').map { it.trim() }
        if (parts.size < 3) return null
        val control = CoachControl.find(parts[0]) ?: return null
        val area = when (parts[1].lowercase()) {
            "whole", "whole photo", "photo", "all", "" -> ApplyTarget.WHOLE
            "subject", "person", "people", "face" -> ApplyTarget.SUBJECT
            "background" -> ApplyTarget.BACKGROUND
            "sky" -> ApplyTarget.SKY
            else -> return null
        }
        // An area this control can't be limited to: changing the whole photo instead would not be what was meant.
        // Background blur is about the background by definition.
        val target = when {
            control.areas || area == ApplyTarget.WHOLE -> area
            control == CoachControl.BLUR && area == ApplyTarget.BACKGROUND -> ApplyTarget.WHOLE
            else -> return null
        }
        val amount = Regex("^([+\\-−–]?)\\s*(\\d{1,4})\\s*%?$").find(parts[2])?.let { m ->
            m.groupValues[2].toInt() * if (m.groupValues[1] in listOf("", "+")) 1 else -1
        } ?: return null
        val a = amount.coerceIn(-100, 100)
        if (abs(a) < 3) return null
        return CoachEdit(control, target, a, parts.getOrNull(3)?.let(::clean).orEmpty())
    }

    /** Drops suggestions that the measurements contradict. Not used for what the person asked for. */
    private fun plausible(e: CoachEdit, s: FrameStats): Boolean {
        if (e.control.min == 0 && e.amount < 0) return false
        if (e.area != ApplyTarget.WHOLE) return true
        return when (e.control) {
            CoachControl.EXPOSURE -> if (e.amount > 0) s.highlightClipFraction < 0.05f && s.meanLuma < 0.65f else s.meanLuma > 0.25f
            CoachControl.HIGHLIGHTS -> e.amount < 0 || s.highlightClipFraction < 0.02f
            CoachControl.SHADOWS -> e.amount > 0 || s.shadowClipFraction < 0.05f
            else -> true
        }
    }
}
