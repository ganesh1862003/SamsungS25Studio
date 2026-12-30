package com.s25studio.engine.imaging

import com.s25studio.core.model.CameraMode
import com.s25studio.core.model.DriveMode
import com.s25studio.core.model.LookId
import com.s25studio.engine.imaging.computational.Gain
import com.s25studio.engine.imaging.computational.HighlightRecovery
import com.s25studio.engine.imaging.computational.Stacker
import org.junit.Assert.*
import org.junit.Test
import java.util.Random
import kotlin.math.abs
import kotlin.math.sqrt

/** Grain cleaning, light balance, lit walls and things behind the head: what every new photo gets (S25 photos of 30 Dec). */
class PhotoFinishTest {
    private val w = 480; private val h = 360

    /** A dim room: plain walls of several brightnesses with one sharp edge each, and fine texture at the bottom. */
    private fun room(): ArgbImage = ArgbImage(w, h, IntArray(w * h) { i ->
        val x = i % w; val y = i / w
        val v = 40 + (x / 60) * 20
        if (y >= 280) { val t = v + if ((x / 2 + y / 2) % 2 == 0) 34 else -34; Px.pack(255, (t + 10).coerceIn(0, 255), t.coerceIn(0, 255), (t - 10).coerceIn(0, 255)) }
        else Px.pack(255, v + 10, v, v - 10)
    })

    /** Grain in brightness plus blotches of colour [blotch] pixels wide, as the phone leaves them at high ISO. */
    private fun grainy(img: ArgbImage, luma: Double, chroma: Double, blotch: Int = 5): ArgbImage {
        val rnd = Random(7); val cw = w / blotch + 1; val ch = h / blotch + 1
        val cr = DoubleArray(cw * ch) { rnd.nextGaussian() * chroma }; val cb = DoubleArray(cw * ch) { rnd.nextGaussian() * chroma }
        return ArgbImage(w, h, IntArray(w * h) { i ->
            val x = i % w; val y = i / w; val p = img.pixels[i]; val g = rnd.nextGaussian() * luma; val c = y / blotch * cw + x / blotch
            Px.pack(255, (Px.r(p) + g + cr[c]).toInt().coerceIn(0, 255), (Px.g(p) + g).toInt().coerceIn(0, 255), (Px.b(p) + g + cb[c]).toInt().coerceIn(0, 255))
        })
    }

    private fun error(a: ArgbImage, b: ArgbImage, y0: Int, y1: Int, of: (Int) -> Int): Double {
        var s = 0.0; var n = 0
        for (y in y0 until y1) for (x in 0 until w) { val d = of(a[x, y]) - of(b[x, y]); s += (d * d).toDouble(); n++ }
        return sqrt(s / n)
    }

    @Test fun grainAndSpeckleGoEdgesAndTextureStay() {
        val clean = room(); val noisy = grainy(clean, 7.0, 8.0)
        val out = NoiseCleaner.apply(noisy, 1f)
        val colour = { p: Int -> Px.r(p) - Px.b(p) }
        assertTrue("grain ${error(noisy, clean, 0, 270, Px::g)} -> ${error(out, clean, 0, 270, Px::g)}", error(out, clean, 0, 270, Px::g) < error(noisy, clean, 0, 270, Px::g) * 0.6)
        assertTrue("speckle ${error(noisy, clean, 0, 270, colour)} -> ${error(out, clean, 0, 270, colour)}", error(out, clean, 0, 270, colour) < error(noisy, clean, 0, 270, colour) * 0.5)
        // The step between two walls is as steep as before, and the texture is not smeared.
        fun step(img: ArgbImage) = (20 until 260).map { Px.g(img[423, it]) - Px.g(img[416, it]) }.average()
        assertEquals(step(clean), step(out), 4.0)
        fun texture(img: ArgbImage) = (290 until 350).flatMap { y -> (4 until w - 4 step 4).map { x -> abs(Px.g(img[x, y]) - Px.g(img[x + 2, y])) } }.average()
        assertTrue("texture ${texture(clean)} -> ${texture(out)}", texture(out) > texture(clean) * 0.85)
    }

    @Test fun cleanPhotosAreLeftAlone() {
        val clean = room()
        assertSame(clean, NoiseCleaner.apply(clean, 1f))
        // Leaves and gravel look like grain: in good light nothing is taken out, whatever the photo shows.
        assertEquals(0f, NoiseCleaner.amountFor(50), 0f); assertEquals(0f, NoiseCleaner.amountFor(200), 0f); assertEquals(0f, NoiseCleaner.amountFor(null), 0f)
        assertTrue(NoiseCleaner.amountFor(1684) > 0.95f)
        // Merged frames have less of it, brightened ones more.
        assertTrue(NoiseCleaner.amountFor(1600, frames = 8) < 0.7f)
        assertTrue(NoiseCleaner.amountFor(1600, frames = 8, gainEv = 1.0) > NoiseCleaner.amountFor(1600, frames = 8))
    }

