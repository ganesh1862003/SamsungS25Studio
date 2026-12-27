package com.s25studio.engine.director

import com.s25studio.core.model.FaceBox
import com.s25studio.core.model.FrameStats
import com.s25studio.core.model.LensInfo
import com.s25studio.core.model.LightSpot
import com.s25studio.core.model.LightingProfile
import com.s25studio.core.model.LookId
import com.s25studio.core.model.SceneLabel
import com.s25studio.core.model.SceneObservation
import com.s25studio.core.model.SceneRegions
import com.s25studio.core.model.SubjectType
import com.s25studio.core.model.TestDevices
import com.s25studio.engine.exposure.ExposureEngine
import com.s25studio.engine.exposure.HandheldNight
import com.s25studio.engine.imaging.ArgbImage
import com.s25studio.engine.imaging.EditRecipe
import com.s25studio.engine.imaging.EditRenderer
import com.s25studio.engine.imaging.FrameStatistics
import com.s25studio.engine.imaging.Px
import com.s25studio.engine.imaging.computational.Gain
import com.s25studio.engine.imaging.computational.HdrFusion
import com.s25studio.engine.imaging.computational.MoonShot
import com.s25studio.engine.imaging.computational.Stacker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * The user's own subjects, simulated from the light in the scene to the saved photo ([SimCamera]). The moon
 * and the sun are here because both came out wrong with the parts each passing their own tests: the moon as
 * a white disc at every zoom, a merged sunset with two suns and a black patch of land.
 * Set S25_SIM_OUT to a folder to get the pictures.
 */
class FavouritePhotosTest {
    private val s25 = TestDevices.GalaxyS25
    private fun lensAt(zoom: Float): LensInfo = if (zoom >= 3f) s25.tele else s25.wide

    private fun save(name: String, im: ArgbImage) {
        val dir = File(System.getenv("S25_SIM_OUT") ?: return).also { it.mkdirs() }
        val b = java.awt.image.BufferedImage(im.width, im.height, java.awt.image.BufferedImage.TYPE_INT_RGB)
        b.setRGB(0, 0, im.width, im.height, im.pixels, 0, im.width)
        javax.imageio.ImageIO.write(b, "png", File(dir, "$name.png"))
    }
    private fun natural(im: ArgbImage) = EditRenderer().render(EditRenderer.Inputs(im), EditRecipe(look = LookId.NAT))

    /** What CapturePipeline.moon does, frame by frame. Null when no frame shows the moon. */
    private fun moonPhoto(scene: SimScene, zoom: Float): ArgbImage? {
        val lens = lensAt(zoom); val cam = SimCamera(lens); val focal = 22.5 * zoom
        val (ai, an) = cam.auto(scene)
        val spots = AutoSceneGuard.moonSpots(obs(FrameStatistics().analyzeArgb(cam.shoot(scene, ai, an)), null), focal)
        val looks = ExposureEngine.moonLooks(lens, spots, ai * (an / 1e9))
        var got: Pair<MoonShot.Found, Double>? = null; val givenUp = mutableSetOf<LightSpot?>(); var tried = 0
        for (l in looks) {
            if (l.spot in givenUp) continue
            if (tried++ == 3) break
            val (i, t) = ExposureEngine.moonFrame(lens, l.light)!!
            val look = MoonShot.look(cam.shoot(scene, i, t), focal, l.spot?.let { it.x to it.y })
            if (look.moon != null) { got = look.moon!! to l.light; break }
            if (!look.dark) givenUp += l.spot
        }
        val (at, light) = got ?: return null
        val (iso, t) = ExposureEngine.moonFrame(lens, light * 2.0.pow(MoonShot.correctionEv(at)))!!
        val n = MoonShot.frames(iso)
        val shots = (0 until n).map { cam.shoot(scene, iso, t, it % 3, -(it % 2)) }.mapNotNull { im -> MoonShot.find(im, focal, at.cx / im.width to at.cy / im.height)?.let { im to it } }
        assertEquals("the moon is found in every frame", n, shots.size)
        val patch = MoonShot.merge(shots.map { (im, f) -> MoonShot.crop(im, f) })
        val plan = HandheldNight.plan(ai, an, lens, false, focal)!!
        val town = MoonShot.hasForeground(cam.shoot(scene, plan.iso, plan.shutterNs, 4), shots[0].second)
        if (!town && iso < MoonShot.NOISY_ISO) return natural(MoonShot.alone(shots[0].first, shots[0].second, patch))
        val (ni, nt) = if (town) plan.iso to plan.shutterNs else iso to t
        val gain = if (town) plan.gainEv else 0.0
        val st = Stacker(Stacker.Mode.DENOISE, noiseSigma = 0.03f, maxFrames = plan.frames)
        (0 until plan.frames).map { cam.shoot(scene, ni, nt, 4 + it % 3, it % 2) }.forEach(st::add)
        val night = st.result(); Gain.apply(night, gain)
        val dim = kotlin.math.log2(ni * nt * 2.0.pow(gain) / (iso.toDouble() * t)) < MoonShot.DIM_STOPS
        assertTrue("the moon's disc is found in the night photo", MoonShot.into(night, shots[0].second, patch, focal, dim))
        return natural(night)
    }

