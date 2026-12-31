package com.s25studio.core.model

import java.util.Locale

/**
 * How long one photo takes, from the press until it is saved, and where that time goes. Every photo carries it
 * in its record, so a slow one says whether the camera or the app's own work took the time.
 */
class PhotoTimer(private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private var pressed = nowMs()
    private var camera = 0L
    private var frames = 0
    private var waiting = 0L
    private var saving = 0L
    /** When the camera handed over its last frame. */
    private var lastFrame = pressed

    /** The self-timer has run out: only now does the photo begin. */
    fun restart() { pressed = nowMs(); lastFrame = pressed; camera = 0; frames = 0; waiting = 0; saving = 0 }

    /** Time the camera needs: taking [frames], or getting ready for them (0). */
    inline fun <T> camera(frames: Int = 1, block: () -> T): T {
        val t = now()
        try { return block() } finally { addCamera(now() - t, frames) }
    }

    inline fun <T> saving(block: () -> T): T {
        val t = now()
        try { return block() } finally { addSaving(now() - t) }
    }

    /** The app starts on this photo only now; since its last frame it was busy with others. */
    fun startsAfterOthers() { waiting += nowMs() - lastFrame }

    fun now(): Long = nowMs()
    fun addCamera(ms: Long, count: Int) { camera += ms; frames += count; lastFrame = nowMs() }
    fun addSaving(ms: Long) { saving += ms }

    val seconds: Double get() = (nowMs() - pressed) / 1000.0

    /** For the short message after a photo, such as "2.4 s". */
    fun short(): String = "%.1f s".format(Locale.US, seconds)

    /** For the photo's record. The file itself is written before it is copied to the gallery, so its own line stops there. */
    fun line(): String {
        val total = nowMs() - pressed
        fun s(ms: Long) = "%.1f s".format(Locale.US, ms / 1000.0)
        val parts = listOfNotNull(
            if (camera > 0) "camera ${s(camera)}" + (if (frames > 1) " for $frames frames" else "") else null,
            "processing ${s((total - camera - waiting - saving).coerceAtLeast(0))}",
            if (waiting >= 50) "waiting for other photos ${s(waiting)}" else null,
            if (saving > 0) "saving ${s(saving)}" else null,
        )
        return "Time: ${s(total)} from the press until ${if (saving > 0) "saved" else "ready to save"} (${parts.joinToString(", ")})"
    }
}
