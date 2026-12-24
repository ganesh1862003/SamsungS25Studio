package com.s25studio.engine.imaging

import org.junit.Assert.*
import org.junit.Test

class EnhanceTest {
    private fun solid(r: Int, g: Int, b: Int, w: Int = 64, h: Int = 64) = ArgbImage.filled(w, h, Px.pack(255, r, g, b))

    @Test fun neutralSettingsChangeNothing() {
        val img = solid(120, 140, 90)
        val before = img.pixels.copyOf()
        val out = EditRenderer().render(EditRenderer.Inputs(img), EditRecipe(enhance = EnhanceSettings()))
        assertArrayEquals(before, out.pixels)
    }

    @Test fun goldenHourWarmsBrightAreasNotBlacks() {
        val bright = solid(180, 180, 180); Enhance.applyColour(bright, EnhanceSettings(goldenHour = 1f))
        val p = bright.pixels[0]
        assertTrue("red up", Px.r(p) > 180); assertTrue("blue down", Px.b(p) < 180)
        val black = solid(5, 5, 5); Enhance.applyColour(black, EnhanceSettings(goldenHour = 1f))
        assertEquals(Px.pack(255, 5, 5, 5), black.pixels[0])
    }

    @Test fun foliageTouchesGreensOnly() {
        val leaf = solid(70, 130, 50); Enhance.applyColour(leaf, EnhanceSettings(foliage = 1f))
        val p = leaf.pixels[0]
        assertTrue("greener: ${Px.g(p) - Px.r(p)} vs 60", Px.g(p) - Px.r(p) > 60)
        val sky = solid(90, 140, 220); val skyBefore = sky.pixels[0]
        Enhance.applyColour(sky, EnhanceSettings(foliage = 1f))
        assertEquals(skyBefore, sky.pixels[0])
        val skin = solid(224, 172, 140); val skinBefore = skin.pixels[0]
        Enhance.applyColour(skin, EnhanceSettings(foliage = 1f))
        assertEquals(skinBefore, skin.pixels[0])
    }

    @Test fun structureSparesSkinButSharpensTexture() {
        fun stripes(c1: Int, c2: Int) = ArgbImage(64, 64, IntArray(64 * 64) { i -> if ((i % 64) / 4 % 2 == 0) c1 else c2 })
        fun spread(img: ArgbImage) = img.pixels.maxOf { Px.luma(it) } - img.pixels.minOf { Px.luma(it) }
        val stone = stripes(Px.pack(255, 110, 110, 110), Px.pack(255, 140, 140, 140))
        val s0 = spread(stone); Enhance.applyStructure(stone, 1f)
        assertTrue("stone gains contrast", spread(stone) > s0 * 1.2f)
        val face = stripes(Px.pack(255, 215, 165, 135), Px.pack(255, 225, 175, 145))
        val f0 = spread(face); Enhance.applyStructure(face, 1f)
        assertTrue("skin barely changes: ${spread(face)} vs $f0", spread(face) < f0 * 1.15f)
    }

    @Test fun accentBrightensADarkPhoto() {
        val dark = solid(40, 40, 40)
        val g = Enhance.accentGrade(dark, 1f)
        assertTrue(g.exposureEv > 0.3f)
        assertEquals(com.s25studio.engine.color.GlobalGrade.NEUTRAL, Enhance.accentGrade(dark, 0f))
    }

    @Test fun portraitSmoothsAndLightsSkinOnly() {
        // Texture measured as the mean difference between neighbouring pixels (the stripes are 1 px wide).
        fun spread(img: ArgbImage) = (0 until img.pixels.size - 1).map { kotlin.math.abs(Px.luma(img.pixels[it]) - Px.luma(img.pixels[it + 1])) }.average().toFloat()
        val face = ArgbImage(64, 64, IntArray(64 * 64) { i -> if ((i % 64) % 2 == 0) Px.pack(255, 210, 160, 130) else Px.pack(255, 228, 178, 148) })
        val f0 = spread(face); val l0 = face.pixels.map { Px.luma(it) }.average()
        Portrait.apply(face, PortraitSettings(skinSmoothing = 1f))
        assertTrue("smoother: ${spread(face)} vs $f0", spread(face) < f0 * 0.6f)
        Portrait.apply(face, PortraitSettings(faceLight = 1f))
        assertTrue("brighter", face.pixels.map { Px.luma(it) }.average() > l0 + 0.03)
        val wall = solid(90, 140, 220); val before = wall.pixels.copyOf()
        Portrait.apply(wall, PortraitSettings(skinSmoothing = 1f, shineRemoval = 1f, faceLight = 1f))
        assertArrayEquals(before, wall.pixels)
    }
}