    /** Brightness differences within the moon's disc (standard deviation) and the share of it that is washed out. */
    private fun disc(im: ArgbImage, zoom: Float, dx: Int = 0): Pair<Double, Double> {
        val r = SimScenes.moonWidth(zoom) * im.width / 2 * 0.8f; val cx = 0.52f * im.width - dx; val cy = 0.36f * im.height
        var s = 0.0; var s2 = 0.0; var n = 0; var white = 0
        for (y in 0 until im.height) for (x in 0 until im.width) if (hypot(x - cx, y - cy) < r) { val l = Px.luma(im[x, y]).toDouble(); s += l; s2 += l * l; n++; if (l > 0.98) white++ }
        return sqrt(s2 / n - (s / n) * (s / n)) to white.toDouble() / n
    }

    @Test fun theMoonHasItsDetailAtEveryZoom() {
        for (zoom in listOf(3f, 5f, 10f)) for (town in listOf(false, true)) {
            val scene = SimScenes.moon(zoom, town)
            val out = moonPhoto(scene, zoom); assertNotNull("${zoom}x, town $town: the moon is recognised", out)
            save("moon-${zoom.toInt()}x-${if (town) "town" else "sky"}", out!!)
            val (detail, white) = disc(out, zoom, if (town) 4 else 0)
            assertTrue("${zoom}x, town $town: seas and craters show, spread %.3f".format(detail), detail > 0.06)
            assertTrue("${zoom}x, town $town: %.0f%% of the disc is washed out".format(white * 100), white < 0.05)
            // The roofs stay as bright as the night merge makes them.
            if (town) { var lit = 0; for (x in 0 until out.width) if (Px.luma(out[x, 700]) > 0.6f) lit++; assertTrue("lit windows are still there: $lit", lit > 20) }
        }
    }

    @Test fun aCrescentAndALowHazyMoonAreFoundToo() {
        for (zoom in listOf(3f, 10f)) {
            save("moon-${zoom.toInt()}x-crescent", moonPhoto(SimScenes.moon(zoom, false, moonEv = 12.5, crescent = true), zoom) ?: throw AssertionError("crescent at ${zoom}x not found"))
            val hazy = moonPhoto(SimScenes.moon(zoom, false, moonEv = 11.0), zoom) ?: throw AssertionError("hazy moon at ${zoom}x not found")
            assertTrue("a low, hazy moon is brightened", disc(hazy, zoom).first > 0.06)
        }
    }

