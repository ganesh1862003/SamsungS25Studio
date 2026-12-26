package com.s25studio.engine.imaging

import com.s25studio.core.model.LookId
import com.s25studio.engine.color.GlobalGrade
import com.s25studio.engine.color.ToneCurve
import kotlinx.serialization.Serializable
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.Inflater

/** The four editor groups. Tools are grouped by what the user wants to do, not by how they work. */
enum class ToolGroup(val label: String) { LOOKS("Looks"), ADJUST("Adjust"), FIX("Fix"), STYLE("Style") }

/** Every editor tool, in the order it is shown inside its group. */
enum class EditorTool(val label: String, val group: ToolGroup, val description: String) {
    LOOK("Looks", ToolGroup.LOOKS, "Signature and film looks, your saved looks and imported LUTs"),
    ENHANCE("Enhance", ToolGroup.ADJUST, "One-tap Enhance, Golden Hour, Foliage and face-safe Structure"),
    COACH("AI coach", ToolGroup.ADJUST, "Advice on this photo, and edits you ask for in your own words (Gemini Nano, on this phone)"),
    PORTRAIT("Portrait", ToolGroup.ADJUST, "Skin smoothing, shine removal and face light (finds faces in the photo)"),
    LIGHT("Light", ToolGroup.ADJUST, "Exposure, contrast, highlights and shadows"),
    RELIGHT("Relight", ToolGroup.ADJUST, "Brighten what is near and darken what is far, using on-phone depth"),
    COLOUR("Colour", ToolGroup.ADJUST, "White balance, vibrance and saturation"),
    CURVE("Curve", ToolGroup.ADJUST, "Tone curve with one-tap shapes"),
    HSL("HSL", ToolGroup.ADJUST, "Hue, saturation and luminance per colour"),
    GRADING("Grading", ToolGroup.ADJUST, "Colour wheels for shadows, midtones and highlights"),
    DETAIL("Detail", ToolGroup.ADJUST, "Sharpening, noise reduction, texture and clarity"),
    CROP("Crop & rotate", ToolGroup.FIX, "Crop, straighten, rotate and perspective"),
    HEAL("Heal", ToolGroup.FIX, "Tap to remove spots"),
    ERASE("Erase", ToolGroup.FIX, "Brush over wires, signs or small objects to remove them"),
    LENS_BLUR("Lens blur", ToolGroup.FIX, "Blur the background like a wide-aperture lens"),
    MASKS("Areas", ToolGroup.FIX, "Advanced masks: radial, linear, colour and brightness"),
    SKY("Sky", ToolGroup.STYLE, "Replace the sky with a built-in sky (finds the sky on the phone)"),
    FILM_FX("Halation & bloom", ToolGroup.STYLE, "Film glow around lights, bloom and soft glow"),
    MOTION_BLUR("Motion blur", ToolGroup.STYLE, "Streak the background or the whole photo"),
    EFFECTS("Grain & vignette", ToolGroup.STYLE, "Grain, vignette and dehaze"),
    ;

    companion object {
        fun inGroup(g: ToolGroup) = entries.filter { it.group == g }
        /** Shown on the Faves row before the user has any history. */
        val DEFAULT_FAVES = listOf(ENHANCE, LOOK, LIGHT, COLOUR, CROP)
    }
}

/** Picks the Faves row: pinned tools first, then the most used, then the defaults. */
object Faves {
    fun rank(usage: Map<EditorTool, Int>, pinned: List<EditorTool>, size: Int = 5): List<EditorTool> {
        val out = LinkedHashSet<EditorTool>()
        pinned.forEach { if (out.size < size) out += it }
        usage.entries.filter { it.value > 0 }.sortedWith(compareByDescending<Map.Entry<EditorTool, Int>> { it.value }.thenBy { it.key.ordinal })
            .forEach { if (out.size < size) out += it.key }
        EditorTool.DEFAULT_FAVES.forEach { if (out.size < size) out += it }
        return out.toList()
    }

