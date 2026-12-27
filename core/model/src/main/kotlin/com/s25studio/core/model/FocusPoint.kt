package com.s25studio.core.model

/**
 * Where a point of the upright picture lies on the sensor. ML Kit gives faces and objects in the
 * upright analysis frame, but the camera's focus and metering regions are in the sensor's own
 * orientation, which on phones is turned 90 degrees from portrait. [rotation] is the clockwise
 * rotation that makes a sensor frame upright (CameraX's rotationDegrees for that frame).
 */
object FocusPoint {
    fun toSensor(x: Float, y: Float, rotation: Int): Pair<Float, Float> = when (((rotation % 360) + 360) % 360) {
        90 -> y to 1f - x
        180 -> 1f - x to 1f - y
        270 -> 1f - y to x
        else -> x to y
    }

    /** The inverse: a sensor point in the upright picture. */
    fun toUpright(u: Float, v: Float, rotation: Int): Pair<Float, Float> = when (((rotation % 360) + 360) % 360) {
        90 -> 1f - v to u
        180 -> 1f - u to 1f - v
        270 -> v to 1f - u
        else -> u to v
    }
}