    /** The user's low orange moon: seen in the live view, found, and with detail, colour and a dark sky in the photo. */
    @Test fun aLowOrangeMoonIsSeenAndKeepsItsColour() {
        for (zoom in listOf(3f, 10f)) for (street in listOf(false, true)) for (ev in listOf(3.6, 4.6, 7.0)) {
            val name = "${zoom.toInt()}x, street $street, EV $ev"
            val scene = SimScenes.lowMoon(zoom, street, ev); val cam = SimCamera(lensAt(zoom)); val (iso, t) = cam.auto(scene)
            val view = cam.shoot(scene, iso, t); val st = FrameStatistics().analyzeArgb(view)
            save("low-${zoom.toInt()}x-$street-$ev-view", view)
            assertTrue("$name: seen without any label; spots ${st.spots}", AutoSceneGuard.maybeMoon(obs(st, null), SubjectType.STREET, cam.evOf(iso, t), 22.5 * zoom))
            val out = moonPhoto(scene, zoom); assertNotNull("$name: recognised", out)
            save("low-${zoom.toInt()}x-$street-$ev", out!!)
            // The lit part of the disc, a little below its middle.
            val r = SimScenes.moonWidth(zoom) * out.height / 2 * 0.45f; var red = 0.0; var green = 0.0; var blue = 0.0; var full = 0; var n = 0; var s = 0.0; var s2 = 0.0
            val cx = 0.49f * out.width - 4; val cy = 0.49f * out.height + r * 0.6f
            for (y in 0 until out.height) for (x in 0 until out.width) if (hypot(x - cx, y - cy) < r) { val p = out[x, y]; n++; red += Px.r(p); green += Px.g(p); blue += Px.b(p); if (Px.r(p) >= 253) full++; val l = Px.luma(p).toDouble(); s += l; s2 += l * l }
            assertTrue("$name: orange, ${red / n} ${green / n} ${blue / n}", red > green * 1.15 && green > blue * 1.1)
            assertTrue("$name: bright, ${red / n}", red / n > 140)
            assertTrue("$name: $full of $n pixels have lost their red", full < n * 0.1)
            assertTrue("$name: seas show, %.3f".format(sqrt(s2 / n - s / n * s / n)), sqrt(s2 / n - s / n * s / n) > 0.03)
        }
    }

    /** Lights measured in the user's own street view at 3x (27 Dec): leaves, lamps and windows of the moon's size, and the moon. */
    @Test fun leavesInLampLightAreNotTheMoon() {
        val moon = LightSpot(0.617f, 0.531f, 0.0167f, 0.72f, 0.84f, 0.25f, 0.014f)
        val others = listOf(LightSpot(0.669f, 0.040f, 0.0125f, 0.41f, 0.46f, 0.14f, 0.082f), LightSpot(0.669f, 0.085f, 0.0125f, 0.46f, 0.46f, 0.20f, 0.075f),
            LightSpot(0.336f, 0.277f, 0.0125f, 0.41f, 0.42f, 0.21f, 0.055f), LightSpot(0.464f, 0.335f, 0.0125f, 0.41f, 0.42f, 0.21f, 0.052f), LightSpot(0.304f, 0.624f, 0.0208f, 0.80f, 0.95f, 0.33f, 0.128f), LightSpot(0.407f, 0.678f, 0.0208f, 1f, 1f, 0.22f, 0.228f))
        val dark = FrameStatistics().analyzeArgb(ArgbImage(160, 120, IntArray(160 * 120) { Px.packF(255, 0.2f, 0.2f, 0.2f) }))
        assertEquals(listOf(moon), AutoSceneGuard.moonSpots(obs(dark.copy(spots = others + moon), null), 68.0))
        assertTrue(AutoSceneGuard.moonSpots(obs(dark.copy(spots = others), null), 68.0).isEmpty())
        assertFalse(AutoSceneGuard.maybeMoon(obs(dark.copy(spots = others), null), SubjectType.STREET, 3.0, 68.0))
        assertTrue("at 1x it is too small to measure", AutoSceneGuard.moonSpots(obs(dark.copy(spots = listOf(moon.copy(size = 0.006f))), null), 22.5).isEmpty())
    }

    /** Streets without a moon: a lamp may cost a look or two, but the photo must not fail or take long. */
    @Test fun aStreetWithoutTheMoonCostsFewLooks() {
        for (zoom in listOf(3f, 10f)) {
            val scene = SimScenes.lowMoon(zoom, true, moonEv = -9.0); val cam = SimCamera(lensAt(zoom)); val (iso, t) = cam.auto(scene)
            val spots = AutoSceneGuard.moonSpots(obs(FrameStatistics().analyzeArgb(cam.shoot(scene, iso, t)), null), 22.5 * zoom)
            assertTrue("${zoom}x: $spots", spots.size <= 2)
        }
    }

