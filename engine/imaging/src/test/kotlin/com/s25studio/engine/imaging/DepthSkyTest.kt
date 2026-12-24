package com.s25studio.engine.imaging

import org.junit.Assert.*
import org.junit.Test

class DepthSkyTest {
    private val grey = Px.pack(255, 128, 128, 128)
    /** Near at the bottom (1), far at the top (0). */
    private fun ramp(n: Int = 64) = FloatPlane(n, n, FloatArray(n * n) { i -> (i / n).toFloat() / (n - 1) })

    @Test fun relightBrightensNearAndDarkensFar() {
        val img = ArgbImage.filled(80, 80, grey)
        DepthSky.relight(img, ramp(), Relight(near = 1f, far = -1f))
        assertTrue(Px.r(img[40, 78]) > 160) // near: about +1 EV
        assertTrue(Px.r(img[40, 1]) < 100)  // far: about -1 EV
    }

    @Test fun neutralRelightChangesNothing() {
        val img = ArgbImage.filled(20, 20, grey)
        DepthSky.relight(img, ramp(), Relight())
        assertTrue(img.pixels.all { it == grey })
    }

    @Test fun depthFocusKeepsTheChosenDistanceSharp() {
        val f = DepthSky.depthFocus(50, 50, ramp(), cx = 0.5f, cy = 0.8f, size = 0.1f, transition = 0.2f)
        assertTrue(f[25, 40] > 0.9f)  // same depth as the focus point
        assertTrue(f[25, 2] < 0.1f)   // far away: blurred
    }

    @Test fun skyReplacementOnlyTouchesTheSky() {
        val land = Px.pack(255, 60, 120, 50)
        val img = ArgbImage.filled(100, 100, land)
        for (y in 0 until 40) for (x in 0 until 100) img[x, y] = Px.pack(255, 235, 235, 235) // blown-out white sky
        val mask = FloatPlane(50, 50, FloatArray(50 * 50) { i -> if (i / 50 < 20) 1f else 0f })
        DepthSky.replaceSky(img, mask, SkyReplace(SkyStyle.CLEAR_BLUE, relightScene = 0f))
        val top = img[50, 5]
        assertTrue("sky turned blue: ${Px.r(top)},${Px.b(top)}", Px.b(top) > Px.r(top) + 40)
        assertEquals(land, img[50, 90])
    }

    @Test fun noSkyMeansNoChange() {
        val img = ArgbImage.filled(40, 40, grey)
        DepthSky.replaceSky(img, FloatPlane(10, 10), SkyReplace(SkyStyle.SUNSET))
        assertTrue(img.pixels.all { it == grey })
    }

    @Test fun skiesAreDistinctAndDeterministic() {
        val a = DepthSky.drawSky(64, 48, SkyStyle.SUNSET, 0.6f, 3)
        val b = DepthSky.drawSky(64, 48, SkyStyle.SUNSET, 0.6f, 3)
        assertArrayEquals(a.pixels, b.pixels)
        val blue = DepthSky.drawSky(64, 48, SkyStyle.CLEAR_BLUE, 0.6f, 3)
        val low = blue[32, 40]; val high = blue[32, 2]
        assertTrue("horizon is lighter than the zenith", Px.luma(low) > Px.luma(high))
    }

    @Test fun rendererUsesModelMasksOnlyWhenTheRecipeNeedsThem() {
        val img = ArgbImage.filled(60, 60, grey)
        val r = EditRenderer()
        val plain = r.render(EditRenderer.Inputs(img.copy(), depth = ramp(), skyMask = ramp()), EditRecipe.NONE)
        assertTrue(plain.pixels.all { it == grey })
        val lit = r.render(EditRenderer.Inputs(img.copy(), depth = ramp()), EditRecipe.NONE.copy(relight = Relight(near = 1f)))
        assertTrue(Px.r(lit[30, 58]) > Px.r(lit[30, 1]))
        assertTrue(EditRecipe.NONE.copy(lensBlur = LensBlur(amount = 0.5f, focus = FocusArea.DEPTH)).needsDepth)
        assertTrue(EditRecipe.NONE.copy(sky = SkyReplace(SkyStyle.DRAMATIC)).needsSky)
        assertFalse(EditRecipe.NONE.needsDepth || EditRecipe.NONE.needsSky)
    }

    @Test fun relightAndSkyAppearInTheEditHistory() {
        val r = EditRecipe.NONE.copy(relight = Relight(far = -0.5f), sky = SkyReplace(SkyStyle.BLUE_HOUR))
        val steps = RecipeStep.of(r)
        assertTrue(RecipeStep.RELIGHT in steps && RecipeStep.SKY in steps)
        assertEquals(EditRecipe.NONE, RecipeStep.remove(RecipeStep.remove(r, RecipeStep.RELIGHT), RecipeStep.SKY))
    }
}
