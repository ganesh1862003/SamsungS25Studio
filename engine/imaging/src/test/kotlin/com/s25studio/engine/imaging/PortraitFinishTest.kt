package com.s25studio.engine.imaging

import com.s25studio.core.model.CameraMode
import com.s25studio.core.model.DriveMode
import com.s25studio.core.model.LookId
import com.s25studio.engine.imaging.computational.FaceLift
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

/** Portraits and selfies: skin found for every skin tone, backlit faces, background blur, and what each photo gets. */
class PortraitFinishTest {
    /** From very light to very dark skin, as sRGB in even light. */
    private val tones = listOf(0xF1D3C0, 0xE0AC8A, 0xC68A5E, 0x9A6440, 0x6B4229, 0x43291C)
    private val w = 480; private val h = 640
    private val face = FaceLift.Box(0.35f, 0.25f, 0.65f, 0.55f)

    /** A head with dark hair and eyes and a blue shirt before a striped wall of brightness [wall]; [light] scales the person. */
    private fun portrait(skin: Int, wall: Int, light: Float = 1f): Pair<ArgbImage, FloatPlane> {
        val rnd = Random(5); val mask = FloatPlane(w, h)
        val img = ArgbImage(w, h, IntArray(w * h) { i ->
            val x = (i % w + 0.5f) / w; val y = (i / w + 0.5f) / h
            fun oval(cx: Float, cy: Float, rx: Float, ry: Float) = ((x - cx) / rx).let { it * it } + ((y - cy) / ry).let { it * it } < 1f
            val c = when {
                oval(0.44f, 0.37f, 0.03f, 0.015f) || oval(0.56f, 0.37f, 0.03f, 0.015f) -> 0x15100E
                oval(0.5f, 0.41f, 0.14f, 0.15f) -> skin
                oval(0.5f, 0.36f, 0.19f, 0.2f) -> 0x120E0C
                y > 0.62f && abs(x - 0.5f) < 0.35f -> 0x2A4A8A
                else -> -1
            }
            val n = rnd.nextInt(-3, 4)
            val lit = { v: Int -> (v * light).toInt() + n }
            val v = wall + (if ((i % w / 8) % 2 == 0) -35 else 0) + n
            if (c >= 0) mask.data[i] = 1f
            if (c >= 0) Px.pack(255, lit((c shr 16) and 255), lit((c shr 8) and 255), lit(c and 255)) else Px.pack(255, v, v, v)
        })
        return img to mask
    }

    private fun mean(p: FloatPlane, x0: Float, y0: Float, x1: Float, y1: Float): Float {
        var s = 0f; var n = 0
        for (y in (y0 * p.height).toInt() until (y1 * p.height).toInt()) for (x in (x0 * p.width).toInt() until (x1 * p.width).toInt()) { s += p[x, y]; n++ }
        return s / n
    }

    @Test fun everySkinToneIsFoundAsSkinAndHairShirtAndWallAreNot() {
        for (t in tones) for (light in listOf(1f, 0.7f)) {
            val (img, mask) = portrait(t, 150, light)
            for (m in listOf(mask, null)) {
                val r = FaceRegions.find(img, listOf(face), m)!!
                val name = "%06X at %.1f, mask ${m != null}".format(t, light)
                assertTrue("$name: cheeks ${mean(r.skin, 0.45f, 0.42f, 0.55f, 0.5f)}", mean(r.skin, 0.45f, 0.42f, 0.55f, 0.5f) > 0.8f)
                assertTrue("$name: hair", mean(r.skin, 0.45f, 0.18f, 0.55f, 0.23f) < 0.15f)
                assertTrue("$name: shirt", mean(r.skin, 0.3f, 0.7f, 0.7f, 0.95f) < 0.05f)
                if (m != null) assertTrue("$name: wall", mean(r.skin, 0f, 0f, 0.2f, 0.5f) < 0.05f)
            }
        }
    }

    @Test fun darkSkinInEvenLightIsLeftAloneAndBacklitFacesAreBrightened() {
        for (t in tones) {
            val (even, m1) = portrait(t, 110)
            assertEquals("%06X in even light".format(t), 0f, FaceRegions.backlitFaceLight(even, listOf(face), m1), 0f)
            // The same person against a bright window, underexposed by about 1.5 stops.
            val (back, m2) = portrait(t, 254, 0.5f)
            val v = FaceRegions.backlitFaceLight(back, listOf(face), m2)
            assertTrue("%06X backlit: $v".format(t), v in 0.05f..0.6f || (t == tones[0] && v == 0f))
            if (v == 0f) continue
            val out = EditRenderer().render(EditRenderer.Inputs(back, m2, faces = listOf(face)), EditRecipe(portrait = PortraitSettings(faceLight = v)))
            assertTrue("face brighter", FaceLift.faceLuma(out, listOf(face))!! > FaceLift.faceLuma(back, listOf(face))!! + 0.01)
            assertEquals("the window stays as it was", back[10, 300], out[10, 300])
        }
    }