    @Test fun lampsAndWindowsAreNotTheMoon() {
        for (zoom in listOf(3f, 10f)) {
            for (size in listOf(0.3f, 2f, 5f)) assertNull("a lamp $size times the moon's size at ${zoom}x", moonPhoto(SimScenes.lamp(zoom, size, 14.0), zoom))
            // A lamp of exactly the moon's size can't be told from a low orange moon. It gets its own exposure too, which only does it good.
        }
    }

    private fun mean(im: ArgbImage, x0: Float, x1: Float, y0: Float, y1: Float): Double {
        var s = 0.0; var n = 0
        for (y in (y0 * im.height).toInt() until (y1 * im.height).toInt()) for (x in (x0 * im.width).toInt() until (x1 * im.width).toInt()) { s += Px.luma(im[x, y]); n++ }
        return s / n
    }

    @Test fun aMergedSunsetHasOneSunAndNoBlackLand() {
        for (sun in listOf(true, false)) {
            val scene = SimScenes.sunset(sun); val lens = s25.wide; val cam = SimCamera(lens)
            val (iso, t) = cam.auto(scene)
            val frames = listOf(-2.0, -1.0, 0.0).map { cam.shoot(scene, iso, (t * 2.0.pow(it)).toLong()) }
            val normal = frames[2]; val merged = HdrFusion.fuse(frames, normal = 2)
            save("sunset-${if (sun) "sun" else "glow"}-merged", natural(merged))
            // The land right under the sun against the land far from it: the same in the scene.
            val near = mean(merged, 0.35f, 0.45f, 0.74f, 0.80f); val was = mean(normal, 0.35f, 0.45f, 0.74f, 0.80f)
            assertTrue("land under the sun %.3f, in the normal frame %.3f".format(near, was), near > was * 0.93)
            // A second sun or a ring: anything much brighter or darker than the normal frame's smooth sky beside the sun.
            var worst = 0.0
            for (x in 440..600 step 2) for (y in 420..480 step 2) worst = maxOf(worst, abs((Px.luma(merged[x, y]) - Px.luma(merged[x + 4, y])) - (Px.luma(normal[x, y]) - Px.luma(normal[x + 4, y]))).toDouble())
            assertTrue("false edges in the sky beside the sun: %.3f".format(worst), worst < 0.05)
        }
    }

    @Test fun theDaytimeSunKeepsItsCloudsAndTheGround() {
        val scene = SimScenes.cloudySun(); val lens = s25.logical; val cam = SimCamera(lens)
        val (iso, t) = cam.auto(scene); val normal = cam.shoot(scene, iso, t); val st = FrameStatistics().analyzeArgb(normal); val ev = cam.evOf(iso, t)
        assertTrue(AutoSceneGuard.sunInSky(obs(st, null, sky = 0.7f), ev))
        assertFalse("no sky (a lamp, a window)", AutoSceneGuard.sunInSky(obs(st, "Sky", sky = 0.1f), ev))
        assertFalse("dim", AutoSceneGuard.sunInSky(obs(st, "Sky", sky = 0.7f), 7.0))
        assertFalse("a face", AutoSceneGuard.sunInSky(obs(st, "Sky", sky = 0.7f, faces = listOf(FaceBox(0.4f, 0.3f, 0.6f, 0.6f))), ev))
        assertFalse("nothing washed out", AutoSceneGuard.sunInSky(obs(st.copy(highlightClipFraction = 0f), "Sky", sky = 0.7f), ev))
        val merged = HdrFusion.fuse(ExposureEngine.bracketShutters(t, listOf(-2f, 0f, 2f), lens).map { cam.shoot(scene, iso, it) }, normal = 1)
        save("sun-single", natural(normal)); save("sun-merged", natural(merged))
        fun white(im: ArgbImage) = im.pixels.count { Px.luma(it) > 0.97f }.toDouble() / im.pixels.size
        assertTrue("white patch %.4f, was %.4f".format(white(merged), white(normal)), white(merged) < white(normal) * 0.4)
        val wall = mean(merged, 0.02f, 0.2f, 0.6f, 0.95f); val was = mean(normal, 0.02f, 0.2f, 0.6f, 0.95f)
        assertTrue("wall %.3f, was %.3f".format(wall, was), wall > was * 1.2)
        assertEquals("the sky stays as bright", mean(normal, 0.7f, 0.95f, 0.7f, 0.95f), mean(merged, 0.7f, 0.95f, 0.7f, 0.95f), 0.06)
    }

