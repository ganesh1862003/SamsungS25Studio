package com.s25studio.engine.imaging

import com.s25studio.core.model.LookId
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

/**
 * S25 at 10x (25 Dec): our photo had a painted, smeared texture next to Samsung's. 10x is a 3.3x
 * crop of the 3x lens that the phone has already upscaled and sharpened; the look's own sharpening
 * and noise reduction on top made it worse. On a digital crop the look keeps its colour only.
 */
class DigitalZoomFinishTest {
    private fun scene(): ArgbImage {
        val img = ArgbImage(96, 96)
        for (y in 0 until 96) for (x in 0 until 96) {
            val v = if ((x / 3 + y / 5) % 2 == 0) 90 else 150
            img.pixels[y * 96 + x] = Px.pack(255, v, v, v)
        }
        return img
    }

    private fun diff(a: ArgbImage, b: ArgbImage) = a.pixels.indices.sumOf { abs(Px.g(a.pixels[it]) - Px.g(b.pixels[it])) }.toDouble() / a.pixels.size

    @Test fun lookAddsNoDetailFinishingOnADigitalCrop() {
        val r = EditRenderer()
        val colourOnly = r.render(EditRenderer.Inputs(scene()), EditRecipe(look = LookId.NAT, lookIntensity = 1f, digitalZoom = 3.3f))
        val optical = r.render(EditRenderer.Inputs(scene()), EditRecipe(look = LookId.NAT, lookIntensity = 1f))
        // The same look on an optical shot does sharpen; on the crop the edges differ from it.
        assertTrue("optical vs crop ${diff(optical, colourOnly)}", diff(optical, colourOnly) > 0.3)
        // Sharpening raises edge contrast; the crop's edges stay as the phone delivered them.
        fun edge(img: ArgbImage) = abs(Px.g(img.pixels[40 * 96 + 2]) - Px.g(img.pixels[40 * 96 + 3]))
        assertTrue(edge(optical) >= edge(colourOnly))
    }
}
