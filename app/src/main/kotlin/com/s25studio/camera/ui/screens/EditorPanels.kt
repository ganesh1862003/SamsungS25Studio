package com.s25studio.camera.ui.screens

import com.s25studio.camera.ui.components.SubHeading
import com.s25studio.camera.ui.components.ActionChip
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.s25studio.camera.ui.components.StudioChip
import com.s25studio.camera.ui.components.SecondaryButton
import com.s25studio.camera.ui.EditorUiState
import com.s25studio.camera.ui.EditorViewModel
import com.s25studio.camera.ui.ModelState
import com.s25studio.engine.imaging.SkyStyle
import com.s25studio.core.model.LookId
import com.s25studio.engine.color.CurvePoint
import com.s25studio.engine.color.GlobalGrade
import com.s25studio.engine.color.GradeWheel
import com.s25studio.engine.color.HueBand
import com.s25studio.engine.color.ToneCurve
import com.s25studio.engine.imaging.ApplyTarget
import com.s25studio.engine.imaging.BlurTarget
import com.s25studio.engine.imaging.EditRecipe
import com.s25studio.engine.imaging.EditorTool
import com.s25studio.engine.imaging.FocusArea
import com.s25studio.engine.imaging.MaskAdjustment
import com.s25studio.engine.imaging.MaskShape
import com.s25studio.engine.imaging.NormRect
import java.util.UUID

/** One adjustable value. The same list drives the sliders and the swipe-on-photo gesture. */
class Param(
    val label: String,
    val range: ClosedFloatingPointRange<Float>,
    val fmt: (Float) -> String,
    val get: (EditRecipe) -> Float,
    val set: (EditRecipe, Float) -> EditRecipe,
)

enum class CurveChannel(val label: String) { MASTER("All"), RED("Red"), GREEN("Green"), BLUE("Blue") }

private val signed: (Float) -> String = { "%+d".format((it * 100).toInt()) }
private val pct: (Float) -> String = { "${(it * 100).toInt()}" }
private val percent: (Float) -> String = { "${(it * 100).toInt()}%" }

/** The 5 points of the simple curve editor: black point, shadows, midtones, highlights, white point. */
private val CURVE_X = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)

private fun channelPoints(c: ToneCurve, ch: CurveChannel) = when (ch) {
    CurveChannel.MASTER -> c.master; CurveChannel.RED -> c.red; CurveChannel.GREEN -> c.green; CurveChannel.BLUE -> c.blue
}

private fun withChannel(c: ToneCurve, ch: CurveChannel, p: List<CurvePoint>) = when (ch) {
    CurveChannel.MASTER -> c.copy(master = p); CurveChannel.RED -> c.copy(red = p); CurveChannel.GREEN -> c.copy(green = p); CurveChannel.BLUE -> c.copy(blue = p)
}

/** Sets the output of one of the five curve points, keeping the curve rising left to right. */
private fun setCurvePoint(c: ToneCurve, ch: CurveChannel, k: Int, y: Float): ToneCurve {
    val pts = channelPoints(c, ch)
    val ys = FloatArray(5) { ToneCurve.evaluate(pts, CURVE_X[it]) }
    ys[k] = y
    for (i in k + 1 until 5) ys[i] = maxOf(ys[i], ys[i - 1] + 0.005f).coerceAtMost(1f)
    for (i in k - 1 downTo 0) ys[i] = minOf(ys[i], ys[i + 1] - 0.005f).coerceAtLeast(0f)
    return withChannel(c, ch, CURVE_X.indices.map { CurvePoint(CURVE_X[it], ys[it]) })
}

