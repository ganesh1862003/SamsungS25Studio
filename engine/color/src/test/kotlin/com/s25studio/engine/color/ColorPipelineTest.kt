package com.s25studio.engine.color

import com.s25studio.core.model.LookId
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class ColorPipelineTest {
    private fun run(grade: GlobalGrade, r: Float, g: Float, b: Float) = ColorPipeline(grade).processSrgb(r, g, b, Rgb())

    @Test fun oklabRoundTrip() {
        val lab = ColorMath.linearSrgbToOklab(Rgb(0.3f, 0.5f, 0.1f), Rgb())
        val back = ColorMath.oklabToLinearSrgb(lab, Rgb())
        assertEquals(0.3f, back.r, 1e-4f); assertEquals(0.5f, back.g, 1e-4f); assertEquals(0.1f, back.b, 1e-4f)
    }

    @Test fun neutralIsIdentity() {
        val p = ColorPipeline(GlobalGrade.NEUTRAL)
        val out = Rgb()
        for (v in listOf(0f, 0.1f, 0.5f, 0.9f, 1f)) {
            p.processSrgb(v, v * 0.8f, v * 0.3f, out)
            assertEquals(v, out.r, 0.01f); assertEquals(v * 0.8f, out.g, 0.01f); assertEquals(v * 0.3f, out.b, 0.01f)
        }
    }

    @Test fun neutralsStayNeutralInAllLooks() {
        for (look in SignatureLooks.all) {
            // Exclude looks with deliberate tint wheels on greys: measure chroma, allow grading tint.
            val out = run(look.grade, 0.5f, 0.5f, 0.5f)
            val spread = maxOf(out.r, out.g, out.b) - minOf(out.r, out.g, out.b)
            assertTrue("${look.id} grey spread $spread", spread < 0.08f)
        }
    }

    @Test fun toneCurvesMonotonic() {
        val grades = SignatureLooks.all.map { it.grade } + listOf(
            GlobalGrade(contrast = 1f, highlights = -1f, shadows = 1f, whites = 1f, blacks = -1f),
            GlobalGrade(contrast = -1f, highlights = 1f, shadows = -1f, whites = -1f, blacks = 1f, blackLift = 0.1f),
        )
        for (g in grades) {
            val p = ColorPipeline(g)
            var prev = -1f
            for (i in 0..400) {
                val l = i / 400f * 1.2f
                val o = p.toneL(l)
                assertTrue("non-monotonic at $l for $g: $o < $prev", o >= prev - 1e-5f)
                prev = o
            }
        }
    }

    @Test fun exposurePlusOneBrightens() {
        val o = run(GlobalGrade.NEUTRAL.copy(exposureEv = 1f), 0.3f, 0.3f, 0.3f)
        assertTrue(o.g > 0.38f)
    }

    @Test fun warmTemperatureRaisesRed() {
        val o = run(GlobalGrade.NEUTRAL.copy(temperature = 40f), 0.5f, 0.5f, 0.5f)
        assertTrue("$o", o.r > o.b + 0.03f)
    }

    @Test fun skinIsProtectedInVibrant() {
        // A typical skin tone
        val skin = floatArrayOf(0.85f, 0.65f, 0.53f)
        val noProt = SignatureLooks.VIBRANT.grade.copy(skinProtection = 0f)
        val prot = SignatureLooks.VIBRANT.grade
        fun satDelta(g: GlobalGrade): Float {
            val o = run(g, skin[0], skin[1], skin[2])
            return (o.r - o.b) - (skin[0] - skin[2])
        }
        assertTrue(abs(satDelta(prot)) < abs(satDelta(noProt)))
    }

    @Test fun vibrantIncreasesSkyChroma() {
        val sky = floatArrayOf(0.45f, 0.6f, 0.85f)
        val o = run(SignatureLooks.VIBRANT.grade, sky[0], sky[1], sky[2])
        assertTrue((o.b - o.r) > (sky[2] - sky[0]))
    }

    @Test fun intensityZeroIsNeutral() {
        val g = SignatureLooks.gradeAt(LookId.CIN, 0f)
        val o = run(g, 0.2f, 0.6f, 0.4f)
        assertEquals(0.2f, o.r, 0.01f); assertEquals(0.6f, o.g, 0.01f); assertEquals(0.4f, o.b, 0.01f)
    }

    @Test fun outputAlwaysInRange() {
        for (look in SignatureLooks.all) {
            val p = ColorPipeline(GlobalGrade.stack(look.grade, GlobalGrade(saturation = 1f, exposureEv = 1.5f)))
            val o = Rgb()
            for (r in 0..8) for (g in 0..8) for (b in 0..8) {
                p.processSrgb(r / 8f, g / 8f, b / 8f, o)
                assertTrue(o.r in 0f..1f && o.g in 0f..1f && o.b in 0f..1f)
                assertFalse(o.r.isNaN() || o.g.isNaN() || o.b.isNaN())
            }
        }
    }

    @Test fun lutMatchesPipeline() {
        val g = SignatureLooks.CINEMATIC.grade
        val lut = Lut3D.bake(g, 33)
        val p = ColorPipeline(g)
        val a = Rgb(); val b = Rgb()
        var maxErr = 0f
        for (s in listOf(floatArrayOf(0.1f, 0.2f, 0.3f), floatArrayOf(0.77f, 0.51f, 0.33f), floatArrayOf(0.95f, 0.9f, 0.2f))) {
            p.processSrgb(s[0], s[1], s[2], a); lut.apply(s[0], s[1], s[2], b)
            maxErr = maxOf(maxErr, abs(a.r - b.r), abs(a.g - b.g), abs(a.b - b.b))
        }
        assertTrue("max LUT error $maxErr", maxErr < 0.01f)
    }

    @Test fun identityLutAndCubeRoundTrip() {
        val id = Lut3D.identity(9)
        val o = id.apply(0.33f, 0.66f, 0.12f, Rgb())
        assertEquals(0.33f, o.r, 1e-4f); assertEquals(0.66f, o.g, 1e-4f); assertEquals(0.12f, o.b, 1e-4f)
        val parsed = Lut3D.parseCube(id.toCube("id"))
        assertEquals(9, parsed.size)
        assertArrayEquals(id.data, parsed.data, 1e-5f)
    }

    @Test fun cctLocus() {
        val (x, y) = ColorMath.cctToXy(6504f)
        // Planckian locus (not D65 daylight, which sits slightly above it)
        assertEquals(0.3135, x, 0.003); assertEquals(0.3236, y, 0.003)
        val g = ColorMath.whiteBalanceGains(3200f)
        assertTrue(g[2] > g[0]) // tungsten needs more blue gain
    }

    /** Natural took grey 12 of 255 to 3: the land in a sunset and the dark parts of a party photo went solid black. */
    @Test fun looksKeepDeepShadowsApart() {
        val o = Rgb()
        for ((id, least) in listOf(com.s25studio.core.model.LookId.NAT to 0.75f, com.s25studio.core.model.LookId.VIB to 0.55f, com.s25studio.core.model.LookId.LUX to 0.75f)) {
            val lut = Lut3D.bake(SignatureLooks.gradeAt(id, 1f)); var before = -1f
            for (v in 0..80) {
                val x = v / 255f; lut.apply(x, x, x, o)
                assertTrue("$id: brighter in, darker out at $v", o.g >= before - 1e-4f); before = o.g
                if (v in 10..40) assertTrue("$id: grey $v comes out as ${o.g * 255}", o.g >= x * least)
            }
        }
    }
}
