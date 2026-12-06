package com.s25studio.engine.imaging

import com.s25studio.core.model.LookId
import com.s25studio.engine.color.GlobalGrade
import com.s25studio.engine.imaging.computational.Alignment
import com.s25studio.engine.imaging.computational.HdrFusion
import com.s25studio.engine.imaging.computational.Panorama
import com.s25studio.engine.imaging.computational.Stacker
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random

class ImagingTest {
    /** Smooth synthetic "scene" with structure at several scales. */
    private fun scene(w: Int, h: Int, gain: Float = 1f, seed: Int = 1, noise: Float = 0f): ArgbImage {
        val rnd = Random(seed)
        return ArgbImage(w, h, IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            val base = 0.5f + 0.25f * kotlin.math.sin(x / 23f) * kotlin.math.cos(y / 17f) +
                0.15f * (if ((x / 40 + y / 40) % 2 == 0) 1f else -1f) + 0.1f * (x.toFloat() / w - 0.5f)
            val n = if (noise > 0f) (rnd.nextFloat() - 0.5f) * 2f * noise else 0f
            val v = (base * gain + n).coerceIn(0f, 1f)
            Px.packF(255, v, (v * 0.9f).coerceIn(0f, 1f), (v * 0.75f + 0.1f).coerceIn(0f, 1f))
        })
    }

    private fun meanAbsDiff(a: ArgbImage, b: ArgbImage, margin: Int = 0): Float {
        var s = 0.0; var n = 0
        for (y in margin until a.height - margin) for (x in margin until a.width - margin) {
            s += abs(Px.luma(a[x, y]) - Px.luma(b[x, y])); n++
        }
        return (s / n).toFloat()
    }

    @Test fun frameStatsBasics() {
        val fs = FrameStatistics(80)
        val white = ArgbImage.filled(320, 240, 0xFFFFFFFF.toInt())
        val s = fs.analyzeArgb(white)
        assertEquals(1f, s.histogram.sum(), 1e-3f)
        assertEquals(1f, s.highlightClipFraction, 1e-3f)
        val sharp = FrameStatistics(160).analyzeArgb(scene(320, 240))
        val noisy = FrameStatistics(160).analyzeArgb(scene(320, 240, noise = 0.1f))
        assertTrue("noise ${noisy.noiseSigma} vs ${sharp.noiseSigma}", noisy.noiseSigma > sharp.noiseSigma * 2)
        // Motion detection between different frames.
        val m = FrameStatistics(80)
        m.analyzeArgb(scene(320, 240))
        assertEquals(0f, m.analyzeArgb(scene(320, 240)).frameDifference, 1e-4f)
        assertTrue(m.analyzeArgb(Alignment.shift(scene(320, 240), Alignment.Offset(10, 0))).frameDifference > 0.01f)
    }

    @Test fun lumaPlaneStatsRotation() {
        val y = ByteArray(64 * 32) { if (it % 64 < 32) 0 else 255.toByte() }
        val st = FrameStatistics(64).analyzeLuma(y, 64, 32, 64, rotationDegrees = 90)
        assertEquals(0.5f, st.meanLuma, 0.02f)
    }

    @Test fun blurPreservesMean() {
        val p = FloatPlane(50, 40, FloatArray(2000) { (it % 7) / 7f })
        val b = Blur.gaussianApprox(p, 3f)
        assertEquals(p.data.average(), b.data.average(), 0.01)
    }

    @Test fun neutralRecipeIsIdentity() {
        val img = scene(200, 150)
        val out = EditRenderer().render(EditRenderer.Inputs(img), EditRecipe.NONE)
        assertArrayEquals(img.pixels, out.pixels)
    }

    @Test fun recipeEffectsAreApplied() {
        val img = scene(240, 180)
        val r = EditRenderer()
        val brighter = r.render(EditRenderer.Inputs(img), EditRecipe(grade = GlobalGrade.NEUTRAL.copy(exposureEv = 1f)))
        assertTrue(Px.lumaPlane(brighter).data.average() > Px.lumaPlane(img).data.average() + 0.05)
        val vig = r.render(EditRenderer.Inputs(img), EditRecipe(effects = Effects(vignette = -1f)))
        assertTrue(Px.luma(vig[0, 0]) < Px.luma(img[0, 0]))
        val clar = r.render(EditRenderer.Inputs(img), EditRecipe(detail = Detail(clarity = 1f, sharpening = 1f)))
        assertTrue(meanAbsDiff(clar, img) > 0.002f)
        for (look in listOf(LookId.NAT, LookId.CIN, LookId.VIB, LookId.LUX)) {
            val o = r.render(EditRenderer.Inputs(img), EditRecipe(look = look))
            assertEquals(img.width, o.width)
            assertTrue("$look should change image", meanAbsDiff(o, img) > 0.002f)
        }
    }

    @Test fun bandedDetailMatchesSingleBand() {
        val img = scene(160, 300)
        val recipe = EditRecipe(detail = Detail(clarity = 0.6f, texture = 0.4f, sharpening = 0.5f, noiseReduction = 0.3f, colorNoiseReduction = 0.3f))
        val a = EditRenderer(bandHeight = 37).render(EditRenderer.Inputs(img), recipe)
        val b = EditRenderer(bandHeight = 10_000).render(EditRenderer.Inputs(img), recipe)
        assertTrue(meanAbsDiff(a, b) < 0.002f)
    }

    @Test fun masksLocaliseAdjustments() {
        val img = ArgbImage.filled(100, 100, Px.pack(255, 128, 128, 128))
        val recipe = EditRecipe(masks = listOf(MaskAdjustment("m", "left", MaskShape.Linear(0f, 0.5f, 0.4f, 0.5f),
            grade = GlobalGrade.NEUTRAL.copy(exposureEv = 1f))))
        val o = EditRenderer().render(EditRenderer.Inputs(img), recipe)
        assertTrue(Px.luma(o[2, 50]) > 0.6f)
        assertEquals(Px.luma(img[95, 50]), Px.luma(o[95, 50]), 0.005f)
        val subject = FloatPlane(10, 10, FloatArray(100) { if (it % 10 >= 5) 1f else 0f })
        val bg = EditRenderer().render(EditRenderer.Inputs(img, subject), EditRecipe(masks = listOf(
            MaskAdjustment("b", "bg", MaskShape.Background, grade = GlobalGrade.NEUTRAL.copy(exposureEv = -1f)))))
        assertTrue(Px.luma(bg[5, 50]) < Px.luma(bg[95, 50]))
    }

    @Test fun geometry() {
        val img = scene(120, 80)
        assertArrayEquals(img.pixels, GeometryOps.rotateQuarter(GeometryOps.rotateQuarter(img, 2), 2).pixels)
        val r1 = GeometryOps.rotateQuarter(img, 1)
        assertEquals(80, r1.width); assertEquals(120, r1.height)
        assertArrayEquals(img.pixels, GeometryOps.rotateQuarter(r1, 3).pixels)
        val c = GeometryOps.apply(img, Geometry(crop = NormRect(0.25f, 0.25f, 0.75f, 0.75f)))
        assertEquals(60, c.width); assertEquals(40, c.height)
        val m = GeometryOps.InverseMap(5f, 0f, 0f, 1.5f)
        assertTrue(GeometryOps.autoZoom(m) > 1.05f)
        val warped = GeometryOps.apply(img, Geometry(straightenDeg = 3f, perspectiveVertical = 0.4f))
        assertEquals(img.width, warped.width)
        assertTrue(warped.pixels.none { Px.a(it) == 0 })
    }

    @Test fun healingRemovesSpot() {
        val img = ArgbImage.filled(200, 200, Px.pack(255, 120, 140, 160))
        for (y in 95..105) for (x in 95..105) img[x, y] = Px.pack(255, 10, 10, 10)
        Healing.apply(img, listOf(HealSpot(0.5f, 0.5f, 0.04f)))
        assertTrue(abs(Px.r(img[100, 100]) - 120) < 10)
    }

    @Test fun alignmentRecoversShift() {
        val a = scene(400, 300)
        val b = Alignment.shift(a, Alignment.Offset(-7, 5))
        val o = Alignment.estimate(a, b)
        assertEquals(Alignment.Offset(7, -5), o)
    }

    @Test fun stackingReducesNoise() {
        val clean = scene(200, 150)
        val st = Stacker(Stacker.Mode.DENOISE, align = true, noiseSigma = 0.05f)
        repeat(8) { st.add(scene(200, 150, seed = it + 10, noise = 0.08f)) }
        val stacked = st.result()
        val single = scene(200, 150, seed = 99, noise = 0.08f)
        assertTrue(meanAbsDiff(stacked, clean, 4) < meanAbsDiff(single, clean, 4) * 0.6f)
        val lighten = Stacker(Stacker.Mode.LIGHTEN, align = false)
        lighten.add(ArgbImage.filled(4, 4, Px.pack(255, 10, 200, 10))); lighten.add(ArgbImage.filled(4, 4, Px.pack(255, 200, 10, 10)))
        assertEquals(Px.pack(255, 200, 200, 10), lighten.result()[0, 0])
    }

    @Test fun hdrFusionImprovesDynamicRange() {
        val under = scene(240, 160, gain = 0.45f)
        val mid = scene(240, 160, gain = 1.0f)
        val over = scene(240, 160, gain = 1.9f)
        val fused = HdrFusion.fuse(listOf(under, mid, over), HdrFusion.Params(align = false))
        val stats = FrameStatistics(240)
        val fOver = stats.analyzeArgb(over).highlightClipFraction
        val fFused = FrameStatistics(240).analyzeArgb(fused).highlightClipFraction
        assertTrue("fused clip $fFused vs over $fOver", fFused < fOver * 0.5f + 1e-3f)
        val fUnder = FrameStatistics(240).analyzeArgb(under)
        assertTrue(FrameStatistics(240).analyzeArgb(fused).meanLuma > fUnder.meanLuma)
    }

    @Test fun panoramaStitchesTwoFrames() {
        val wide = scene(700, 200)
        fun cropX(x0: Int) = GeometryOps.crop(wide, NormRect(x0 / 700f, 0f, (x0 + 400) / 700f, 1f))
        val fov = 1.0f
        val f = 400 / (2f * kotlin.math.tan(fov / 2f))
        val pano = Panorama.stitch(listOf(Panorama.Frame(cropX(0), 0f), Panorama.Frame(cropX(300), 300f / f)), fov)
        assertTrue("width ${pano.width}", pano.width in 640..760)
    }

    @Test fun exportPlanning() {
        val p = ExportPlanner.plan(4000, 3000, EditRecipe.NONE, ExportOptions(social = SocialTarget.INSTAGRAM_PORTRAIT), true)
        assertEquals(1080, p.outWidth); assertEquals(1350, p.outHeight)
        assertTrue(p.crop.width < 1f)
        assertFalse(p.passthrough)
        val orig = ExportPlanner.plan(4000, 3000, EditRecipe.NONE, ExportOptions(stripLocation = false), true)
        assertTrue(orig.passthrough)
        val sq = ExportPlanner.plan(4000, 3000, EditRecipe.NONE, ExportOptions(aspectW = 1, aspectH = 1, longEdge = 2000), true)
        assertEquals(2000, sq.outWidth); assertEquals(2000, sq.outHeight)
    }

    @Test fun recipeJsonRoundTrip() {
        val r = EditRecipe(look = LookId.CIN, lookIntensity = 0.7f, masks = listOf(MaskAdjustment("1", "Sky", MaskShape.Sky,
            grade = GlobalGrade.NEUTRAL.copy(exposureEv = -0.5f))), heals = listOf(HealSpot(0.1f, 0.2f, 0.01f)))
        assertEquals(r, EditRecipe.fromJson(r.toJson()))
    }

    @Test fun overlays() {
        val w = 64; val h = 64
        val y = ByteArray(w * h) { if ((it % w) > 32) 250.toByte() else 50 }
        val z = Overlays.zebra(y, w, h, w, 0.95f)
        assertTrue(z.count { it.toInt() == 1 } > 0)
        assertEquals(0, (0 until h).sumOf { r -> (0..30).count { z[r * w + it].toInt() == 1 } })
        val pk = Overlays.focusPeaking(y, w, h, w)
        assertTrue(pk.count { it.toInt() == 1 } > 0)
    }
}
