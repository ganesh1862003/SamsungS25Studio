package com.s25studio.engine.imaging.computational

/**
 * Puts frames of one still scene in order of sharpness without decoding them: at the same exposure a JPEG is
 * smaller the more its fine detail is blurred.
 */
object SharpestFrames {
    /** A frame below this share of the largest one was blurred by the hand. */
    const val BLURRED = 0.9

    /** The sharpest first, without the blurred ones; at least half of the frames stay, against the noise. */
    fun <T> order(frames: List<T>, bytes: (T) -> Int): List<T> {
        val sorted = frames.sortedByDescending(bytes)
        val top = sorted.firstOrNull()?.let(bytes) ?: return sorted
        return sorted.filterIndexed { i, f -> i < (frames.size + 1) / 2 || bytes(f) >= top * BLURRED }
    }
}