    /** "LIGHT:4,CURVE:2" <-> map, for storing usage in preferences. */
    fun encode(usage: Map<EditorTool, Int>) = usage.entries.joinToString(",") { "${it.key.name}:${it.value}" }
    fun decode(s: String?): Map<EditorTool, Int> = s.orEmpty().split(',').mapNotNull { part ->
        val (n, c) = part.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
        val t = runCatching { EditorTool.valueOf(n) }.getOrNull() ?: return@mapNotNull null
        t to (c.toIntOrNull() ?: 0)
    }.toMap()
    fun encodePinned(p: List<EditorTool>) = p.joinToString(",") { it.name }
    fun decodePinned(s: String?) = s.orEmpty().split(',').mapNotNull { runCatching { EditorTool.valueOf(it) }.getOrNull() }
}

/**
 * Where the Adjust tools apply. Whole photo edits the global grade; the others edit a mask of
 * that shape, created on first use, so one-tap subject or sky edits need no separate mask screen.
 */
enum class ApplyTarget(val label: String, val maskName: String?) {
    WHOLE("Whole photo", null), SUBJECT("Subject", "Subject"), BACKGROUND("Background", "Background"), SKY("Sky", "Sky");

    val shape: MaskShape? get() = when (this) { WHOLE -> null; SUBJECT -> MaskShape.Subject; BACKGROUND -> MaskShape.Background; SKY -> MaskShape.Sky }
    val needsPersonMask get() = this == SUBJECT || this == BACKGROUND

    companion object {
        private const val ID_PREFIX = "apply-"

        fun gradeOf(r: EditRecipe, t: ApplyTarget): GlobalGrade =
            if (t == WHOLE) r.grade else r.masks.firstOrNull { it.id == ID_PREFIX + t.name }?.grade ?: GlobalGrade.NEUTRAL

        fun withGrade(r: EditRecipe, t: ApplyTarget, change: (GlobalGrade) -> GlobalGrade): EditRecipe {
            if (t == WHOLE) return r.copy(grade = change(r.grade))
            val id = ID_PREFIX + t.name
            val existing = r.masks.firstOrNull { it.id == id }
            val m = existing ?: MaskAdjustment(id, t.maskName!!, t.shape!!)
            val nm = m.copy(grade = change(m.grade))
            return r.copy(masks = if (existing != null) r.masks.map { if (it.id == id) nm else it } else r.masks + nm)
        }

        /** True for the masks the Apply to selector manages (hidden from the advanced Areas tool). */
        fun isManaged(m: MaskAdjustment) = m.id.startsWith(ID_PREFIX)
    }
}

/** One entry in the edit history list: a part of the recipe that differs from "no edit". */
enum class RecipeStep(val label: String, val tool: EditorTool) {
    ENHANCE("Enhance", EditorTool.ENHANCE), PORTRAIT("Portrait", EditorTool.PORTRAIT), LOOK("Look", EditorTool.LOOK), LUT("LUT", EditorTool.LOOK), LIGHT("Light", EditorTool.LIGHT), RELIGHT("Relight", EditorTool.RELIGHT), COLOUR("Colour", EditorTool.COLOUR),
    CURVE("Curve", EditorTool.CURVE), HSL("HSL", EditorTool.HSL), GRADING("Grading", EditorTool.GRADING),
    SUBJECT_EDITS("Subject, background or sky edits", EditorTool.LIGHT), DETAIL("Detail", EditorTool.DETAIL),
    CROP("Crop & rotate", EditorTool.CROP), HEAL("Heal", EditorTool.HEAL), ERASE("Erase", EditorTool.ERASE), SKY("Sky", EditorTool.SKY), LENS_BLUR("Lens blur", EditorTool.LENS_BLUR),
    AREAS("Areas", EditorTool.MASKS), FILM_FX("Halation & bloom", EditorTool.FILM_FX), MOTION_BLUR("Motion blur", EditorTool.MOTION_BLUR),
    EFFECTS("Grain & vignette", EditorTool.EFFECTS);