/** Sliders (and swipe targets) for a tool. Empty for tools that are used by tapping. */
fun paramsFor(tool: EditorTool, target: ApplyTarget, curveChannel: CurveChannel, r: EditRecipe): List<Param> {
    fun gp(label: String, range: ClosedFloatingPointRange<Float>, fmt: (Float) -> String, get: (GlobalGrade) -> Float, set: (GlobalGrade, Float) -> GlobalGrade) =
        Param(label, range, fmt, { x -> get(ApplyTarget.gradeOf(x, target)) }, { x, v -> ApplyTarget.withGrade(x, target) { g -> set(g, v) } })
    val whole = target == ApplyTarget.WHOLE
    return when (tool) {
        EditorTool.LOOK -> listOfNotNull(
            if (r.look != LookId.NONE) Param("${r.look.title} strength", 0f..1.5f, percent, { it.lookIntensity }, { x, v -> x.copy(lookIntensity = v) }) else null,
            r.lut?.let { Param("${it.name} strength", 0f..1f, percent, { x -> x.lut?.intensity ?: 0f }, { x, v -> x.copy(lut = x.lut?.copy(intensity = v)) }) },
        )
        EditorTool.ENHANCE -> listOf(
            Param("Enhance", 0f..1f, percent, { it.enhance.accent }, { x, v -> x.copy(enhance = x.enhance.copy(accent = v)) }),
            Param("Golden hour", 0f..1f, percent, { it.enhance.goldenHour }, { x, v -> x.copy(enhance = x.enhance.copy(goldenHour = v)) }),
            Param("Foliage", -1f..1f, signed, { it.enhance.foliage }, { x, v -> x.copy(enhance = x.enhance.copy(foliage = v)) }),
            Param("Structure (skin-safe)", -1f..1f, signed, { it.enhance.structure }, { x, v -> x.copy(enhance = x.enhance.copy(structure = v)) }),
        )
        EditorTool.PORTRAIT -> listOf(
            Param("Skin smoothing", 0f..1f, percent, { it.portrait.skinSmoothing }, { x, v -> x.copy(portrait = x.portrait.copy(skinSmoothing = v)) }),
            Param("Shine removal", 0f..1f, percent, { it.portrait.shineRemoval }, { x, v -> x.copy(portrait = x.portrait.copy(shineRemoval = v)) }),
            Param("Face light", 0f..1f, percent, { it.portrait.faceLight }, { x, v -> x.copy(portrait = x.portrait.copy(faceLight = v)) }),
        )
        EditorTool.LIGHT -> listOfNotNull(
            gp("Exposure", -3f..3f, { "%+.2f EV".format(it) }, { it.exposureEv }, { g, v -> g.copy(exposureEv = v) }),
            gp("Contrast", -1f..1f, signed, { it.contrast }, { g, v -> g.copy(contrast = v) }),
            gp("Highlights", -1f..1f, signed, { it.highlights }, { g, v -> g.copy(highlights = v) }),
            gp("Shadows", -1f..1f, signed, { it.shadows }, { g, v -> g.copy(shadows = v) }),
            gp("Whites", -1f..1f, signed, { it.whites }, { g, v -> g.copy(whites = v) }),
            gp("Blacks", -1f..1f, signed, { it.blacks }, { g, v -> g.copy(blacks = v) }),
            if (whole) Param("Balance light", 0f..1f, pct, { it.finish.light }, { x, v -> x.copy(finish = x.finish.copy(light = v)) }) else null,
            if (whole) gp("Highlight roll-off", 0f..1f, pct, { it.highlightRolloff }, { g, v -> g.copy(highlightRolloff = v) }) else null,
            if (whole) gp("Fade (black lift)", 0f..0.15f, { "${(it * 1000).toInt() / 10f}" }, { it.blackLift }, { g, v -> g.copy(blackLift = v) }) else null,
        )
        EditorTool.COLOUR -> listOfNotNull(
            gp("Temperature", -60f..60f, { "%+.0f".format(it) }, { it.temperature }, { g, v -> g.copy(temperature = v) }),
            gp("Tint", -40f..40f, { "%+.0f".format(it) }, { it.tint }, { g, v -> g.copy(tint = v) }),
            gp("Vibrance", -1f..1f, signed, { it.vibrance }, { g, v -> g.copy(vibrance = v) }),
            gp("Saturation", -1f..1f, signed, { it.saturation }, { g, v -> g.copy(saturation = v) }),
            if (whole) gp("Skin protection", 0f..1f, percent, { it.skinProtection }, { g, v -> g.copy(skinProtection = v) }) else null,
            if (whole) gp("Highlight desaturation", 0f..1f, percent, { it.highlightDesaturation }, { g, v -> g.copy(highlightDesaturation = v) }) else null,
        )
        EditorTool.CURVE -> listOf("Black point" to 0f..0.4f, "Shadows" to 0f..0.6f, "Midtones" to 0.2f..0.8f, "Highlights" to 0.4f..1f, "White point" to 0.6f..1f)
            .mapIndexed { k, (label, range) ->
                gp(label, range, { "${(it * 255).toInt()}" }, { ToneCurve.evaluate(channelPoints(it.curve, curveChannel), CURVE_X[k]) },
                    { g, v -> g.copy(curve = setCurvePoint(g.curve, curveChannel, k, v)) })
            }
        EditorTool.DETAIL -> listOf(
            Param("Sharpening", 0f..1f, pct, { it.detail.sharpening }, { x, v -> x.copy(detail = x.detail.copy(sharpening = v)) }),
            Param("Texture", -1f..1f, signed, { it.detail.texture }, { x, v -> x.copy(detail = x.detail.copy(texture = v)) }),
            Param("Clarity", -1f..1f, signed, { it.detail.clarity }, { x, v -> x.copy(detail = x.detail.copy(clarity = v)) }),
            Param("Noise reduction", 0f..1f, pct, { it.detail.noiseReduction }, { x, v -> x.copy(detail = x.detail.copy(noiseReduction = v)) }),
            Param("Colour noise reduction", 0f..1f, pct, { it.detail.colorNoiseReduction }, { x, v -> x.copy(detail = x.detail.copy(colorNoiseReduction = v)) }),
            Param("Grain cleaning", 0f..1f, pct, { it.finish.clean }, { x, v -> x.copy(finish = x.finish.copy(clean = v)) }),
            Param("Sharpen radius", 0.5f..3f, { "%.1f px".format(it) }, { it.detail.sharpenRadius }, { x, v -> x.copy(detail = x.detail.copy(sharpenRadius = v)) }),
            Param("Edge masking", 0f..1f, pct, { it.detail.sharpenMasking }, { x, v -> x.copy(detail = x.detail.copy(sharpenMasking = v)) }),
        )
        EditorTool.CROP -> listOf(
            Param("Straighten", -45f..45f, { "%+.1f°".format(it) }, { it.geometry.straightenDeg }, { x, v -> x.copy(geometry = x.geometry.copy(straightenDeg = v)) }),
            Param("Vertical perspective", -1f..1f, signed, { it.geometry.perspectiveVertical }, { x, v -> x.copy(geometry = x.geometry.copy(perspectiveVertical = v)) }),
            Param("Horizontal perspective", -1f..1f, signed, { it.geometry.perspectiveHorizontal }, { x, v -> x.copy(geometry = x.geometry.copy(perspectiveHorizontal = v)) }),
        )
        EditorTool.LENS_BLUR -> listOfNotNull(
            Param("Blur strength", 0f..1f, pct, { it.lensBlur.amount }, { x, v -> x.copy(lensBlur = x.lensBlur.copy(amount = v)) }),
            Param("Transition", 0f..1f, pct, { it.lensBlur.transition }, { x, v -> x.copy(lensBlur = x.lensBlur.copy(transition = v)) }),
            Param("Bokeh boost", 0f..1f, pct, { it.lensBlur.bokeh }, { x, v -> x.copy(lensBlur = x.lensBlur.copy(bokeh = v)) }),
            if (r.lensBlur.focus == FocusArea.ELLIPSE || r.lensBlur.focus == FocusArea.DEPTH) Param(if (r.lensBlur.focus == FocusArea.DEPTH) "Focus point left-right" else "Sharp area left-right", 0f..1f, pct, { it.lensBlur.cx }, { x, v -> x.copy(lensBlur = x.lensBlur.copy(cx = v)) }) else null,
            if (r.lensBlur.focus != FocusArea.SUBJECT) Param(if (r.lensBlur.focus == FocusArea.DEPTH) "Focus point up-down" else "Sharp area up-down", 0f..1f, pct, { it.lensBlur.cy }, { x, v -> x.copy(lensBlur = x.lensBlur.copy(cy = v)) }) else null,
            if (r.lensBlur.focus != FocusArea.SUBJECT) Param(if (r.lensBlur.focus == FocusArea.DEPTH) "Depth kept sharp" else "Sharp area size", 0.05f..0.8f, pct, { it.lensBlur.size }, { x, v -> x.copy(lensBlur = x.lensBlur.copy(size = v)) }) else null,
        )
        EditorTool.FILM_FX -> listOf(
            Param("Halation", 0f..1f, pct, { it.effects.halation }, { x, v -> x.copy(effects = x.effects.copy(halation = v)) }),
            Param("Bloom", 0f..1f, pct, { it.effects.bloom }, { x, v -> x.copy(effects = x.effects.copy(bloom = v)) }),
            Param("Glow", 0f..1f, pct, { it.effects.glow }, { x, v -> x.copy(effects = x.effects.copy(glow = v)) }),
        )
        EditorTool.MOTION_BLUR -> listOf(
            Param("Amount", 0f..1f, pct, { it.motionBlur.amount }, { x, v -> x.copy(motionBlur = x.motionBlur.copy(amount = v)) }),
            Param("Direction", 0f..180f, { "${it.toInt()}°" }, { it.motionBlur.angleDeg }, { x, v -> x.copy(motionBlur = x.motionBlur.copy(angleDeg = v)) }),
        )
        EditorTool.EFFECTS -> listOf(
            Param("Grain", 0f..1f, pct, { it.effects.grain }, { x, v -> x.copy(effects = x.effects.copy(grain = v)) }),
            Param("Grain size", 0.5f..3f, { "%.1f".format(it) }, { it.effects.grainSize }, { x, v -> x.copy(effects = x.effects.copy(grainSize = v)) }),
            Param("Vignette", -1f..1f, signed, { it.effects.vignette }, { x, v -> x.copy(effects = x.effects.copy(vignette = v)) }),
            Param("Vignette midpoint", 0f..1f, pct, { it.effects.vignetteMidpoint }, { x, v -> x.copy(effects = x.effects.copy(vignetteMidpoint = v)) }),
            Param("Dehaze", -1f..1f, signed, { it.effects.dehaze }, { x, v -> x.copy(effects = x.effects.copy(dehaze = v)) }),
        )
        EditorTool.RELIGHT -> listOf(
            Param("Near light", -1f..1f, { "%+.1f EV".format(it) }, { it.relight.near }, { x, v -> x.copy(relight = x.relight.copy(near = v)) }),
            Param("Far light", -1f..1f, { "%+.1f EV".format(it) }, { it.relight.far }, { x, v -> x.copy(relight = x.relight.copy(far = v)) }),
            Param("Near warmth", -1f..1f, signed, { it.relight.warmth }, { x, v -> x.copy(relight = x.relight.copy(warmth = v)) }),
        )
        EditorTool.SKY -> if (!r.sky.active) emptyList() else listOf(
            Param("Sky strength", 0f..1f, pct, { it.sky.amount }, { x, v -> x.copy(sky = x.sky.copy(amount = v)) }),
            Param("Relight scene", 0f..1f, pct, { it.sky.relightScene }, { x, v -> x.copy(sky = x.sky.copy(relightScene = v)) }),
        )
        EditorTool.COACH, EditorTool.HSL, EditorTool.GRADING, EditorTool.HEAL, EditorTool.ERASE, EditorTool.MASKS -> emptyList()
    }
}