    private fun contrast(img: ArgbImage, x0: Int, x1: Int, y: Int): Float { val v = (x0 until x1).map { Px.luma(img[it, y]) }; return v.max() - v.min() }

    @Test fun backgroundBlursWithDistanceAndThePersonStaysSharp() {
        val (img, mask) = portrait(tones[2], 170)
        // The wall is far behind at the top and comes up to the person's distance at the bottom, like a floor.
        val depth = FloatPlane(48, 64, FloatArray(48 * 64) { i -> val y = i / 48 / 63f; if (mask.sample(i % 48 * 10f, i / 48 * 10f) > 0.5f) 0.9f else 0.05f + 0.85f * y * y * y })
        val out = EditRenderer().render(EditRenderer.Inputs(img, mask, depth = depth, faces = listOf(face)), EditRecipe(lensBlur = LensBlur(0.6f, 0f, 0.3f)))
        for (y in 160 until 330 step 7) for (x in 190 until 290 step 7) assertEquals("face at $x,$y", img[x, y], out[x, y])
        assertTrue("far wall is blurred", contrast(out, 5, 60, 60) < contrast(img, 5, 60, 60) * 0.35f)
        assertTrue("floor at the person's distance stays sharp", contrast(out, 5, 50, 636) > contrast(img, 5, 50, 636) * 0.8f)
        // The person's dark hair must not leak into the wall as a dark halo.
        val wall = (5 until 40).map { Px.luma(out[it, 230]) }.average()
        val rim = (0 until 14).map { Px.luma(out[130 - it, 230]) }.average()
        assertEquals("no halo beside the hair", wall, rim, 0.05)
    }

    @Test fun aBrightWallKeepsItsBrightnessWhenBlurred() {
        for (wall in listOf(200, 225, 245)) {
            val (img, mask) = portrait(tones[4], wall)
            val depth = FloatPlane(w, h, FloatArray(w * h) { if (mask.data[it] > 0.5f) 0.8f else 0.1f })
            val out = EditRenderer().render(EditRenderer.Inputs(img, mask, depth = depth, faces = listOf(face)), EditRecipe(lensBlur = LensBlur(0.6f, 0f, 0.3f)))
            fun wallLuma(i: ArgbImage) = (0 until 80).flatMap { x -> (100 until 200).map { y -> Px.luma(i[x, y]) } }.average()
            assertEquals("wall $wall", wallLuma(img), wallLuma(out), 0.05)
        }
    }

    @Test fun whatThePersonHoldsAndASecondHeadTheMaskMissedStaySharp() {
        val (img, mask) = portrait(tones[3], 170)
        val depth = FloatPlane(w, h, FloatArray(w * h) { if (mask.data[it] > 0.5f) 0.8f else 0.1f })
        for (y in 300 until 400) for (x in 20 until 110) depth[x, y] = 0.85f // something held out towards the camera
        val out = EditRenderer().render(EditRenderer.Inputs(img, mask, depth = depth, faces = listOf(face)), EditRecipe(lensBlur = LensBlur(0.6f, 0f)))
        assertTrue(contrast(out, 45, 85, 350) > contrast(img, 45, 85, 350) * 0.8f)
        val gone = mask.copy(); for (y in 0 until 380) for (x in 0 until w) gone[x, y] = 0f // the mask lost the head
        val out2 = EditRenderer().render(EditRenderer.Inputs(img, gone, depth = depth, faces = listOf(face)), EditRecipe(lensBlur = LensBlur(0.6f, 0f)))
        assertEquals(img[212, 237], out2[212, 237])
    }

    @Test fun looksSharpenTheSceneButNotSkin() {
        val (img, mask) = portrait(tones[1], 150)
        fun rough(i: ArgbImage, x0: Int, y0: Int): Double { var s = 0.0; for (y in y0 until y0 + 30) for (x in x0 until x0 + 40) s += abs(Px.luma(i[x, y]) - Px.luma(i[x + 1, y])); return s }
        val with = EditRenderer().render(EditRenderer.Inputs(img, mask, faces = listOf(face)), EditRecipe(look = LookId.VIB))
        val without = EditRenderer().render(EditRenderer.Inputs(img, mask), EditRecipe(look = LookId.VIB))
        assertTrue("skin is calmer", rough(with, 220, 275) < rough(without, 220, 275))
        assertEquals("the wall is the same", rough(without, 10, 100), rough(with, 10, 100), 1e-3)
    }

