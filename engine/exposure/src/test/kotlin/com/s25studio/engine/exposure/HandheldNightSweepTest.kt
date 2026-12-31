package com.s25studio.engine.exposure

import com.s25studio.core.model.TestDevices
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * The low-light merge in every combination of zoom, what auto exposure picked, people or not, and
 * washed-out highlights, against the Galaxy S25's own camera (303 measured stock photos: at 3x it
 * shoots 1/100 s at ISO 125-250 in EV 6-9 and 1/33 s at ISO 500-1000 in EV 4-6, never above
 * ISO 3200, and its slower shutters are whole multiples of 10 ms).
 */
class HandheldNightSweepTest {
    private val lens = TestDevices.flagshipWide
    private val zooms = listOf(0.6, 1.0, 2.0, 3.0, 5.0, 10.0)
    private val isos = listOf(50, 125, 250, 500, 1000, 1600, 2500, 3200, 5000, 6400)
    private val shutterDens = listOf(250, 100, 60, 50, 33, 25, 15, 8, 4)

    @Test fun everyCombination() {
        val problems = mutableListOf<String>()
        var checked = 0; var merged = 0
        for (z in zooms) for (iso in isos) for (den in shutterDens) for (people in listOf(false, true)) for (clip in listOf(0f, 0.05f)) {
            checked++
            val t = 1.0 / den
            val where = "%.1fx, auto ISO $iso 1/$den, ${if (people) "people" else "still"}, ${(clip * 100).toInt()}%% washed out".format(z)
            val p = HandheldNight.plan(iso, (t * 1e9).toLong(), lens, people, 22.5 * z, clip) ?: continue
            merged++
            val ft = p.shutterNs / 1e9
            // 1. Together the frames gather at least the time of the frame they replace (or use every frame allowed).
            if (p.frames * ft < t * 0.98 && p.frames < HandheldNight.MAX_FRAMES) problems += "$where: ${p.frames} x 1/${(1 / ft).toInt()} gathers less than one auto frame"
            // 2. A decent-light 1/100 s or faster frame at low ISO is left alone, at any zoom.
            if (t <= 0.0101 && iso <= 400) problems += "$where: merged although auto was fine"
            // 3. Frames of 10 ms or longer are whole multiples of 10 ms.
            if (ft >= 0.0099 && abs(ft / 0.01 - Math.round(ft / 0.01)) > 0.02) problems += "$where: frame 1/${(1 / ft).toInt()} is not a whole 10 ms"
            // 4. No brightness added on top of washed-out highlights.
            if (clip > HandheldNight.CLIP_NO_GAIN && p.gainEv > 0.0) problems += "$where: +%.1f EV on washed-out highlights".format(p.gainEv)
            // 5. Frame shutters never slower than auto's own (that would add blur; 1/50 s instead of 1/60 s is a hair, and keeps lamps from banding) and within the shake limit for the lens.
            if (ft > maxOf(t, if (den == 60) 1.0 / 50 else 0.0) * 1.01) problems += "$where: frame 1/${(1 / ft).toInt()} is slower than auto's 1/$den"
            if (ft > 4.0 / (22.5 * z) * 1.01) problems += "$where: frame 1/${(1 / ft).toInt()} is too slow for %.0f mm".format(22.5 * z)
        }
        println("Low-light merge: $checked combinations, $merged merged, ${problems.size} problems"); problems.take(60).forEach { println("  $it") }
        assertTrue(problems.take(40).joinToString("\n"), problems.isEmpty())
    }
}
