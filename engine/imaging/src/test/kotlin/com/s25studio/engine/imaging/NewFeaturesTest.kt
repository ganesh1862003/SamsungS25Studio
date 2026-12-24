package com.s25studio.engine.imaging

import com.s25studio.core.model.LookId
import com.s25studio.engine.color.GlobalGrade
import com.s25studio.engine.color.Lut3D
import com.s25studio.engine.color.ToneCurve
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class NewFeaturesTest {
    private val renderer = EditRenderer()

    /** Dark scene with fine stripes and one bright light in the top-left corner. */
    private fun scene(w: Int = 240, h: Int = 180): ArgbImage = ArgbImage(w, h, IntArray(w * h) { i ->
        val x = i % w; val y = i / w
        val light = x in 20..30 && y in 20..30
        val stripe = if ((x / 3) % 2 == 0) 0.45f else 0.25f
        val v = if (light) 1f else stripe
        Px.packF(255, v, v * 0.95f, v * 0.9f)
    })

    private fun stripeContrast(img: ArgbImage, x0: Int, x1: Int, y: Int): Float {
        var s = 0f
        for (x in x0 until x1) s += abs(Px.luma(img[x + 1, y]) - Px.luma(img[x, y]))
        return s / (x1 - x0)
    }

    private fun personMask(w: Int, h: Int) = FloatPlane(w, h, FloatArray(w * h) { i -> val x = i % w; if (x in w / 3 until 2 * w / 3) 1f else 0f })

    @Test fun lensBlurKeepsSubjectSharpAndBlursBackground() {
        val img = scene()
        val out = renderer.render(EditRenderer.Inputs(img, personMask(img.width, img.height)), EditRecipe(lensBlur = LensBlur(amount = 1f, transition = 0f)))
        val y = 120
        val subjectBefore = stripeContrast(img, 100, 140, y); val subjectAfter = stripeContrast(out, 100, 140, y)
        val bgAfter = stripeContrast(out, 4, 50, y)
        assertTrue("subject lost detail: $subjectBefore -> $subjectAfter", subjectAfter > subjectBefore * 0.8f)
        assertTrue("background not blurred: $bgAfter", bgAfter < stripeContrast(img, 4, 50, y) * 0.3f)
    }

    @Test fun lensBlurWithoutPersonUsesCentreEllipse() {
        val img = scene()
        val out = renderer.render(EditRenderer.Inputs(img), EditRecipe(lensBlur = LensBlur(amount = 1f, focus = FocusArea.SUBJECT, size = 0.2f, transition = 0f)))
        assertTrue(stripeContrast(out, 110, 130, 90) > stripeContrast(out, 2, 30, 170) * 3f)
    }

    @Test fun tiltShiftBandKeepsItsRowSharp() {
        val img = scene()
        val out = renderer.render(EditRenderer.Inputs(img), EditRecipe(lensBlur = LensBlur(amount = 1f, focus = FocusArea.LINEAR, cy = 0.5f, size = 0.1f, transition = 0f)))
        assertTrue(stripeContrast(out, 60, 180, 90) > stripeContrast(out, 60, 180, 5) * 3f)
    }

    @Test fun motionBlurSmearsAlongTheAngleOnly() {
        val img = scene()
        val out = renderer.render(EditRenderer.Inputs(img), EditRecipe(motionBlur = MotionBlur(amount = 1f, angleDeg = 0f, target = BlurTarget.WHOLE)))
        // Vertical stripes are destroyed by horizontal motion.
        assertTrue(stripeContrast(out, 60, 180, 120) < stripeContrast(img, 60, 180, 120) * 0.3f)
        // Vertical motion leaves vertical stripes alone.
        val v = renderer.render(EditRenderer.Inputs(img), EditRecipe(motionBlur = MotionBlur(amount = 1f, angleDeg = 90f, target = BlurTarget.WHOLE)))
        assertTrue(stripeContrast(v, 60, 180, 120) > stripeContrast(img, 60, 180, 120) * 0.7f)
    }

    @Test fun motionBlurOnBackgroundSparesTheSubject() {
        val img = scene()
        val out = renderer.render(EditRenderer.Inputs(img, personMask(img.width, img.height)), EditRecipe(motionBlur = MotionBlur(amount = 1f, target = BlurTarget.BACKGROUND)))
        assertTrue(stripeContrast(out, 100, 140, 120) > stripeContrast(img, 100, 140, 120) * 0.8f)
        assertTrue(stripeContrast(out, 4, 50, 120) < stripeContrast(img, 4, 50, 120) * 0.5f)
    }

    @Test fun halationGlowsRedAroundTheLight() {
        val img = scene()
        val out = renderer.render(EditRenderer.Inputs(img), EditRecipe(effects = Effects(halation = 1f)))
        val near = out[34, 25]; val before = img[34, 25]
        assertTrue("no red glow next to the light", Px.r(near) - Px.r(before) > 8)
        assertTrue("glow should be red-orange", Px.r(near) - Px.r(before) > (Px.b(near) - Px.b(before)) * 2)
        // Far away from the light nothing changes much.
        assertTrue(abs(Px.r(out[200, 160]) - Px.r(img[200, 160])) < 6)
    }

    @Test fun bloomAndGlowBrightenAndKeepDarkCornersDark() {
        val img = scene()
        val bloom = renderer.render(EditRenderer.Inputs(img), EditRecipe(effects = Effects(bloom = 1f)))
        assertTrue(Px.luma(bloom[36, 36]) > Px.luma(img[36, 36]))
        val glow = renderer.render(EditRenderer.Inputs(img), EditRecipe(effects = Effects(glow = 1f)))
        assertTrue(Px.luma(glow[100, 100]) >= Px.luma(img[100, 100]) - 0.01f)
        assertTrue(stripeContrast(glow, 60, 180, 120) < stripeContrast(img, 60, 180, 120))
    }

    @Test fun untouchedRecipeIsBitExact() {
        val img = scene()
        val out = renderer.render(EditRenderer.Inputs(img), EditRecipe())
        assertArrayEquals(img.pixels, out.pixels)
    }

    @Test fun filmLookAddsHalationThroughTheRecipe() {
        val img = scene()
        val out = renderer.render(EditRenderer.Inputs(img), EditRecipe(look = LookId.FILM_STREET))
        assertNotEquals(img[34, 25], out[34, 25])
    }

    @Test fun importedLutIsAppliedWithIntensity() {
        val img = ArgbImage.filled(16, 16, Px.packF(255, 0.5f, 0.5f, 0.5f))
        val invert = Lut3D(2, floatArrayOf(1f, 1f, 1f, 0f, 1f, 1f, 1f, 0f, 1f, 0f, 0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f, 1f, 0f, 0f, 0f, 0f, 0f))
        val half = renderer.render(EditRenderer.Inputs(img, lut = invert), EditRecipe(lut = LutRef("x", "Invert", 0.5f)))
        assertEquals(128f, Px.r(half[3, 3]).toFloat(), 2f)
        val full = renderer.render(EditRenderer.Inputs(ArgbImage.filled(4, 4, Px.packF(255, 0.2f, 0.2f, 0.2f)), lut = invert), EditRecipe(lut = LutRef("x", "Invert", 1f)))
        assertEquals(204f, Px.r(full[1, 1]).toFloat(), 2f)
        // A missing LUT file must not break rendering.
        renderer.render(EditRenderer.Inputs(img, lut = null), EditRecipe(lut = LutRef("gone", "Gone")))
    }

    @Test fun recipeWithNewFieldsRoundTripsAndOldJsonStillLoads() {
        val r = EditRecipe(look = LookId.FILM_GOLD, lensBlur = LensBlur(0.5f, focus = FocusArea.ELLIPSE), motionBlur = MotionBlur(0.3f, 45f),
            lut = LutRef("a", "A", 0.7f), effects = Effects(halation = 0.2f, bloom = 0.3f, glow = 0.1f),
            grade = GlobalGrade.NEUTRAL.copy(curve = ToneCurve(master = ToneCurve.Companion.Preset.SOFT.points)))
        assertEquals(r, EditRecipe.fromJson(r.toJson()))
        val old = """{"look":"CIN","lookIntensity":0.8,"detail":{"sharpening":0.2}}"""
        val o = EditRecipe.fromJson(old)
        assertEquals(LookId.CIN, o.look); assertFalse(o.lensBlur.active); assertNull(o.lut)
    }

    // ---------------- Editor model ----------------

    @Test fun applyToSubjectEditsAManagedMask() {
        var r = EditRecipe()
        r = ApplyTarget.withGrade(r, ApplyTarget.SUBJECT) { it.copy(exposureEv = 0.5f) }
        r = ApplyTarget.withGrade(r, ApplyTarget.SUBJECT) { it.copy(contrast = 0.2f) }
        assertEquals(1, r.masks.size)
        assertEquals(MaskShape.Subject, r.masks[0].shape)
        assertEquals(0.5f, ApplyTarget.gradeOf(r, ApplyTarget.SUBJECT).exposureEv, 0f)
        assertEquals(GlobalGrade.NEUTRAL, r.grade)
        r = ApplyTarget.withGrade(r, ApplyTarget.WHOLE) { it.copy(exposureEv = 1f) }
        assertEquals(1f, r.grade.exposureEv, 0f)
        assertTrue(ApplyTarget.isManaged(r.masks[0]))
        // Brightening the subject brightens where the mask is and nowhere else.
        val img = ArgbImage.filled(60, 40, Px.packF(255, 0.4f, 0.4f, 0.4f))
        val out = renderer.render(EditRenderer.Inputs(img, personMask(60, 40)), ApplyTarget.withGrade(EditRecipe(), ApplyTarget.SUBJECT) { it.copy(exposureEv = 1f) })
        assertTrue(Px.luma(out[30, 20]) > Px.luma(img[30, 20]) + 0.1f)
        assertEquals(Px.luma(img[2, 20]), Px.luma(out[2, 20]), 0.01f)
    }

    @Test fun historyListsEveryEditAndRemovesOneAtATime() {
        val r = EditRecipe(look = LookId.VIB, grade = GlobalGrade.NEUTRAL.copy(exposureEv = 0.3f, temperature = 5f,
            curve = ToneCurve(master = ToneCurve.Companion.Preset.MATTE.points)),
            heals = listOf(HealSpot(0.5f, 0.5f, 0.02f)), lensBlur = LensBlur(0.4f), effects = Effects(grain = 0.2f, halation = 0.3f),
            geometry = Geometry(quarterTurns = 1))
        val steps = RecipeStep.of(r)
        assertEquals(listOf(RecipeStep.LOOK, RecipeStep.LIGHT, RecipeStep.COLOUR, RecipeStep.CURVE, RecipeStep.CROP, RecipeStep.HEAL,
            RecipeStep.LENS_BLUR, RecipeStep.FILM_FX, RecipeStep.EFFECTS), steps)
        val noCurve = RecipeStep.remove(r, RecipeStep.CURVE)
        assertFalse(RecipeStep.CURVE in RecipeStep.of(noCurve))
        assertEquals(0.3f, noCurve.grade.exposureEv, 0f)
        assertEquals(r.heals, noCurve.heals)
        var x = r
        steps.forEach { x = RecipeStep.remove(x, it) }
        assertTrue(RecipeStep.of(x).isEmpty())
        assertTrue(RecipeStep.of(EditRecipe()).isEmpty())
    }

    @Test fun pasteEditsKeepsTheTargetsCropAndSpots() {
        val src = EditRecipe(look = LookId.CIN, grade = GlobalGrade.NEUTRAL.copy(exposureEv = 0.4f), geometry = Geometry(straightenDeg = 3f),
            heals = listOf(HealSpot(0.1f, 0.1f, 0.02f)),
            masks = listOf(MaskAdjustment("r", "Radial", MaskShape.Radial(0.5f, 0.5f, 0.2f, 0.2f)), MaskAdjustment("s", "Sky", MaskShape.Sky)))
        val dst = EditRecipe(geometry = Geometry(quarterTurns = 2), heals = listOf(HealSpot(0.9f, 0.9f, 0.02f)))
        val p = RecipeTransfer.paste(src, dst)
        assertEquals(LookId.CIN, p.look); assertEquals(0.4f, p.grade.exposureEv, 0f)
        assertEquals(dst.geometry, p.geometry); assertEquals(dst.heals, p.heals)
        assertEquals(listOf("s"), p.masks.map { it.id })
        val all = RecipeTransfer.paste(src, dst, includeGeometry = true, includeHeals = true)
        assertEquals(src.geometry, all.geometry); assertEquals(src.heals, all.heals)
    }

    @Test fun savedLookShareCodeRoundTrips() {
        val r = EditRecipe(look = LookId.FILM_PORTRAIT, lookIntensity = 0.7f, geometry = Geometry(quarterTurns = 1), heals = listOf(HealSpot(0.2f, 0.2f, 0.01f)))
        val look = SavedLook.from("id1", "  Warm walk ", r, now = 5L)
        assertEquals("Warm walk", look.name)
        assertTrue(look.recipe.geometry.isIdentity); assertTrue(look.recipe.heals.isEmpty())
        val code = look.toShareCode()
        assertTrue(code.startsWith(SavedLook.SHARE_PREFIX)); assertTrue("QR codes hold about 2 KB", code.length < 1500)
        assertEquals(look, SavedLook.fromShareCode(code))
        assertEquals("My look", SavedLook.from("x", " ", r).name)
        assertThrows(IllegalArgumentException::class.java) { SavedLook.fromShareCode("hello") }
    }

    @Test fun favesPreferPinnedThenMostUsed() {
        assertEquals(EditorTool.DEFAULT_FAVES, Faves.rank(emptyMap(), emptyList()))
        val usage = mapOf(EditorTool.CURVE to 9, EditorTool.HEAL to 3, EditorTool.LIGHT to 3)
        val f = Faves.rank(usage, listOf(EditorTool.LENS_BLUR))
        assertEquals(listOf(EditorTool.LENS_BLUR, EditorTool.CURVE, EditorTool.LIGHT, EditorTool.HEAL, EditorTool.ENHANCE), f)
        assertEquals(usage, Faves.decode(Faves.encode(usage)))
        assertEquals(listOf(EditorTool.HSL), Faves.decodePinned("HSL,BOGUS"))
        assertTrue(Faves.decode("garbage").isEmpty())
    }

    @Test fun everyToolBelongsToAGroupAndEveryStepToATool() {
        ToolGroup.entries.forEach { assertTrue(EditorTool.inGroup(it).isNotEmpty()) }
        assertEquals(EditorTool.entries.size, ToolGroup.entries.sumOf { EditorTool.inGroup(it).size })
        RecipeStep.entries.forEach { assertNotNull(it.tool) }
    }

    @Test fun opticalEffectsAreFastOnALargeImage() {
        val big = ArgbImage(4000, 3000, IntArray(12_000_000) { if (it % 7 == 0) -1 else 0xFF404040.toInt() })
        val t0 = System.nanoTime()
        renderer.render(EditRenderer.Inputs(big), EditRecipe(lensBlur = LensBlur(1f, bokeh = 1f), effects = Effects(bloom = 0.5f, halation = 0.5f)))
        val ms = (System.nanoTime() - t0) / 1e6
        assertTrue("12 MP lens blur + bloom + halation took $ms ms", ms < 20_000)
    }
}

