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
import com.s25studio.engine.exposure.HdrPlan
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
            val (i, t) = ExposureEngine.moonFrame(lens, l.light, focal)!!
            val look = MoonShot.look(cam.shoot(scene, i, t), focal, l.spot?.let { it.x to it.y })
            if (look.moon != null) { got = look.moon!! to l.light; break }
            if (!look.dark) givenUp += l.spot
        }
        val (at, light) = got ?: return null
        val (iso, t) = ExposureEngine.moonFrame(lens, light * 2.0.pow(MoonShot.correctionEv(at)), focal)!!
        val n = MoonShot.frames(iso)
        val shots = (0 until n).map { cam.shoot(scene, iso, t, it % 3, -(it % 2)) }.mapNotNull { im -> MoonShot.find(im, focal, at.cx / im.width to at.cy / im.height)?.let { im to it } }
        assertTrue("the moon is found in ${shots.size} of $n frames", shots.size >= n * 3 / 4)
        val patch = MoonShot.merge(MoonShot.sharpest(shots).map { (im, f) -> MoonShot.crop(im, f) })
        val plan = HandheldNight.plan(ai, an, lens, false, focal) ?: HandheldNight.Plan(4, ai, an, 0.0)
        val town = cam.shoot(scene, plan.iso, plan.shutterNs, 4).let { MoonShot.hasForeground(it, shots[0].second) || MoonShot.skyWorthKeeping(it) }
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

    /** The user's photo of 30 Dec: a path under strings of lights at 3x was called the moon, with 8 frames exposed for one bulb. */
    @Test fun aBulbOfTheMoonsSizeIsTheMoonOnlyWithSkyAroundIt() {
        val focal = 68.0; val scene = SimScenes.stringLights(3f); val cam = SimCamera(lensAt(3f)); val (iso, t) = cam.auto(scene)
        val st = FrameStatistics().analyzeArgb(cam.shoot(scene, iso, t)); val ev = cam.evOf(iso, t)
        fun seen(regions: SceneRegions?) = obs(st, null).copy(regions = regions)
        assertTrue("without the measured sky a bulb still passes, or this test proves nothing", AutoSceneGuard.moonSpots(seen(null), focal).isNotEmpty())
        assertTrue(AutoSceneGuard.moonSpots(seen(SceneRegions(0f, 0f, 0.1f)), focal).isEmpty())
        for (subject in SubjectType.entries) assertFalse("$subject", AutoSceneGuard.maybeMoon(seen(SceneRegions(0.04f, 0f, 0.1f)), subject, ev, focal))
        // Sky in the upper 40% of the view: the moon there counts, a lamp of the same size down in the street doesn't.
        val n = 256; val street = SceneRegions.of(ByteArray(n * n) { if (it / n < n * 0.4) 1 else 0 }, n)
        val moon = LightSpot(0.5f, 0.2f, 0.019f, 0.6f, 0.7f, 0.2f, 0.014f); val lamp = moon.copy(y = 0.65f, clutter = 0.01f)
        assertEquals(listOf(moon), AutoSceneGuard.moonSpots(seen(street).copy(stats = st.copy(spots = listOf(lamp, moon))), focal))
        val low = moon.copy(y = 0.42f); assertEquals("low over the roofs", listOf(low), AutoSceneGuard.moonSpots(seen(street).copy(stats = st.copy(spots = listOf(low))), focal))
    }

    /** The frames CapturePipeline.bracket takes, and which of them is the normal one. */
    private fun bracket(cam: SimCamera, scene: SimScene, iso: Int, t: Long, lens: LensInfo, asked: List<Float>): Pair<List<ArgbImage>, Int> {
        val evs = ExposureEngine.distinctBracket(t, asked, lens)
        return ExposureEngine.bracketShutters(t, evs, lens).map { cam.shoot(scene, iso, it) } to evs.indexOf(0f)
    }

    /** Red, green and blue in 0..1 around a point: the brightest twentieth within [r] pixels, so a thin crescent counts and the sky beside it doesn't. */
    private fun colour(im: ArgbImage, cx: Float, cy: Float, r: Float): DoubleArray {
        val px = ArrayList<Int>(); for (y in 0 until im.height) for (x in 0 until im.width) if (hypot(x - cx, y - cy) < r) px += im[x, y]
        px.sortByDescending { Px.luma(it) }; val top = px.take(maxOf(6, px.size / 20))
        return doubleArrayOf(top.sumOf { Px.r(it) } / 255.0 / top.size, top.sumOf { Px.g(it) } / 255.0 / top.size, top.sumOf { Px.b(it) } / 255.0 / top.size)
    }

    /** The user, 27 Dec: "Consider all moon phases color". */
    @Test fun everyPhaseAndColourOfTheMoonAtNight() {
        val fails = java.util.Collections.synchronizedList(ArrayList<String>())
        val cases = listOf(3f, 10f).flatMap { z -> listOf(0.03f to 60f, 0.25f to 200f, 0.5f to 90f, 0.75f to 130f, 1f to 0f).flatMap { (phase, tilt) ->
            listOf(SimScenes.Tint.WHITE to 14.0, SimScenes.Tint.YELLOW to 11.0, SimScenes.Tint.ORANGE to 5.0).map { (c, ev) -> listOf(z, phase, tilt, c, ev - 2.5 * (1 - phase)) } } +
            listOf(listOf(z, 1f, 0f, SimScenes.Tint.RED, 1.5)) }
            // A hair-thin crescent low in haze is only a glimmer: it stays with the normal night photo.
            .filterNot { it[1] == 0.03f && it[3] == SimScenes.Tint.ORANGE }
        cases.parallelStream().forEach { (z, phase, tilt, c, ev) ->
            z as Float; phase as Float; c as SimScenes.Tint
            val name = "${z.toInt()}x, $phase lit, $c"; val scene = SimScenes.moonPhase(z, phase, tilt as Float, c, ev as Double, if (c == SimScenes.Tint.RED) -2.0 else 0.0)
            val cam = SimCamera(lensAt(z)); val (iso, t) = cam.auto(scene); val st = FrameStatistics().analyzeArgb(cam.shoot(scene, iso, t))
            if (!AutoSceneGuard.maybeMoon(obs(st, null), SubjectType.GENERAL, cam.evOf(iso, t), 22.5 * z)) fails += "$name: not noticed, ${st.spots}"
            val out = moonPhoto(scene, z)
            if (out == null) { fails += "$name: not recognised"; return@forEach }
            save("phase-$name", out)
            // The hand moved up to 6 pixels between the frames.
            val (r, g, b) = colour(out, 0.49f * out.width, 0.45f * out.height, SimScenes.moonWidth(z) * out.height / 2 + 6).toList()
            val ok = when (c) { SimScenes.Tint.WHITE -> r - b in -0.05..0.2; SimScenes.Tint.YELLOW -> r > b * 1.2 && g > b * 1.1; SimScenes.Tint.ORANGE -> r > g * 1.2 && g > b * 1.05; SimScenes.Tint.RED -> r > g * 1.7 }
            if (!ok) fails += "$name: colour %.2f %.2f %.2f".format(r, g, b)
            if (r < 0.5) fails += "$name: dull, %.2f".format(r)
            if (minOf(r, g, b) > 0.98) fails += "$name: washed out"
        }
        assertTrue(fails.joinToString("\n"), fails.isEmpty())
    }

    /** At dusk the moon is far brighter than the sky, by day hardly: both keep the blue sky and show the moon's face. */
    @Test fun theMoonAtDuskAndByDay() {
        for (z in listOf(3f, 10f)) for (phase in listOf(0.5f, 1f)) for (skyEv in listOf(6.0, 9.0, 13.3)) {
            val name = "${z.toInt()}x, $phase lit, sky EV $skyEv"; val focal = 22.5 * z; val lens = lensAt(z); val cam = SimCamera(lens)
            val scene = SimScenes.moonPhase(z, phase, 45f, SimScenes.Tint.WHITE, if (skyEv > 10) 13.0 else 12.5, skyEv, blue = true)
            val (iso, t) = cam.auto(scene); val view = cam.shoot(scene, iso, t); val o = obs(FrameStatistics().analyzeArgb(view), null, sky = 0.9f); val ev = cam.evOf(iso, t)
            val day = AutoSceneGuard.paleMoon(o, ev, focal)
            assertEquals("$name: a day moon", skyEv > 10, day != null)
            val out = if (day != null) ArgbImage(view.width, view.height, view.pixels.clone()).also { assertTrue("$name: found in the photo", MoonShot.pale(it, focal, day.x to day.y)) }
                else if (AutoSceneGuard.maybeMoon(o, SubjectType.SKY, ev, focal)) moonPhoto(scene, z)!!
                else { assertTrue("$name: noticed", AutoSceneGuard.sunInSky(o, ev, focal)); bracket(cam, scene, iso, t, lens, AutoSceneGuard.sunBracket(o, focal, false)).let { (f, at) -> HdrFusion.fuse(f, normal = at) } }
            save("day-$name", out)
            assertEquals("$name: the sky stays as bright", mean(view, 0.75f, 0.95f, 0.05f, 0.2f), mean(out, 0.75f, 0.95f, 0.05f, 0.2f), 0.08)
            // The seas: brightness steps across the lit half.
            val d = SimScenes.moonWidth(z) * out.height / 2; fun spread(im: ArgbImage): Double { var s = 0.0; var s2 = 0.0; var n = 0
                for (y in 0 until im.height) for (x in 0 until im.width) { val u = (x - 0.49f * im.width) / d; val v = (y - 0.45f * im.height) / d; if (u + v > 0.35f && hypot(u, v) < 0.8f) { val l = Px.luma(im[x, y]).toDouble(); s += l; s2 += l * l; n++ } }
                return sqrt(maxOf(0.0, s2 / n - s / n * s / n)) }
            assertTrue("$name: seas show, %.3f, was %.3f".format(spread(out), spread(view)), spread(out) > maxOf(0.02, spread(view) * 1.4))
        }
    }

    /** "The same with sun too": white and high, veiled, golden, orange and red, at every zoom, without a label. */
    @Test fun everyColourOfTheSun() {
        val suns = listOf(Triple("high", SimScenes.Tint.WHITE, 22.0 to 13.5), Triple("veiled", SimScenes.Tint.WHITE, 16.0 to 13.5), Triple("golden", SimScenes.Tint.YELLOW, 18.0 to 11.5),
            Triple("orange", SimScenes.Tint.ORANGE, 14.0 to 10.0), Triple("red", SimScenes.Tint.RED, 11.0 to 8.5))
        val fails = java.util.Collections.synchronizedList(ArrayList<String>())
        listOf(1f, 3f, 10f).flatMap { z -> suns.map { z to it } }.parallelStream().forEach { (z, sun) ->
            val (what, tint, light) = sun; val name = "${z.toInt()}x, $what"; val lens = lensAt(z); val cam = SimCamera(lens); val scene = SimScenes.sunDisc(z, tint, light.first, light.second)
            val (iso, t) = cam.auto(scene); val view = cam.shoot(scene, iso, t); val o = obs(FrameStatistics().analyzeArgb(view), null, sky = 0.75f); val ev = cam.evOf(iso, t)
            // A red sun is noticed without a label only at 10x; at less it is a small soft disc that isn't washed out.
            if (!AutoSceneGuard.sunInSky(o, ev, 22.5 * z) && !(what == "red" && z < 10f)) fails += "$name: not noticed"
            val (f, at) = bracket(cam, scene, iso, t, lens, AutoSceneGuard.sunBracket(o, 22.5 * z, ground = ev >= 11)); val merged = HdrFusion.fuse(f, normal = at)
            save("sun-$name", natural(merged))
            val cx = 0.45f * view.width; val cy = 0.42f * view.height; val d = SimScenes.moonWidth(z) * view.height / 2
            if (z >= 3f) {
                val (r, g, b) = colour(merged, cx, cy, d * 0.5f).toList(); val was = colour(view, cx, cy, d * 0.5f)
                if (tint == SimScenes.Tint.ORANGE && r - b < 0.15) fails += "$name: colour %.2f %.2f %.2f, was %.2f %.2f %.2f".format(r, g, b, was[0], was[1], was[2])
                if (tint == SimScenes.Tint.RED && r < g * 1.4) fails += "$name: colour %.2f %.2f %.2f".format(r, g, b)
            }
            // No dark or bright ring: the sky just outside the disc against the sky a little further out, compared with the normal frame.
            fun ring(im: ArgbImage, a: Float, e: Float): Double { var s = 0.0; var n = 0; for (y in 0 until im.height) for (x in 0 until im.width) { val q = hypot(x - cx, y - cy) / d; if (q in a..e) { s += Px.luma(im[x, y]); n++ } }; return s / maxOf(1, n) }
            if (z >= 3f) { val step = (ring(merged, 1.3f, 1.6f) - ring(merged, 2.5f, 3f)) - (ring(view, 1.3f, 1.6f) - ring(view, 2.5f, 3f)); if (abs(step) > 0.06) fails += "$name: a ring around it, %.3f".format(step) }
        }
        assertTrue(fails.joinToString("\n"), fails.isEmpty())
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
            val view = FrameStatistics().analyzeArgb(cam.shoot(scene, iso, t))
            val (frames, at) = bracket(cam, scene, iso, t, lens, AutoSceneGuard.sunBracket(obs(view, null), 22.5, ground = false))
            val normal = frames[at]; val merged = HdrFusion.fuse(frames, normal = at)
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

    /** HDR mode at a street food stall at night (S25, 28 Dec): the lit shops beside it were flat white, and one frame took 1/8 s. */
    @Test fun aNightStallInHdrModeKeepsTheLitShops() {
        val lens = s25.wide
        for (shopEv in listOf(6.5, 8.0, 10.0)) {
            val scene = SimScenes.nightStall(shopEv); val cam = SimCamera(lens); val (ai, an) = cam.auto(scene); val view = cam.shoot(scene, ai, an)
            val clip = FrameStatistics().analyzeArgb(view).highlightClipFraction
            val plan = HdrPlan.plan(ai, an, lens, 22.5, HandheldNight.plan(ai, an, lens, false, 22.5, clip))
            fun frame(ev: Float, i: Int) = cam.shoot(scene, plan.iso, ExposureEngine.bracketShutters(plan.shutterNs, listOf(ev), lens)[0], i, -i)
            val evs = plan.evs.toMutableList()
            val normal = if (plan.normalFrames == 1) frame(0f, 0) else Stacker(Stacker.Mode.DENOISE, noiseSigma = 0.03f, maxFrames = plan.normalFrames).also { st -> repeat(plan.normalFrames) { st.add(frame(0f, it)) } }.result().also { Gain.apply(it, plan.gainEv) }
            val frames = evs.mapIndexed { i, ev -> if (ev == 0f) normal else frame(ev, i + 1) }.toMutableList()
            HdrPlan.darker(evs, HdrFusion.washedOut(frames[0]), plan.shutterNs, lens)?.let { evs.add(0, it); frames.add(0, frame(it, 2)) }
            assertEquals("shops at EV $shopEv: a darker frame only when needed", shopEv > 9, evs.min() < -3f)
            val out = HdrFusion.fuse(frames, normal = evs.indexOf(0f)); save("stall-$shopEv", natural(out)); save("stall-$shopEv-normal", natural(view))
            var s = 0.0; var s2 = 0.0; var n = 0; var white = 0
            for (y in 360 until 580) for (x in 15 until 90) { val l = Px.luma(out[x, y]).toDouble(); s += l; s2 += l * l; n++; if (l > 0.97) white++ }
            val spread = sqrt(s2 / n - s / n * s / n)
            assertTrue("shops at EV $shopEv: shelves show, %.3f".format(spread), spread > 0.05)
            assertTrue("shops at EV $shopEv: $white of $n still white", white < n * 0.1)
            for ((what, a) in listOf("food" to listOf(0.3f, 0.6f, 0.35f, 0.55f), "pot" to listOf(0.2f, 0.8f, 0.65f, 0.95f), "sky" to listOf(0.02f, 0.15f, 0.05f, 0.25f)))
                assertEquals("shops at EV $shopEv: the $what is as bright as in the view", mean(view, a[0], a[1], a[2], a[3]), mean(out, a[0], a[1], a[2], a[3]), 0.05)
        }
    }

    @Test fun theDaytimeSunKeepsItsCloudsAndTheGround() {
        val scene = SimScenes.cloudySun(); val lens = s25.logical; val cam = SimCamera(lens)
        val (iso, t) = cam.auto(scene); val normal = cam.shoot(scene, iso, t); val st = FrameStatistics().analyzeArgb(normal); val ev = cam.evOf(iso, t)
        assertTrue(AutoSceneGuard.sunInSky(obs(st, null, sky = 0.7f), ev))
        assertFalse("no sky (a lamp, a window)", AutoSceneGuard.sunInSky(obs(st, "Sky", sky = 0.1f), ev))
        assertFalse("dim", AutoSceneGuard.sunInSky(obs(st, "Sky", sky = 0.7f), 6.0))
        assertFalse("a face", AutoSceneGuard.sunInSky(obs(st, "Sky", sky = 0.7f, faces = listOf(FaceBox(0.4f, 0.3f, 0.6f, 0.6f))), ev))
        assertFalse("nothing washed out", AutoSceneGuard.sunInSky(obs(st.copy(highlightClipFraction = 0f), "Sky", sky = 0.7f), ev))
        val merged = bracket(cam, scene, iso, t, lens, AutoSceneGuard.sunBracket(obs(st, null), 22.5, ground = true)).let { (f, at) -> HdrFusion.fuse(f, normal = at) }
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

    /** Auto exposure at its limit on the S25 (ISO 7227, 1/25 s): the merge has to add what it could not reach. */
    @Test fun aPlateInANearlyDarkRoomComesOutBrightAndClean() {
        val lens = s25.wide; val cam = SimCamera(lens); val aeIso = 7227; val aeT = 40_000_000L
        val scene = SimScenes.darkPlate(-1.6)
        val st = FrameStatistics().analyzeArgb(cam.shoot(scene, aeIso, aeT))
        val missing = HandheldNight.missingEv(st.p50, st.p95, st.highlightClipFraction)
        val plan = HandheldNight.plan(aeIso, aeT, lens, false, 22.5, st.highlightClipFraction, missingEv = missing, handSpeed = 0.03f)!!
        fun merge(n: Int, iso: Int, t: Long, gain: Double) = Stacker(Stacker.Mode.DENOISE, noiseSigma = 0.03f, maxFrames = n).also { s -> repeat(n) { s.add(cam.shoot(scene, iso, t, it % 3, it % 2)) } }.result().also { Gain.apply(it, gain) }
        val old = merge(8, (aeIso / 2.0.pow(0.4)).toInt(), aeT, 0.0); val new = merge(plan.frames, plan.iso, plan.shutterNs, plan.gainEv)
        fun vivid(im: ArgbImage) = EditRenderer().render(EditRenderer.Inputs(im), EditRecipe(look = LookId.VIB, lookIntensity = 0.7f))
        save("plate_old", vivid(old)); save("plate_new", vivid(new))
        fun p95(im: ArgbImage) = FrameStatistics().analyzeArgb(im).p95
        println("plate: view p50 ${st.p50} p95 ${st.p95}, missing %.2f, plan $plan; p95 old %.2f new %.2f".format(missing, p95(old), p95(new)))
        assertTrue("brightness of the lit parts: ${p95(new)}", p95(new) in 0.5f..0.75f)
        assertTrue("frames as slow as a calm hand allows: $plan", plan.shutterNs > 20_000_000L && plan.pickSharpest)
        // Noise on the smooth floor, relative to its brightness.
        fun grain(im: ArgbImage): Double { var s = 0.0; var m = 0.0; var n = 0; for (y in 800 until 950) for (x in 100 until 600) { val l = Px.luma(im[x, y]); s += abs(l - Px.luma(im[x + 1, y])); m += l; n++ }; return s / m }
        println("plate grain old ${grain(old)} new ${grain(new)}")
        assertTrue("cleaner than before", grain(new) < grain(old) * 0.8)
    }

    @Test fun onlyAViewThatIsTooDarkIsBrightened() {
        assertEquals("normal photo", 0.0, HandheldNight.missingEv(0.42f, 0.7f, 0f), 0.0)
        assertEquals("night street with lamps", 0.0, HandheldNight.missingEv(0.12f, 0.75f, 0.01f), 0.0)
        assertEquals("open night sky or a covered lens", 0.0, HandheldNight.missingEv(0.02f, 0.05f, 0f), 0.0)
        assertTrue("candle light keeps its mood", HandheldNight.missingEv(0.1f, 0.25f, 0.005f) <= 1.0)
        val lens = s25.wide
        fun t(people: Boolean = false, moving: Boolean = false, speed: Float? = 0.03f) = HandheldNight.plan(7227, 40_000_000L, lens, people, 22.5, moving = moving, missingEv = 2.0, handSpeed = speed)!!.shutterNs
        assertEquals("people", 20_000_000L, t(people = true)); assertEquals("movement", 20_000_000L, t(moving = true))
        assertEquals("unknown hand", 20_000_000L, t(speed = null)); assertEquals("restless hand", 20_000_000L, t(speed = 0.5f))
        assertTrue("calm hand", t() > 20_000_000L)
    }
}