    /** Sky above, land below, with a tree trunk nearly black. */
    private fun view(sky: Int, land: Int) = ArgbImage(w, h, IntArray(w * h) { i ->
        val x = i % w; val y = i / w
        val v = if (y < h / 2) sky else if (x in 200..210) 8 else land + ((x / 6 + y / 6) % 2) * 12
        Px.pack(255, v, v, v)
    })

    @Test fun darkLandOpensAndSkyBlackAndWhiteStay() {
        val img = view(215, 55); val out = img.copy(); LocalLight.apply(out, 1f)
        assertTrue("land ${Px.g(img[60, 300])} -> ${Px.g(out[60, 300])}", Px.g(out[60, 300]) >= Px.g(img[60, 300]) + 8)
        assertTrue("sky ${Px.g(out[60, 40])}", Px.g(out[60, 40]) in 185..216)
        assertTrue("trunk ${Px.g(out[205, 300])}", Px.g(out[205, 300]) <= 16)
        val plate = view(252, 55).also { LocalLight.apply(it, 1f) }
        assertTrue("white ${Px.g(plate[60, 40])}", Px.g(plate[60, 40]) >= 248)
    }

    @Test fun nightAndEvenlyLitPhotosKeepTheirLight() {
        // A street at night: black with a few lamps.
        val night = ArgbImage(w, h, IntArray(w * h) { i -> if (i % w % 80 < 5 && i / w % 90 < 5) -1 else Px.pack(255, 14, 14, 18) })
        val a = night.copy(); LocalLight.apply(a, 1f); assertArrayEquals(night.pixels, a.pixels)
        val even = ArgbImage(w, h, IntArray(w * h) { i -> val v = 110 + i % w / 12; Px.pack(255, v, v, v) })
        val b = even.copy(); LocalLight.apply(b, 1f)
        assertTrue(even.pixels.indices.all { abs(Px.g(even.pixels[it]) - Px.g(b.pixels[it])) <= 4 })
    }

    @Test fun planFollowsTheUsersChoices() {
        fun plan(mode: CameraMode = CameraMode.AUTO_SCENE, drive: DriveMode = DriveMode.SINGLE, preset: String? = null, hand: Boolean = false, ev: Double? = 12.0, sunset: Boolean = false, on: Boolean = true) =
            FinishPlan.plan(on, mode, drive, preset, hand, ev, sunset)
        assertEquals(FinishPlan(true, 1f), plan())
        assertEquals(FinishPlan.NONE, plan(on = false)); assertEquals(FinishPlan.NONE, plan(mode = CameraMode.ASTRO)); assertEquals(FinishPlan.NONE, plan(drive = DriveMode.INTERVAL))
        for (p in listOf(plan(hand = true), plan(mode = CameraMode.PRO_MANUAL), plan(mode = CameraMode.NIGHT), plan(ev = 2.0), plan(preset = "creative.lowkey"), plan(drive = DriveMode.BRACKET))) assertEquals(FinishPlan(true, 0f), p)
        assertEquals(0.5f, plan(sunset = true).light, 1e-4f)
        val p = plan()
        assertTrue(p.finish(LookId.NONE, 1f, 3200).isNeutral)
        assertEquals("the phone or the zoom has smoothed it already", 0f, p.finish(LookId.NAT, 2f, 3200).clean, 0f)
        assertEquals(0.5f, p.finish(LookId.NAT, 1f, 100, faceLight = true).light, 1e-4f)
        assertEquals("grain cleaning up to 100% where it shows, light balanced 100%", p.finish(LookId.NAT, 1f, 3200).note())
    }

    @Test fun olderPhotosStayAsTheyWere() {
        assertTrue(EditRecipe.fromJson("""{"look":"NAT"}""").finish.isNeutral)
        val r = EditRecipe(look = LookId.NAT, finish = PhotoFinish(0.4f, 0.7f))
        assertEquals(r, EditRecipe.fromJson(r.toJson()))
    }