@Composable
private fun Sliders(params: List<Param>, r: EditRecipe, vm: EditorViewModel) = params.forEach { p ->
    LabeledSlider(p.label, p.get(r), p.range, p.fmt, onFinished = vm::commitGesture) { v -> vm.edit(commit = false) { p.set(it, v) } }
}

@Composable
private fun ChipRow(content: @Composable () -> Unit) =
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }

@Composable
private fun Label(text: String) = SubHeading(text, Modifier.padding(top = 8.dp))

@Composable
private fun Note(text: String, error: Boolean = false) = Text(text, style = MaterialTheme.typography.bodySmall,
    color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun ToolPanel(tool: EditorTool, target: ApplyTarget, curveChannel: CurveChannel, onCurveChannel: (CurveChannel) -> Unit, params: List<Param>,
              ui: EditorUiState, vm: EditorViewModel, onSaveLook: () -> Unit) {
    val r = ui.recipe
    when (tool) {
        EditorTool.LOOK -> LookPanel(r, vm, onSaveLook, params)
        EditorTool.COACH -> CoachPanel(ui, vm)
        EditorTool.CURVE -> {
            Label("Shape")
            ChipRow {
                ToneCurve.Companion.Preset.entries.forEach { p ->
                    ActionChip({
                        vm.editGrade(target) { g -> g.copy(curve = withChannel(g.curve, curveChannel, p.points)) }
                    }, label = { Text(p.label) })
                }
            }
            Label("Channel")
            ChipRow { CurveChannel.entries.forEach { c -> StudioChip(c == curveChannel, { onCurveChannel(c) }, label = { Text(c.label) }) } }
            CurvePreview(channelPoints(ApplyTarget.gradeOf(r, target).curve, curveChannel), curveChannel)
            Sliders(params, r, vm)
        }
        EditorTool.HSL -> HueBand.entries.forEach { b ->
            val h = r.grade.hslFor(b)
            fun set(x: EditRecipe, f: (com.s25studio.engine.color.HslAdjust) -> com.s25studio.engine.color.HslAdjust) = x.copy(grade = x.grade.copy(hsl = x.grade.hsl + (b to f(x.grade.hslFor(b)))))
            Label(b.label)
            Sliders(listOf(
                Param("${b.label} hue", -30f..30f, { "%+.0f°".format(it) }, { it.grade.hslFor(b).hueShiftDeg }, { x, v -> set(x) { a -> a.copy(hueShiftDeg = v) } }),
                Param("${b.label} saturation", -1f..1f, signed, { it.grade.hslFor(b).saturation }, { x, v -> set(x) { a -> a.copy(saturation = v) } }),
                Param("${b.label} luminance", -1f..1f, signed, { it.grade.hslFor(b).luminance }, { x, v -> set(x) { a -> a.copy(luminance = v) } }),
            ), r, vm)
            if (h.isNeutral) Unit
        }
        EditorTool.GRADING -> {
            @Composable fun wheel(name: String, get: (GlobalGrade) -> GradeWheel, set: (GlobalGrade, GradeWheel) -> GlobalGrade) {
                Label(name)
                Sliders(listOf(
                    Param("$name hue", 0f..360f, { "%.0f°".format(it) }, { get(it.grade).hueDeg }, { x, v -> x.copy(grade = set(x.grade, get(x.grade).copy(hueDeg = v))) }),
                    Param("$name strength", 0f..1f, percent, { get(it.grade).strength }, { x, v -> x.copy(grade = set(x.grade, get(x.grade).copy(strength = v))) }),
                    Param("$name luminance", -1f..1f, signed, { get(it.grade).luminance }, { x, v -> x.copy(grade = set(x.grade, get(x.grade).copy(luminance = v))) }),
                ), r, vm)
            }
            wheel("Shadows", { it.shadowsWheel }) { g, w -> g.copy(shadowsWheel = w) }
            wheel("Midtones", { it.midtonesWheel }) { g, w -> g.copy(midtonesWheel = w) }
            wheel("Highlights", { it.highlightsWheel }) { g, w -> g.copy(highlightsWheel = w) }
            Sliders(listOf(Param("Balance", -1f..1f, signed, { it.grade.gradeBalance }, { x, v -> x.copy(grade = x.grade.copy(gradeBalance = v)) })), r, vm)
        }
        EditorTool.CROP -> {
            val geo = r.geometry
            ChipRow {
                SecondaryButton(onClick = { vm.edit { it.copy(geometry = geo.copy(quarterTurns = (geo.quarterTurns + 1) % 4)) } }) { Text("Rotate 90°") }
                SecondaryButton(onClick = { vm.edit { it.copy(geometry = geo.copy(flipHorizontal = !geo.flipHorizontal)) } }) { Text("Flip") }
                SecondaryButton(onClick = vm::autoStraighten) { Text("Auto level") }
            }
            Label("Crop")
            ChipRow {
                listOf<Pair<String, Pair<Float, Float>?>>("Free" to null, "1:1" to (1f to 1f), "4:5" to (4f to 5f), "3:2" to (3f to 2f), "16:9" to (16f to 9f), "9:16" to (9f to 16f)).forEach { (label, ar) ->
                    ActionChip({ vm.edit { it.copy(geometry = it.geometry.copy(crop = centreCrop(ar, vm.aspect()))) } }, label = { Text(label) })
                }
            }
            Sliders(params, r, vm)
        }
        EditorTool.ERASE -> {
            Note("Brush over what you want gone with one finger. It is filled in from the area around it, on the phone: " +
                "best on wires, signs, litter and small objects over plain backgrounds, not on people or large busy areas.")
            Label("Brush size")
            var size by androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(vm.eraseRadius) }
            ChipRow {
                listOf("Small" to 0.015f, "Medium" to 0.03f, "Large" to 0.06f).forEach { (label, v) ->
                    StudioChip(size == v, { size = v; vm.eraseRadius = v }, label = { Text(label) })
                }
            }
            Text("${r.erases.size} stroke(s)", style = MaterialTheme.typography.labelMedium)
            if (r.erases.isNotEmpty()) Row {
                TextButton(onClick = { vm.edit { it.copy(erases = it.erases.dropLast(1)) } }) { Text("Undo last stroke") }
                TextButton(onClick = { vm.edit { it.copy(erases = emptyList()) } }) { Text("Clear all") }
            }
        }
        EditorTool.HEAL -> {
            Note("Tap the photo to remove a spot. Texture is copied from a nearby area automatically.")
            Text("${r.heals.size} spot(s)", style = MaterialTheme.typography.labelMedium)
            if (r.heals.isNotEmpty()) {
                Sliders(listOf(Param("Last spot size", 0.005f..0.08f, { "${(it * 1000).toInt()}" }, { it.heals.last().radius },
                    { x, v -> x.copy(heals = x.heals.dropLast(1) + x.heals.last().copy(radius = v)) })), r, vm)
                Row {
                    TextButton(onClick = { vm.edit { it.copy(heals = it.heals.dropLast(1)) } }) { Text("Remove last") }
                    TextButton(onClick = { vm.edit { it.copy(heals = emptyList()) } }) { Text("Clear all") }
                }
            }
        }
        EditorTool.LENS_BLUR -> {
            Label("Keep sharp")
            ChipRow {
                FocusArea.entries.forEach { f -> StudioChip(r.lensBlur.focus == f, {
                    if (f == FocusArea.SUBJECT) vm.segmentSubject()
                    vm.edit { it.copy(lensBlur = it.lensBlur.copy(focus = f, amount = if (it.lensBlur.amount == 0f) 0.5f else it.lensBlur.amount)) }
                }, label = { Text(f.label) }) }
            }
            if (r.lensBlur.focus == FocusArea.DEPTH) ModelNote(ui.depth, "Estimating depth on this phone…",
                "Things at the depth of the focus point stay sharp; nearer and farther things blur.", "Depth could not be estimated. Choose Ellipse or Band instead.")
            if (r.lensBlur.focus == FocusArea.SUBJECT) {
                if (ui.segmenting) Note("Finding people on this phone…")
                else if (!ui.subjectMaskReady) Note("No person found, so the centre stays sharp. Choose Ellipse or Band to place the sharp area yourself.", error = true)
            }
            if (r.lensBlur.focus == FocusArea.SUBJECT && r.lensBlur.amount > 0f) LaunchSegment(vm)
            Sliders(params, r, vm)
        }
        EditorTool.MOTION_BLUR -> {
            Label("Blur")
            ChipRow {
                BlurTarget.entries.forEach { t -> StudioChip(r.motionBlur.target == t, {
                    if (t != BlurTarget.WHOLE) vm.segmentSubject()
                    vm.edit { it.copy(motionBlur = it.motionBlur.copy(target = t, amount = if (it.motionBlur.amount == 0f) 0.4f else it.motionBlur.amount)) }
                }, label = { Text(t.label) }) }
            }
            if (r.motionBlur.target != BlurTarget.WHOLE && !ui.subjectMaskReady && !ui.segmenting)
                Note("No person found: subject and background use the centre of the photo.", error = true)
            Sliders(params, r, vm)
        }
        EditorTool.MASKS -> AreasPanel(r, vm, ui.subjectMaskReady, ui.segmenting)
        EditorTool.RELIGHT -> {
            ModelNote(ui.depth, "Estimating depth on this phone…", "Light changes with distance: near light for your subject, far light for the background.",
                "Depth could not be estimated for this photo.")
            androidx.compose.runtime.LaunchedEffect(Unit) { vm.runDepth() }
            Sliders(params, r, vm)
        }
        EditorTool.SKY -> {
            androidx.compose.runtime.LaunchedEffect(Unit) { vm.runSky() }
            ModelNote(ui.sky, "Finding the sky on this phone…", "Pick a sky. Its horizon is placed on the real one.",
                "No sky found in this photo, so there is nothing to replace.")
            Label("Sky")
            ChipRow {
                SkyStyle.entries.forEach { st -> StudioChip(r.sky.style == st, { vm.edit { it.copy(sky = it.sky.copy(style = st)) } }, label = { Text(st.label) }) }
            }
            if (r.sky.active) TextButton(onClick = { vm.edit { it.copy(sky = it.sky.copy(cloudSeed = it.sky.cloudSeed + 1)) } }) { Text("New clouds") }
            Sliders(params, r, vm)
        }
        EditorTool.PORTRAIT -> {
            androidx.compose.runtime.LaunchedEffect(Unit) { vm.segmentSubject(quiet = true) }
            if (ui.segmenting) Note("Finding people on this phone…")
            Sliders(params, r, vm)
        }
        else -> Sliders(params, r, vm)
    }
}

