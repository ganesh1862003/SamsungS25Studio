package com.s25studio.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LensOptionsTest {
    @Test fun teleThatMeasuresJustUnder3xIsLabelled3x() {
        // On the phone the tele came out at 2.9x from focal length / sensor size; it should read 3x.
        val t = GalaxyS25Fixture.tele
        val scale = 2.88f * GalaxyS25Fixture.logical.equivalentFocalLength35mm / t.equivalentFocalLength35mm
        val tele = t.copy(focalLengthsMm = listOf(t.focalLengthsMm.first() * scale))
        val device = GalaxyS25Fixture.device.copy(lenses = GalaxyS25Fixture.device.lenses.map { if (it.cameraId == "6") tele else it })
        val opts = LensOptions.forCamera(device, GalaxyS25Fixture.logical)
        val labels = opts.map { it.label }
        assertTrue(labels.toString(), "3x" in labels)
        assertTrue(labels.toString(), labels.none { it.startsWith("2.9") })
        assertEquals(3f, opts.first { it.label == "3x" }.zoomRatio, 0.001f)
    }
}
