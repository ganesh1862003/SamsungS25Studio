package com.s25studio.engine.color

import com.s25studio.core.model.LookId
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class ToneCurveAndFilmTest {
    @Test fun identityCurveChangesNothing() {
        val p = ColorPipeline(GlobalGrade.NEUTRAL.copy(curve = ToneCurve.IDENTITY))
        val o = p.processSrgb(0.3f, 0.5f, 0.7f, Rgb())
        assertEquals(0.3f, o.r, 0.01f); assertEquals(0.5f, o.g, 0.01f); assertEquals(0.7f, o.b, 0.01f)
        assertTrue(ToneCurve(master = ToneCurve.pts(0f to 0f, 1f to 1f)).isIdentity)
    }

    @Test fun everyPresetIsMonotoneAndInRange() {
        ToneCurve.Companion.Preset.entries.forEach { pr ->
            var last = -1f
            for (i in 0..200) {
                val y = ToneCurve.evaluate(pr.points, i / 200f)
                assertTrue("${pr.label} out of range at $i: $y", y in 0f..1f)
                assertTrue("${pr.label} not monotone at $i", y >= last - 1e-4f)
                last = y
            }
        }
    }

    @Test fun curvePassesThroughItsPoints() {
        val pts = ToneCurve.pts(0f to 0f, 0.25f to 0.4f, 0.75f to 0.8f, 1f to 1f)
        assertEquals(0.4f, ToneCurve.evaluate(pts, 0.25f), 1e-3f)
        assertEquals(0.8f, ToneCurve.evaluate(pts, 0.75f), 1e-3f)
    }

    @Test fun brightCurveBrightensMidtonesOnly() {
        val g = GlobalGrade.NEUTRAL.copy(curve = ToneCurve(master = ToneCurve.Companion.Preset.BRIGHT.points))
        val p = ColorPipeline(g)
        assertTrue(p.processSrgb(0.4f, 0.4f, 0.4f, Rgb()).g > 0.45f)
        assertEquals(1f, p.processSrgb(1f, 1f, 1f, Rgb()).g, 0.01f)
        assertEquals(0f, p.processSrgb(0f, 0f, 0f, Rgb()).g, 0.01f)
    }

    @Test fun redChannelCurveOnlyAffectsRed() {
        val g = GlobalGrade.NEUTRAL.copy(curve = ToneCurve(red = ToneCurve.pts(0f to 0f, 0.5f to 0.65f, 1f to 1f)))
        val o = ColorPipeline(g).processSrgb(0.5f, 0.5f, 0.5f, Rgb())
        assertTrue(o.r > 0.6f); assertEquals(0.5f, o.g, 0.01f); assertEquals(0.5f, o.b, 0.01f)
    }

    @Test fun lerpAndComposeBehave() {
        val c = ToneCurve(master = ToneCurve.Companion.Preset.PUNCHY.points)
        val half = ToneCurve.lerp(ToneCurve.IDENTITY, c, 0.5f)
        val x = 0.25f
        val full = ToneCurve.evaluate(c.master, x)
        assertEquals(x + (full - x) * 0.5f, ToneCurve.evaluate(half.master, x), 0.01f)
        assertSame(c, ToneCurve.compose(ToneCurve.IDENTITY, c))
        val twice = ToneCurve.compose(c, c)
        assertTrue(ToneCurve.evaluate(twice.master, 0.25f) < full)
    }

    @Test fun curveSurvivesJsonAndLookIntensity() {
        val g = SignatureLooks.gradeAt(LookId.FILM_INSTANT, 0f)
        assertTrue("intensity 0 must be identity", g.curve.isIdentity)
        val full = SignatureLooks.gradeAt(LookId.FILM_INSTANT, 1f)
        assertFalse(full.curve.isIdentity)
        // Faded Instant lifts blacks.
        assertTrue(ColorPipeline(full).processSrgb(0f, 0f, 0f, Rgb()).g > 0.05f)
    }

    @Test fun everyLookIsDefinedAndFilmLooksAreDistinct() {
        LookId.entries.forEach { id -> assertEquals(id, SignatureLooks.of(id).id) }
        assertEquals(6, LookId.filmLooks.size)
        assertEquals(4, LookId.signature.size)
        val probe = listOf(Triple(0.8f, 0.6f, 0.5f), Triple(0.2f, 0.4f, 0.7f), Triple(0.3f, 0.6f, 0.2f))
        val renders = LookId.filmLooks.map { id -> val p = ColorPipeline(SignatureLooks.gradeAt(id, 1f)); probe.map { (r, g, b) -> p.processSrgb(r, g, b, Rgb()).let { Triple(it.r, it.g, it.b) } } }
        for (i in renders.indices) for (j in i + 1 until renders.size) {
            val d = renders[i].zip(renders[j]).sumOf { (a, b) -> (abs(a.first - b.first) + abs(a.second - b.second) + abs(a.third - b.third)).toDouble() }
            assertTrue("${LookId.filmLooks[i]} and ${LookId.filmLooks[j]} look the same", d > 0.05)
        }
    }

    @Test fun monoLookRemovesColour() {
        val o = ColorPipeline(SignatureLooks.gradeAt(LookId.FILM_MONO, 1f)).processSrgb(0.8f, 0.2f, 0.2f, Rgb())
        assertEquals(o.r, o.g, 0.02f); assertEquals(o.g, o.b, 0.02f)
    }

    @Test fun filmLooksKeepSkinNatural() {
        // A mid skin tone should keep its hue family (orange-ish) under every colour film look.
        LookId.filmLooks.filter { it != LookId.FILM_MONO }.forEach { id ->
            val o = ColorPipeline(SignatureLooks.gradeAt(id, 1f)).processSrgb(0.76f, 0.59f, 0.51f, Rgb())
            assertTrue("$id turned skin non-warm: $o", o.r > o.g && o.g > o.b * 0.9f)
        }
    }

    @Test fun lookFinishCarriesHalation() {
        assertTrue(SignatureLooks.finishAt(LookId.FILM_STREET, 1f).halation > 0.3f)
        assertEquals(0f, SignatureLooks.finishAt(LookId.FILM_STREET, 0f).halation, 0f)
    }

    @Test fun cubeRoundTrip() {
        val lut = Lut3D.bake(SignatureLooks.gradeAt(LookId.FILM_GOLD, 1f), 9)
        val back = Lut3D.parseCube(lut.toCube("t"))
        assertEquals(9, back.size)
        val a = lut.apply(0.4f, 0.5f, 0.6f, Rgb()); val b = back.apply(0.4f, 0.5f, 0.6f, Rgb())
        assertEquals(a.r, b.r, 1e-4f); assertEquals(a.g, b.g, 1e-4f)
    }
}