/** Status line for an on-device model run. */
@Composable
private fun ModelNote(state: ModelState, running: String, ready: String, notFound: String) = when (state) {
    ModelState.RUNNING -> Note(running)
    ModelState.NOT_FOUND -> Note(notFound, error = true)
    else -> Note(ready)
}

/** Starts person segmentation once when a panel that needs it is shown. */
@Composable
private fun LaunchSegment(vm: EditorViewModel) = androidx.compose.runtime.LaunchedEffect(Unit) { vm.segmentSubject() }

@Composable
private fun LookPanel(r: EditRecipe, vm: EditorViewModel, onSaveLook: () -> Unit, params: List<Param>) {
    val saved by vm.savedLooks.collectAsState(kotlinx.coroutines.Dispatchers.Main.immediate)
    val luts by vm.luts.collectAsState(kotlinx.coroutines.Dispatchers.Main.immediate)
    val ctx = LocalContext.current
    val lutPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { vm.importLut(it, displayName(ctx, it) ?: "LUT") } }
    Label("Signature")
    ChipRow {
        (listOf(LookId.NONE) + LookId.signature).forEach { l ->
            StudioChip(r.look == l, { vm.edit { it.copy(look = l) } }, label = { Text(if (l == LookId.NONE) "None" else l.title) })
        }
    }
    Label("Film")
    ChipRow { LookId.filmLooks.forEach { l -> StudioChip(r.look == l, { vm.edit { it.copy(look = l) } }, label = { Text(l.title) }) } }
    Sliders(params.take(1).filter { r.look != LookId.NONE }, r, vm)
    if (saved.isNotEmpty()) {
        Label("My looks")
        ChipRow { saved.forEach { l -> ActionChip({ vm.applySavedLook(l) }, label = { Text(l.name) }) } }
    }
    Label("LUTs")
    ChipRow {
        StudioChip(r.lut == null, { vm.setLut(null) }, label = { Text("No LUT") })
        luts.forEach { l -> StudioChip(r.lut?.id == l.id, { vm.setLut(l) }, label = { Text(l.name) }) }
    }
    r.lut?.let { cur -> Sliders(params.filter { it.label.endsWith("strength") && it.label.startsWith(cur.name) }, r, vm) }
    // Wraps instead of squeezing at large font sizes.
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
        SecondaryButton(onClick = { lutPicker.launch(arrayOf("*/*")) }) { Text("Import .cube LUT") }
        SecondaryButton(onClick = onSaveLook) { Text("Save as look") }
    }
}

