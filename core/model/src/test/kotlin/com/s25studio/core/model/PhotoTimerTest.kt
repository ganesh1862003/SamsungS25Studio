package com.s25studio.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoTimerTest {
    private var t = 1000L
    private val timer = PhotoTimer { t }

    @Test fun oneFrame() {
        timer.camera { t += 700 }
        t += 1500
        assertEquals("Time: 2.2 s from the press until ready to save (camera 0.7 s, processing 1.5 s)", timer.line())
        timer.saving { t += 200 }
        assertEquals("Time: 2.4 s from the press until saved (camera 0.7 s, processing 1.5 s, saving 0.2 s)", timer.line())
        assertEquals("2.4 s", timer.short())
    }

    @Test fun mergedFramesBehindAnotherPhoto() {
        timer.camera(frames = 0) { t += 400 }
        repeat(4) { timer.camera { t += 600 }; t += 300 }
        // The merge itself is over; a photo taken before is still being saved.
        timer.camera { t += 600 }
        t += 1000; timer.startsAfterOthers(); t += 2000
        assertEquals("Time: 7.6 s from the press until ready to save (camera 3.4 s for 5 frames, processing 3.2 s, waiting for other photos 1.0 s)", timer.line())
    }

    @Test fun selfTimerDoesNotCount() {
        t += 10_000; timer.restart(); timer.camera { t += 500 }; t += 500
        assertEquals("Time: 1.0 s from the press until ready to save (camera 0.5 s, processing 0.5 s)", timer.line())
    }

    @Test fun failedCaptureStillCounts() {
        runCatching { timer.camera(frames = 0) { t += 3000; error("no photo") } }
        timer.camera { t += 500 }
        assertEquals("Time: 3.5 s from the press until ready to save (camera 3.5 s, processing 0.0 s)", timer.line())
    }
}