class AutoAdjustTest {
    @Test fun darkPhotoIsBrightened() {
        val dark = ArgbImage.filled(100, 80, Px.packF(255, 0.12f, 0.12f, 0.12f))
        val g = AutoAdjust.light(dark, GlobalGrade.NEUTRAL)
        assertTrue(g.exposureEv > 0.5f)
        val bright = ArgbImage.filled(100, 80, Px.packF(255, 0.85f, 0.85f, 0.85f))
        assertTrue(AutoAdjust.light(bright, GlobalGrade.NEUTRAL).exposureEv < -0.3f)
    }

    @Test fun blueCastIsWarmedAndGreenCastGetsMagenta() {
        val blue = ArgbImage.filled(100, 80, Px.packF(255, 0.4f, 0.5f, 0.7f))
        val g = AutoAdjust.colour(blue, GlobalGrade.NEUTRAL)
        assertTrue(g.temperature > 5f)
        val green = ArgbImage.filled(100, 80, Px.packF(255, 0.45f, 0.6f, 0.45f))
        assertTrue(AutoAdjust.colour(green, GlobalGrade.NEUTRAL).tint > 5f)
        val grey = ArgbImage.filled(100, 80, Px.packF(255, 0.5f, 0.5f, 0.5f))
        val n = AutoAdjust.colour(grey, GlobalGrade.NEUTRAL)
        assertEquals(0f, n.temperature, 0.5f); assertEquals(0f, n.tint, 0.5f)
    }

    @Test fun autoWarmingActuallyNeutralisesTheCast() {
        val blue = ArgbImage.filled(64, 64, Px.packF(255, 0.4f, 0.5f, 0.7f))
        val out = EditRenderer().render(EditRenderer.Inputs(blue), EditRecipe(grade = AutoAdjust.colour(blue, GlobalGrade.NEUTRAL)))
        val p = out[10, 10]
        assertTrue("still too blue: ${Px.r(p)},${Px.g(p)},${Px.b(p)}", Px.b(p) - Px.r(p) < (0.7f - 0.4f) * 255 * 0.6f)
    }
}