    private fun obs(stats: FrameStats, label: String?, sky: Float = 0.5f, faces: List<FaceBox> = emptyList()) = SceneObservation(0,
        labels = listOfNotNull(label?.let { SceneLabel(it, 0.8f, "ML Kit image labeling") }), faces = faces, stats = stats, regions = SceneRegions(sky, 0f, 0f))

    @Test fun aSunsetIsMergedOnlyWhenItLooksLikeOne() {
        val scene = SimScenes.sunset(); val lens = s25.wide; val cam = SimCamera(lens)
        val (iso, t) = cam.auto(scene); val view = cam.shoot(scene, iso, t); val st = FrameStatistics().analyzeArgb(view)
        val ev = cam.evOf(iso, t); val gold = LightingProfile.GOLDEN_HOUR
        assertTrue(AutoSceneGuard.sunset(obs(st, "Sunset"), gold, ev))
        assertFalse("the label alone (an orange wall, no sky)", AutoSceneGuard.sunset(obs(st, "Sunset", sky = 0f), gold, ev))
        assertFalse("no label", AutoSceneGuard.sunset(obs(st, null), gold, ev))
        assertFalse("a person in front of it", AutoSceneGuard.sunset(obs(st, "Sunset", faces = listOf(FaceBox(0.4f, 0.3f, 0.6f, 0.6f))), gold, ev))
        assertFalse("indoors at night", AutoSceneGuard.sunset(obs(st, "Sunset"), gold, 4.0))
    }

    @Test fun theMoonIsLookedForAtNightOnly() {
        for (zoom in listOf(3f, 10f)) for (town in listOf(false, true)) {
            val scene = SimScenes.moon(zoom, town); val cam = SimCamera(lensAt(zoom)); val (iso, t) = cam.auto(scene)
            val st = FrameStatistics().analyzeArgb(cam.shoot(scene, iso, t))
            assertTrue("${zoom}x, town $town", AutoSceneGuard.maybeMoon(obs(st, "Moon"), SubjectType.GENERAL, cam.evOf(iso, t)))
            if (!town) assertTrue("${zoom}x without a label", AutoSceneGuard.maybeMoon(obs(st, null), SubjectType.GENERAL, cam.evOf(iso, t)))
            assertFalse("by day", AutoSceneGuard.maybeMoon(obs(st, "Moon"), SubjectType.SKY, 13.0))
            assertFalse("a face in view", AutoSceneGuard.maybeMoon(obs(st, "Moon", faces = listOf(FaceBox(0.4f, 0.3f, 0.6f, 0.6f))), SubjectType.PERSON, 2.0))
        }
    }

    @Test fun dancingPeopleGetAFasterFrameUnlessItIsTooDark() {
        val lens = s25.wide
        val still = HandheldNight.plan(1600, 30_000_000L, lens, true, 22.5)!!
        val moving = HandheldNight.plan(1600, 30_000_000L, lens, true, 22.5, moving = true)!!
        assertEquals(20_000_000L, still.shutterNs); assertEquals(10_000_000L, moving.shutterNs)
        assertTrue("at most a stop of gain: ${moving.gainEv}", moving.gainEv <= 1.01)
        assertEquals("too dark for it", 20_000_000L, HandheldNight.plan(3200, 40_000_000L, lens, true, 22.5, moving = true)!!.shutterNs)
        assertEquals("nobody in view", 20_000_000L, HandheldNight.plan(1600, 30_000_000L, lens, false, 22.5, moving = true)!!.shutterNs)
    }
}