private fun displayName(ctx: android.content.Context, uri: Uri): String? = runCatching {
    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
}.getOrNull()

/** Small drawing of the current curve (the sliders below are the accessible controls). */
@Composable
private fun CurvePreview(points: List<CurvePoint>, ch: CurveChannel) {
    val line = when (ch) { CurveChannel.MASTER -> MaterialTheme.colorScheme.primary; CurveChannel.RED -> androidx.compose.ui.graphics.Color(0xFFE5534B)
        CurveChannel.GREEN -> androidx.compose.ui.graphics.Color(0xFF4FB067); CurveChannel.BLUE -> androidx.compose.ui.graphics.Color(0xFF4D8FE6) }
    val grid = MaterialTheme.colorScheme.outlineVariant
    Canvas(Modifier.padding(vertical = 6.dp).width(160.dp).height(120.dp).background(MaterialTheme.colorScheme.surfaceVariant).clearAndSetSemantics {}) {
        for (i in 1..3) {
            val x = size.width * i / 4f; val y = size.height * i / 4f
            drawLine(grid, Offset(x, 0f), Offset(x, size.height)); drawLine(grid, Offset(0f, y), Offset(size.width, y))
        }
        val path = Path()
        for (i in 0..48) {
            val x = i / 48f; val y = ToneCurve.evaluate(points, x)
            val px = x * size.width; val py = (1f - y) * size.height
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        drawPath(path, line, style = Stroke(width = 3f))
    }
}

private fun centreCrop(ar: Pair<Float, Float>?, imageAspect: Float): NormRect {
    if (ar == null) return NormRect()
    val target = ar.first / ar.second
    return if (imageAspect > target) { val w = target / imageAspect; NormRect((1 - w) / 2, 0f, (1 + w) / 2, 1f) }
    else { val h = imageAspect / target; NormRect(0f, (1 - h) / 2, 1f, (1 + h) / 2) }
}

/** Advanced masks (radial, linear, brightness, colour, person, background, sky). */
@Composable
private fun AreasPanel(r: EditRecipe, vm: EditorViewModel, subjectReady: Boolean, segmenting: Boolean) {
    fun add(name: String, shape: MaskShape) = vm.edit { it.copy(masks = it.masks + MaskAdjustment(UUID.randomUUID().toString().take(8), name, shape)) }
    Note("For quick subject, background or sky edits, use Apply to in Light, Colour or Curve.")
    Label("Add an area")
    ChipRow {
        SecondaryButton(onClick = { add("Radial", MaskShape.Radial(0.5f, 0.5f, 0.3f, 0.3f)) }) { Text("Radial") }
        SecondaryButton(onClick = { add("Graduated", MaskShape.Linear(0.5f, 0f, 0.5f, 0.5f)) }) { Text("Linear") }
        SecondaryButton(onClick = { add("Highlights", MaskShape.LuminanceRange(0.7f, 1f)) }) { Text("Brightness") }
        SecondaryButton(onClick = { add("Colour", MaskShape.ColorRange(258f)) }) { Text("Colour") }
        SecondaryButton(onClick = { vm.segmentSubject(); add("Person", MaskShape.Subject) }) { Text("Person") }
        SecondaryButton(onClick = { add("Sky", MaskShape.Sky) }) { Text("Sky") }
    }
    if (segmenting) Note("Finding people on this phone…")
    r.masks.forEachIndexed { i, m ->
        if (ApplyTarget.isManaged(m)) return@forEachIndexed
        fun upd(f: (MaskAdjustment) -> MaskAdjustment): (EditRecipe) -> EditRecipe = { x -> x.copy(masks = x.masks.toMutableList().also { l -> l[i] = f(l[i]) }) }
        fun mp(label: String, range: ClosedFloatingPointRange<Float>, get: (MaskAdjustment) -> Float, set: (MaskAdjustment, Float) -> MaskAdjustment) =
            Param("${m.name} ${label.lowercase()}", range, signed, { x -> x.masks.getOrNull(i)?.let(get) ?: 0f }, { x, v -> upd { a -> set(a, v) }(x) })
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.small).padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(m.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                // The word and the switch are one control: "Invert, switch, off".
                Row(Modifier.heightIn(min = 48.dp).toggleable(value = m.invert, role = Role.Switch) { vm.edit(true, upd { it.copy(invert = !it.invert) }) },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Invert", style = MaterialTheme.typography.labelMedium); Switch(m.invert, onCheckedChange = null)
                }
                TextButton(onClick = { vm.edit { x -> x.copy(masks = x.masks.filterIndexed { j, _ -> j != i }) } }, modifier = Modifier.semantics { contentDescription = "Delete ${m.name}" }) { Text("Delete") }
            }
            if ((m.shape is MaskShape.Subject || m.shape is MaskShape.Background) && !subjectReady && !segmenting) Note("No person detected; this area has no effect.", error = true)
            val shapeParams = when (val sh = m.shape) {
                is MaskShape.Radial -> listOf(
                    mp("Centre X", 0f..1f, { (it.shape as MaskShape.Radial).cx }) { a, v -> a.copy(shape = (a.shape as MaskShape.Radial).copy(cx = v)) },
                    mp("Centre Y", 0f..1f, { (it.shape as MaskShape.Radial).cy }) { a, v -> a.copy(shape = (a.shape as MaskShape.Radial).copy(cy = v)) },
                    mp("Size", 0.05f..0.8f, { (it.shape as MaskShape.Radial).rx }) { a, v -> a.copy(shape = (a.shape as MaskShape.Radial).copy(rx = v, ry = v)) },
                    mp("Feather", 0f..1f, { (it.shape as MaskShape.Radial).feather }) { a, v -> a.copy(shape = (a.shape as MaskShape.Radial).copy(feather = v)) })
                is MaskShape.Linear -> listOf(
                    mp("Start", 0f..1f, { (it.shape as MaskShape.Linear).y0 }) { a, v -> a.copy(shape = (a.shape as MaskShape.Linear).copy(y0 = v)) },
                    mp("End", 0f..1f, { (it.shape as MaskShape.Linear).y1 }) { a, v -> a.copy(shape = (a.shape as MaskShape.Linear).copy(y1 = v)) })
                is MaskShape.LuminanceRange -> listOf(
                    mp("Low", 0f..1f, { (it.shape as MaskShape.LuminanceRange).low }) { a, v -> a.copy(shape = (a.shape as MaskShape.LuminanceRange).copy(low = v)) },
                    mp("High", 0f..1f, { (it.shape as MaskShape.LuminanceRange).high }) { a, v -> a.copy(shape = (a.shape as MaskShape.LuminanceRange).copy(high = v)) })
                is MaskShape.ColorRange -> listOf(
                    mp("Hue", 0f..1f, { (it.shape as MaskShape.ColorRange).hueDeg / 360f }) { a, v -> a.copy(shape = (a.shape as MaskShape.ColorRange).copy(hueDeg = v * 360f)) },
                    mp("Tolerance", 0.05f..1f, { (it.shape as MaskShape.ColorRange).toleranceDeg / 90f }) { a, v -> a.copy(shape = (a.shape as MaskShape.ColorRange).copy(toleranceDeg = v * 90f)) })
                else -> { if (sh == MaskShape.Sky) Unit; emptyList() }
            }
            Sliders(shapeParams + listOf(
                mp("Amount", 0f..1f, { it.amount }) { a, v -> a.copy(amount = v) },
                mp("Exposure", -1f..1f, { it.grade.exposureEv / 2f }) { a, v -> a.copy(grade = a.grade.copy(exposureEv = v * 2f)) },
                mp("Contrast", -1f..1f, { it.grade.contrast }) { a, v -> a.copy(grade = a.grade.copy(contrast = v)) },
                mp("Shadows", -1f..1f, { it.grade.shadows }) { a, v -> a.copy(grade = a.grade.copy(shadows = v)) },
                mp("Temperature", -1f..1f, { it.grade.temperature / 60f }) { a, v -> a.copy(grade = a.grade.copy(temperature = v * 60f)) },
                mp("Saturation", -1f..1f, { it.grade.saturation }) { a, v -> a.copy(grade = a.grade.copy(saturation = v)) },
                mp("Clarity", -1f..1f, { it.clarity }) { a, v -> a.copy(clarity = v) },
            ), r, vm)
        }
    }
}
