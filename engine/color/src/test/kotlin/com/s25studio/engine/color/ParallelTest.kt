package com.s25studio.engine.color

import com.s25studio.core.model.LookId
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.atomic.AtomicIntegerArray

class ParallelTest {
    @Test fun everyIndexRunsExactlyOnce() {
        val hits = AtomicIntegerArray(10_007)
        Parallel.forRanges(hits.length(), threads = 8, minChunk = 100) { a, b -> for (i in a until b) hits.incrementAndGet(i) }
        for (i in 0 until hits.length()) assertEquals(1, hits.get(i))
    }

    @Test fun parallelLutMatchesPerPixelApply() {
        val lut = Lut3D.bake(SignatureLooks.gradeAt(LookId.CIN, 1f), 17)
        val px = IntArray(300_000) { (0xFF shl 24) or ((it * 2654435761L).toInt() and 0xFFFFFF) }
        val expected = px.copyOf()
        val out = Rgb()
        for (i in expected.indices) {
            val p = expected[i]
            val inv = 1f / 255f
            lut.apply(((p shr 16) and 0xFF) * inv, ((p shr 8) and 0xFF) * inv, (p and 0xFF) * inv, out)
            expected[i] = (0xFF shl 24) or (Lut3D.to8(out.r) shl 16) or (Lut3D.to8(out.g) shl 8) or Lut3D.to8(out.b)
        }
        lut.applyArgb(px)
        assertArrayEquals(expected, px)
    }
}