    @Test fun editorPreviewIsTheSameFromTheKeptCleanedPicture() {
        val img = grainy(room(), 7.0, 8.0); val r = EditRenderer(); val recipe = EditRecipe(look = LookId.NAT, finish = PhotoFinish(1f, 1f))
        val first = r.render(EditRenderer.Inputs(img), recipe)
        r.render(EditRenderer.Inputs(img), recipe.copy(look = LookId.VIB))
        assertArrayEquals(first.pixels, r.render(EditRenderer.Inputs(img), recipe).pixels)
        assertArrayEquals(EditRenderer().render(EditRenderer.Inputs(img), recipe.copy(finish = PhotoFinish(0.5f, 1f))).pixels, r.render(EditRenderer.Inputs(img), recipe.copy(finish = PhotoFinish(0.5f, 1f))).pixels)
    }

    @Test fun litWallFadesFromItsLamp() {
        // Light falls off from the lamp at the left; the normal frame is white for the first fifth.
        fun frame(gain: Float) = ArgbImage(w, h, IntArray(w * h) { i -> val l = 5f / (1f + (i % w) / 24f) * gain; Px.pack(255, Px.linearToSrgb8(l), Px.linearToSrgb8(l * 0.8f), Px.linearToSrgb8(l * 0.5f)) })
        val merged = frame(1f); val before = merged.copy()
        assertEquals(HighlightRecovery.Kind.WIDE_AREA, HighlightRecovery.kind(merged))
        assertTrue(HighlightRecovery.compress(merged, frame(1f / 8), 3f))
        val row = (0 until w).map { Px.g(merged[it, 100]) }
        assertTrue("never brighter again further out", row.zipWithNext().all { (a, b) -> b <= a + 1 })
        assertEquals("flat white before", Px.g(before[2, 100]), Px.g(before[60, 100]))
        assertTrue("the wall shows its fall-off: ${row[2]} ${row[60]}", row[2] - row[60] >= 12)
        assertTrue("still the brightest: ${row[2]}", row[2] > 235)
        assertEquals("the rest of the room is untouched", Px.g(before[w - 5, 100]), row[w - 5])
        // A black short frame (it failed) changes nothing.
        val again = before.copy(); assertFalse(HighlightRecovery.compress(again, ArgbImage.filled(w, h, Px.pack(255, 0, 0, 0)), 3f)); assertArrayEquals(before.pixels, again.pixels)
    }

    @Test fun mergeIsBrightenedBeforeItIsRounded() {
        // A smooth dark wall; every frame rounds it with its own noise.
        val rnd = Random(3); val st = Stacker(Stacker.Mode.DENOISE, align = false, noiseSigma = 0.03f, maxFrames = 8)
        repeat(8) { st.add(ArgbImage(w, h, IntArray(w * h) { i -> val v = (20 + (i % w) / 40.0 + rnd.nextGaussian() * 2).toInt(); Px.pack(255, v, v, v) })) }
        val late = st.result().also { Gain.apply(it, 2.0) }; val early = st.result(2.0)
        assertTrue(early.pixels.map { Px.g(it) }.distinct().size > late.pixels.map { Px.g(it) }.distinct().size)
        assertEquals(late.pixels.map { Px.g(it) }.average(), early.pixels.map { Px.g(it) }.average(), 1.0)
    }

    @Test fun statueBehindTheHeadBlursAndARaisedHandStaysSharp() {
        val mw = 200; val mh = 260
        fun plane(f: (Int, Int) -> Float) = FloatPlane(mw, mh, FloatArray(mw * mh) { f(it % mw, it / mw) })
        fun head(x: Int, y: Int) = (x - 100) * (x - 100) + (y - 90) * (y - 90) < 26 * 26
        fun body(x: Int, y: Int) = y > 130 && x in 50..150
        fun hand(x: Int, y: Int) = x in 30..48 && y in 60..140
        fun statue(x: Int, y: Int) = x in 130..185 && y in 20..110 && !head(x, y)
        // The mask takes the statue for part of the person; it stands halfway to the background.
        val mask = plane { x, y -> if (head(x, y) || body(x, y) || hand(x, y) || statue(x, y)) 1f else 0f }
        val depth = plane { x, y -> if (head(x, y) || body(x, y)) 0.8f else if (hand(x, y)) 0.85f else if (statue(x, y)) 0.42f else 0.05f }
        val heads = plane { x, y -> if (head(x, y)) 1f else 0f }
        val sharp = PortraitFocus.keepSharp(mask, depth, heads)!!.person
        fun at(x: Int, y: Int) = sharp.data[y * mw + x]
        assertTrue("statue ${at(165, 60)}", at(165, 60) < 0.1f)
        assertTrue("face ${at(100, 90)}", at(100, 90) > 0.95f); assertTrue("body ${at(100, 200)}", at(100, 200) > 0.95f); assertTrue("hand ${at(39, 100)}", at(39, 100) > 0.95f)
    }
}
