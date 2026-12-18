package com.s25studio.core.model

import org.junit.Assert.*
import org.junit.Test

class ProcessingTest {
    private val all = setOf(0, 1, 2, 3)

    @Test fun naturalTurnsProcessingOff() {
        assertEquals(Camera2Modes.NR_OFF to Camera2Modes.EDGE_OFF, Camera2Modes.forLevel(ProcessingLevel.NATURAL, all, setOf(0, 1, 2)))
    }

    @Test fun stockUsesHighQuality() {
        assertEquals(Camera2Modes.NR_HIGH_QUALITY to Camera2Modes.EDGE_HIGH_QUALITY, Camera2Modes.forLevel(ProcessingLevel.STOCK, all, setOf(0, 1, 2)))
        assertEquals(null to Camera2Modes.EDGE_HIGH_QUALITY, Camera2Modes.forLevel(ProcessingLevel.STOCK, all, setOf(0, 1, 2), highQualityNr = false))
    }

    @Test fun neverAsksForAnUnsupportedMode() {
        // A camera that cannot switch noise reduction off falls back to the lightest it has.
        assertEquals(Camera2Modes.NR_MINIMAL to null, Camera2Modes.forLevel(ProcessingLevel.NATURAL, setOf(1, 2, 3), emptySet()))
        assertEquals(null to null, Camera2Modes.forLevel(ProcessingLevel.BALANCED, setOf(2), setOf(2)))
        ProcessingLevel.entries.forEach { l ->
            val (nr, edge) = Camera2Modes.forLevel(l, setOf(2), setOf(1))
            assertTrue(nr == null || nr == 2); assertTrue(edge == null || edge == 1)
        }
    }

    @Test fun levelsCycleAndSuggestBalancedInTheDark() {
        assertEquals(ProcessingLevel.BALANCED, ProcessingLevel.STOCK.next())
        assertEquals(ProcessingLevel.STOCK, ProcessingLevel.NATURAL.next())
        assertTrue(Camera2Modes.suggestBalanced(ProcessingLevel.NATURAL, 3.0))
        assertFalse(Camera2Modes.suggestBalanced(ProcessingLevel.NATURAL, 11.0))
        assertFalse(Camera2Modes.suggestBalanced(ProcessingLevel.STOCK, 3.0))
    }

    @Test fun previewBoostOnlyInTheDark() {
        assertEquals(0f, PreviewBoost.stops(10.0), 0f)
        assertEquals(0f, PreviewBoost.stops(null), 0f)
        assertTrue(PreviewBoost.stops(1.0) > 0.5f)
        assertEquals(PreviewBoost.MAX_STOPS, PreviewBoost.stops(-10.0), 0f)
    }
}

class LensStatusTest {
    private val d = GalaxyS25Fixture.device
    private val base = GalaxyS25Fixture.logical

    @Test fun reportsThePhysicalLens() {
        val uw = LensStatus.describe(d, base, 0.6f, SensorReadout(activePhysicalCameraId = "2"))
        assertTrue(uw, uw.startsWith("Ultra-wide") && uw.endsWith("optical"))
        val tele = LensStatus.describe(d, base, 3f, SensorReadout(activePhysicalCameraId = "6"))
        assertTrue(tele, tele.startsWith("Telephoto") && tele.contains("66mm"))
    }

    @Test fun saysWhenTheMainCameraIsCropped() {
        // Indoors the S25 often stays on the main camera at 3x: the label must say so.
        val s = LensStatus.describe(d, base, 3f, SensorReadout(activePhysicalCameraId = "5"))
        assertTrue(s, s.startsWith("Wide") && s.contains("3.0x crop"))
        val two = LensStatus.describe(d, base, 2f, null)
        assertTrue(two, two.contains("2.0x crop"))
    }
}