    @Test fun mirroredSelfiesFlipThePictureWithItsMasks() {
        val (img, mask) = portrait(tones[2], 170)
        val f = PortraitFinish(blur = 0.5f, mirror = true)
        val r = f.recipe(EditRecipe(), img, listOf(face), mask)
        val out = EditRenderer().render(EditRenderer.Inputs(img, mask, faces = listOf(face)), r)
        for (y in 170 until 320 step 11) for (x in 200 until 280 step 9) assertEquals(img[x, y], out[w - 1 - x, y])
        assertEquals(r, EditRecipe.fromJson(r.toJson()))
        assertTrue(f.note(r)!!.contains("mirrored"))
    }

    @Test fun eachPhotoGetsOnlyWhatFitsIt() {
        fun plan(mode: CameraMode, preset: String? = null, drive: DriveMode = DriveMode.SINGLE, look: LookId = LookId.NAT, front: Boolean = false, mirror: Boolean = false) =
            PortraitFinish.plan(mode, preset, drive, look, front, PortraitBlur.MEDIUM, SkinFinish.NATURAL, mirror)
        for (m in CameraMode.entries) for (d in DriveMode.entries) for (front in listOf(false, true)) {
            val p = plan(m, drive = d, front = front)
            if (m != CameraMode.PORTRAIT) assertEquals("$m must not blur", 0f, p.blur, 0f)
            assertFalse("$m mirrors only when asked", p.mirror)
        }
        assertEquals(0.45f, plan(CameraMode.PORTRAIT, "portrait.classic", front = true).blur, 0f)
        assertEquals(0f, plan(CameraMode.PORTRAIT, "portrait.group").blur, 0f)
        assertEquals(0f, plan(CameraMode.PORTRAIT, drive = DriveMode.BURST).blur, 0f)
        assertTrue(plan(CameraMode.AUTO_SCENE, front = true, mirror = true).mirror)
        assertFalse("the back camera is never mirrored", plan(CameraMode.AUTO_SCENE, mirror = true).mirror)
        assertFalse("no look: the camera's own picture", plan(CameraMode.AUTO_SCENE, look = LookId.NONE).needsFaces)
        // No people: nothing changes.
        val (img, _) = portrait(tones[0], 200)
        val base = EditRecipe(look = LookId.NAT)
        assertEquals(base, PortraitFinish(faceLight = true, skin = SkinFinish.SOFT).recipe(base, img, emptyList(), null))
        assertNull(PortraitFinish(faceLight = true).note(base))
    }

    @Test fun autoSceneBlursLightlyAndOnlyWhenThePhotoShowsAPortrait() {
        fun plan(mode: CameraMode = CameraMode.AUTO_SCENE, preset: String? = null, drive: DriveMode = DriveMode.SINGLE, look: LookId = LookId.NAT, blur: PortraitBlur = PortraitBlur.STRONG, portrait: Boolean = true) =
            PortraitFinish.plan(mode, preset, drive, look, false, blur, SkinFinish.NATURAL, false, portrait)
        assertEquals(PortraitBlur.LIGHT.amount, plan().blur, 0f)
        assertEquals("off in Settings", 0f, plan(blur = PortraitBlur.OFF).blur, 0f)
        for (p in listOf(plan(portrait = false), plan(preset = "food.table"), plan(drive = DriveMode.BURST), plan(look = LookId.NONE), plan(CameraMode.FOOD))) assertEquals(0f, p.blur, 0f)
        assertEquals("Portrait mode keeps its own strength", 0.75f, plan(CameraMode.PORTRAIT, "portrait.classic").blur, 0f)
        val near = FaceLift.Box(0.35f, 0.25f, 0.65f, 0.55f); val far = FaceLift.Box(0.1f, 0.3f, 0.14f, 0.34f)
        assertTrue(plan().blurs(listOf(near, far)))
        assertFalse("nobody", plan().blurs(emptyList()))
        assertFalse("too small", plan().blurs(listOf(far)))
        assertFalse("a group", plan().blurs(listOf(near, near, near)))
        assertTrue("Portrait mode always looks for the person", plan(CameraMode.PORTRAIT).blurs(emptyList()))
        val (img, mask) = portrait(tones[2], 170)
        assertEquals(0f, plan().recipe(EditRecipe(look = LookId.NAT), img, emptyList(), mask).lensBlur.amount, 0f)
        assertEquals(0.25f, plan().recipe(EditRecipe(look = LookId.NAT), img, listOf(near), mask).lensBlur.amount, 0f)
    }
}
