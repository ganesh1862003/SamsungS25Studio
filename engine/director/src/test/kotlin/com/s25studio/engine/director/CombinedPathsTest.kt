package com.s25studio.engine.director

import com.s25studio.core.model.CameraMode
import com.s25studio.core.model.DriveMode
import com.s25studio.core.model.LookId
import com.s25studio.core.model.TestDevices
import com.s25studio.engine.imaging.ArgbImage
import com.s25studio.engine.imaging.EditRecipe
import com.s25studio.engine.imaging.EditRenderer
import com.s25studio.engine.imaging.FloatPlane
import com.s25studio.engine.imaging.PortraitBlur
import com.s25studio.engine.imaging.PortraitFinish
import com.s25studio.engine.imaging.Px
import com.s25studio.engine.imaging.SkinFinish
import com.s25studio.engine.imaging.computational.FaceLift
import com.s25studio.engine.imaging.computational.HdrFusion
import com.s25studio.engine.imaging.computational.Stacker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.pow

/**
 * The portrait finish (blur, backlit-face light, skin, mirror) on top of every way a photo is made
 * (one frame, the low-light merge of shifted frames, the bright-background HDR merge), for the
 * user's people photos: a backlit selfie, a dim party, a sunset portrait, a daylight travel shot
 * and a dim restaurant portrait. Each path and the finish were tested on their own; this checks
 * them together, as CapturePipeline.saveProcessed runs them.
 */
class CombinedPathsTest {
    private val w = 320; private val h = 400
    private val face = FaceLift.Box(0.35f, 0.22f, 0.65f, 0.50f)
    private val s25 = TestDevices.GalaxyS25

    private fun inPerson(x: Float, y: Float): Boolean {
        fun oval(cx: Float, cy: Float, rx: Float, ry: Float) = ((x - cx) / rx).let { it * it } + ((y - cy) / ry).let { it * it } < 1f
        return oval(0.5f, 0.36f, 0.16f, 0.17f) || (y > 0.55f && abs(x - 0.5f) < 0.3f)
    }

    /** A person (skin, dark hair and eyes, blue shirt) lit at [personEv] before a textured background at [bgEv]. */
    private fun scene(personEv: Double, bgEv: Double, warm: Boolean = false) = SimScene.of(w, h) { x, y, o ->
        fun oval(cx: Float, cy: Float, rx: Float, ry: Float) = ((x - cx) / rx).let { it * it } + ((y - cy) / ry).let { it * it } < 1f
        val p = SimScene.ev(personEv); val b = SimScene.ev(bgEv)
        val c = when {
            oval(0.44f, 0.37f, 0.025f, 0.012f) || oval(0.56f, 0.37f, 0.025f, 0.012f) -> floatArrayOf(0.02f, 0.02f, 0.02f)
            oval(0.5f, 0.38f, 0.12f, 0.13f) -> floatArrayOf(0.62f, 0.42f, 0.32f)
            oval(0.5f, 0.36f, 0.16f, 0.17f) -> floatArrayOf(0.03f, 0.025f, 0.02f)
            y > 0.55f && abs(x - 0.5f) < 0.3f -> floatArrayOf(0.08f, 0.15f, 0.4f)
            else -> null
        }
        if (c != null) { o[0] = c[0] * p * 5; o[1] = c[1] * p * 5; o[2] = c[2] * p * 5 }
        else {
            val t = 0.5f + 0.8f * SimScenes.fbm(x * 9, y * 9, 3) + (if (((x * 24).toInt() + (y * 18).toInt()) % 2 == 0) 0.4f else 0f)
            o[0] = b * t * (if (warm) 1.5f else 1f); o[1] = b * t; o[2] = b * t * (if (warm) 0.6f else 1.1f)
        }
    }

    private val scenes = mapOf(
        "backlit selfie" to scene(6.0, 11.0),
        "dim party" to scene(3.0, 2.0),
        "sunset portrait" to scene(7.0, 11.0, warm = true),
        "daylight travel" to scene(12.0, 12.5),
        "dim restaurant" to scene(4.0, 4.0, warm = true),
    )