    companion object {
        private val N = GlobalGrade.NEUTRAL

        /** The steps present in [r], in the order the renderer applies them. */
        fun of(r: EditRecipe): List<RecipeStep> = buildList {
            val g = r.grade
            if (!r.enhance.isNeutral) add(ENHANCE)
            if (!r.portrait.isNeutral) add(PORTRAIT)
            if (r.look != LookId.NONE) add(LOOK)
            if (r.lut != null) add(LUT)
            if (g.exposureEv != 0f || g.contrast != 0f || g.highlights != 0f || g.shadows != 0f || g.whites != 0f || g.blacks != 0f ||
                g.highlightRolloff != N.highlightRolloff || g.blackLift != 0f) add(LIGHT)
            if (!r.relight.isNeutral) add(RELIGHT)
            if (g.temperature != 0f || g.tint != 0f || g.vibrance != 0f || g.saturation != 0f ||
                g.skinProtection != N.skinProtection || g.highlightDesaturation != N.highlightDesaturation) add(COLOUR)
            if (!g.curve.isIdentity) add(CURVE)
            if (g.hsl.values.any { !it.isNeutral }) add(HSL)
            if (g.shadowsWheel != N.shadowsWheel || g.midtonesWheel != N.midtonesWheel || g.highlightsWheel != N.highlightsWheel || g.gradeBalance != 0f) add(GRADING)
            if (r.masks.any { ApplyTarget.isManaged(it) }) add(SUBJECT_EDITS)
            if (r.detail != Detail()) add(DETAIL)
            if (!r.geometry.isIdentity) add(CROP)
            if (r.heals.isNotEmpty()) add(HEAL)
            if (r.erases.isNotEmpty()) add(ERASE)
            if (r.sky.active) add(SKY)
            if (r.lensBlur.active) add(LENS_BLUR)
            if (r.masks.any { !ApplyTarget.isManaged(it) }) add(AREAS)
            if (r.effects.halation != 0f || r.effects.bloom != 0f || r.effects.glow != 0f) add(FILM_FX)
            if (r.motionBlur.active) add(MOTION_BLUR)
            if (r.effects.grain != 0f || r.effects.vignette != 0f || r.effects.dehaze != 0f) add(EFFECTS)
        }

        /** Removes one step, leaving every other edit as it is. */
        fun remove(r: EditRecipe, s: RecipeStep): EditRecipe {
            val g = r.grade
            return when (s) {
                ENHANCE -> r.copy(enhance = EnhanceSettings())
                PORTRAIT -> r.copy(portrait = PortraitSettings())
                LOOK -> r.copy(look = LookId.NONE, lookIntensity = 1f)
                LUT -> r.copy(lut = null)
                LIGHT -> r.copy(grade = g.copy(exposureEv = 0f, contrast = 0f, highlights = 0f, shadows = 0f, whites = 0f, blacks = 0f,
                    highlightRolloff = N.highlightRolloff, blackLift = 0f))
                COLOUR -> r.copy(grade = g.copy(temperature = 0f, tint = 0f, vibrance = 0f, saturation = 0f,
                    skinProtection = N.skinProtection, highlightDesaturation = N.highlightDesaturation))
                CURVE -> r.copy(grade = g.copy(curve = ToneCurve.IDENTITY))
                HSL -> r.copy(grade = g.copy(hsl = emptyMap()))
                GRADING -> r.copy(grade = g.copy(shadowsWheel = N.shadowsWheel, midtonesWheel = N.midtonesWheel, highlightsWheel = N.highlightsWheel, gradeBalance = 0f))
                SUBJECT_EDITS -> r.copy(masks = r.masks.filterNot { ApplyTarget.isManaged(it) })
                DETAIL -> r.copy(detail = Detail())
                CROP -> r.copy(geometry = Geometry())
                HEAL -> r.copy(heals = emptyList())
                ERASE -> r.copy(erases = emptyList())
                SKY -> r.copy(sky = SkyReplace())
                RELIGHT -> r.copy(relight = Relight())
                LENS_BLUR -> r.copy(lensBlur = LensBlur())
                AREAS -> r.copy(masks = r.masks.filter { ApplyTarget.isManaged(it) })
                FILM_FX -> r.copy(effects = r.effects.copy(halation = 0f, bloom = 0f, glow = 0f))
                MOTION_BLUR -> r.copy(motionBlur = MotionBlur())
                EFFECTS -> r.copy(effects = r.effects.copy(grain = 0f, vignette = 0f, dehaze = 0f))
            }
        }
    }
}