    /** The three ways a photo is made, in sensor frames the reference of which is the first. */
    private fun paths(s: SimScene): Map<String, ArgbImage> {
        val cam = SimCamera(s25.wide)
        val (iso, t) = cam.auto(s)
        val single = cam.shoot(s, iso, t)
        val st = Stacker(Stacker.Mode.DENOISE, align = true, noiseSigma = 0.03f, maxFrames = 4)
        val tm = minOf(t, 20_000_000L); val im = (iso * t.toDouble() / tm).toInt().coerceAtMost(3200)
        listOf(0 to 0, 3 to -2, -4 to 1, 2 to 3).forEach { (dx, dy) -> st.add(cam.shoot(s, im, tm, dx, dy)) }
        val hdr = HdrFusion.fuse(listOf(-2.0, -1.0, 0.0).map { cam.shoot(s, iso, (t * 2.0.pow(it)).toLong()) }, normal = 2)
        return mapOf("single" to single, "merge" to st.result(), "hdr" to hdr)
    }

    private fun mask(): FloatPlane = FloatPlane(w, h, FloatArray(w * h) { i -> if (inPerson((i % w + 0.5f) / w, (i / w + 0.5f) / h)) 1f else 0f })
    private fun depth(m: FloatPlane) = FloatPlane(w, h, FloatArray(w * h) { if (m.data[it] > 0.5f) 0.8f else 0.1f })

    private fun meanLuma(i: ArgbImage, x0: Float, y0: Float, x1: Float, y1: Float): Double {
        var s = 0.0; var n = 0
        for (y in (y0 * i.height).toInt() until (y1 * i.height).toInt()) for (x in (x0 * i.width).toInt() until (x1 * i.width).toInt()) { s += Px.luma(i[x, y]); n++ }
        return s / n
    }
    private fun detail(i: ArgbImage, x0: Int, y0: Int, x1: Int, y1: Int): Double {
        var s = 0.0; var n = 0
        for (y in y0 until y1) for (x in x0 until x1 - 1) { s += abs(Px.luma(i[x, y]) - Px.luma(i[x + 1, y])); n++ }
        return s / n
    }
    private fun clipped(i: ArgbImage) = i.pixels.count { ((it shr 16) and 255) >= 254 && ((it shr 8) and 255) >= 254 && (it and 255) >= 254 }.toDouble() / i.pixels.size

    @Test fun thePortraitFinishWorksOnEveryWayAPhotoIsMade() {
        val m = mask(); val d = depth(m); val faces = listOf(face)
        val looks = listOf(LookId.NAT, LookId.CIN, LookId.VIB, LookId.FILM_PORTRAIT)
        val problems = mutableListOf<String>()
        var renders = 0
        for ((sceneName, s) in scenes) for ((pathName, shot) in paths(s)) {
            val shotClip = clipped(shot)
            val eyesBefore = detail(shot, (0.40f * w).toInt(), (0.355f * h).toInt(), (0.60f * w).toInt(), (0.385f * h).toInt())
            val bgBefore = detail(shot, 5, 10, 70, 120)
            for (look in looks) for (blur in listOf(PortraitBlur.OFF, PortraitBlur.MEDIUM)) for (skin in SkinFinish.entries) {
                val name = "$sceneName / $pathName / $look / blur ${blur.title} / skin ${skin.title}"
                val plan = PortraitFinish.plan(CameraMode.PORTRAIT, null, DriveMode.SINGLE, look, front = false, blur = blur, skin = skin, mirrorSelfies = false)
                val r = plan.recipe(EditRecipe(look = look), shot, faces, m)
                val inputs = EditRenderer.Inputs(shot, m, depth = d, faces = faces)
                val out = EditRenderer().render(inputs, r); renders++
                // The recipe is saved with the photo; re-opening it in the editor must give the same picture.
                if (EditRecipe.fromJson(r.toJson()) != r) problems += "$name: recipe does not round-trip"
                if (out.pixels.any { (it ushr 24) != 255 }) problems += "$name: transparent pixels"
                val faceLuma = meanLuma(out, 0.42f, 0.40f, 0.58f, 0.48f)
                if (faceLuma !in 0.18..0.90) problems += "$name: face brightness %.2f".format(faceLuma)
                if (clipped(out) > shotClip + 0.03) problems += "$name: clipped %.3f, was %.3f".format(clipped(out), shotClip)
                val eyes = detail(out, (0.40f * w).toInt(), (0.355f * h).toInt(), (0.60f * w).toInt(), (0.385f * h).toInt())
                if (eyes < eyesBefore * 0.6) problems += "$name: eyes lost detail %.4f -> %.4f".format(eyesBefore, eyes)
                if (blur != PortraitBlur.OFF) {
                    if (!r.lensBlur.active) problems += "$name: no blur although a person was found"
                    val bg = detail(out, 5, 10, 70, 120)
                    val bgNoBlur = detail(EditRenderer().render(inputs, r.copy(lensBlur = EditRecipe().lensBlur)), 5, 10, 70, 120)
                    if (bgBefore > 0.01 && bg > bgNoBlur * 0.8) problems += "$name: background not blurred %.4f vs %.4f".format(bg, bgNoBlur)
                }
                // Backlit-face light never darkens the face.
                if (r.portrait.faceLight > 0f) {
                    val without = EditRenderer().render(inputs, r.copy(portrait = r.portrait.copy(faceLight = 0f)))
                    if (faceLuma < meanLuma(without, 0.42f, 0.40f, 0.58f, 0.48f) - 0.005) problems += "$name: face light darkened the face"
                }
            }
        }
        assertTrue("$renders renders, ${problems.size} problems:\n" + problems.take(40).joinToString("\n"), problems.isEmpty())
    }

    @Test fun backlitFacesAreLiftedOnEveryPathAndDimFacesAreNot() {
        val m = mask(); val faces = listOf(face)
        for ((sceneName, s) in scenes) for ((pathName, shot) in paths(s)) {
            val r = PortraitFinish(faceLight = true).recipe(EditRecipe(look = LookId.NAT), shot, faces, m)
            val backlit = sceneName == "backlit selfie" || sceneName == "sunset portrait"
            // The HDR merge already brings the face up, so it may need little or none.
            if (backlit && pathName == "single") assertTrue("$sceneName / $pathName: face light ${r.portrait.faceLight}", r.portrait.faceLight > 0f)
            if (!backlit) assertEquals("$sceneName / $pathName: no backlight, no lift", 0f, r.portrait.faceLight, 0.05f)
        }
    }

    @Test fun mirroredSelfiesMatchTheUnmirroredPhotoFlippedOnEveryPath() {
        val m = mask(); val d = depth(m); val faces = listOf(face)
        for ((sceneName, s) in scenes) for ((pathName, shot) in paths(s)) {
            fun render(mirror: Boolean): ArgbImage {
                val f = PortraitFinish.plan(CameraMode.PORTRAIT, null, DriveMode.SINGLE, LookId.NAT, front = true, blur = PortraitBlur.MEDIUM, skin = SkinFinish.NATURAL, mirrorSelfies = mirror)
                return EditRenderer().render(EditRenderer.Inputs(shot, m, depth = d, faces = faces), f.recipe(EditRecipe(look = LookId.NAT), shot, faces, m))
            }
            val a = render(false); val b = render(true)
            var worst = 0
            for (y in 0 until h step 7) for (x in 0 until w step 5) {
                val p = a[x, y]; val q = b[w - 1 - x, y]
                worst = maxOf(worst, abs(((p shr 16) and 255) - ((q shr 16) and 255)), abs(((p shr 8) and 255) - ((q shr 8) and 255)), abs((p and 255) - (q and 255)))
            }
            assertTrue("$sceneName / $pathName: mirrored differs by $worst levels", worst <= 3)
        }
    }
}