/** Copy and paste of edits between photos (and batch apply). */
object RecipeTransfer {
    /**
     * The edits from [source] that make sense on another photo: look, colour, tone, detail and
     * effects. Crop, healing spots and hand-placed masks belong to one picture and are kept from
     * [target] unless asked for. Subject, background and sky edits transfer, because they adapt
     * to each photo.
     */
    fun paste(source: EditRecipe, target: EditRecipe, includeGeometry: Boolean = false, includeHeals: Boolean = false): EditRecipe {
        val portableMasks = source.masks.filter { ApplyTarget.isManaged(it) || it.shape is MaskShape.Sky || it.shape is MaskShape.Subject || it.shape is MaskShape.Background }
        val keptMasks = target.masks.filterNot { t -> portableMasks.any { it.id == t.id } || ApplyTarget.isManaged(t) }
        return source.copy(
            geometry = if (includeGeometry) source.geometry else target.geometry,
            heals = if (includeHeals) source.heals else target.heals,
            erases = if (includeHeals) source.erases else target.erases,
            masks = keptMasks + portableMasks,
        )
    }
}

/** A look the user saved from the editor: a recipe without the parts that belong to one photo. */
@Serializable
data class SavedLook(val id: String, val name: String, val recipe: EditRecipe, val createdAt: Long = 0L) {
    fun toJson(): String = EditRecipe.json.encodeToString(serializer(), this)

    /** Compact share code (deflated JSON, URL-safe base64) for QR codes and messages. */
    fun toShareCode(): String {
        val data = toJson().toByteArray(Charsets.UTF_8)
        val d = Deflater(Deflater.BEST_COMPRESSION).apply { setInput(data); finish() }
        val out = ByteArrayOutputStream(); val buf = ByteArray(1024)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        d.end()
        return SHARE_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray())
    }

    companion object {
        const val SHARE_PREFIX = "S25LOOK1:"

        fun fromJson(s: String): SavedLook = EditRecipe.json.decodeFromString(serializer(), s)

        fun fromShareCode(code: String): SavedLook {
            val c = code.trim()
            require(c.startsWith(SHARE_PREFIX)) { "Not an S25 look code" }
            val bytes = Base64.getUrlDecoder().decode(c.removePrefix(SHARE_PREFIX))
            val inf = Inflater().apply { setInput(bytes) }
            val out = ByteArrayOutputStream(); val buf = ByteArray(1024)
            while (!inf.finished()) { val n = inf.inflate(buf); if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break; out.write(buf, 0, n) }
            inf.end()
            return fromJson(out.toString(Charsets.UTF_8.name()))
        }

        /** Strips crop, healing and hand-placed masks: those belong to the photo, not the look. */
        fun from(id: String, name: String, r: EditRecipe, now: Long = System.currentTimeMillis()) = SavedLook(id, name.trim().ifEmpty { "My look" },
            r.copy(geometry = Geometry(), heals = emptyList(), erases = emptyList(), masks = r.masks.filter { ApplyTarget.isManaged(it) || it.shape is MaskShape.Sky }), now)
    }
}
