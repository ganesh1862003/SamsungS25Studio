package com.s25studio.camera.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.view.OrientationEventListener
import android.view.Surface
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlin.math.abs

/**
 * Locks the hosting activity to portrait while on screen (like a stock camera app: the viewfinder
 * never flips sideways) and follows the physical device orientation instead.
 *
 * [onSurfaceRotation] receives Surface.ROTATION_* for the camera's capture/analysis target rotation,
 * so photos are still saved upright when the phone is held in landscape. The returned value is the
 * angle (degrees) UI icons should be rotated by so they stay readable.
 */
@Composable
fun portraitLockedIconRotation(onSurfaceRotation: (Int) -> Unit): Float {
    val ctx = LocalContext.current
    var deviceDeg by remember { mutableIntStateOf(0) }
    // Accumulated (unwrapped) icon angle so the animation always takes the short way round.
    var iconTarget by remember { mutableIntStateOf(0) }
    val callback by rememberUpdatedState(onSurfaceRotation)

    DisposableEffect(ctx) {
        val activity = ctx.findActivity()
        val previous = activity?.requestedOrientation
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        val listener = object : OrientationEventListener(ctx) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN) return
                val snapped = snapOrientation(orientation, deviceDeg)
                if (snapped == deviceDeg) return
                val delta = (((-snapped) - (-deviceDeg)) % 360 + 540) % 360 - 180
                iconTarget += delta
                deviceDeg = snapped
                callback(surfaceRotationFor(snapped))
            }
        }
        if (listener.canDetectOrientation()) listener.enable()
        onDispose {
            listener.disable()
            if (activity != null && previous != null) activity.requestedOrientation = previous
        }
    }
    val angle by animateFloatAsState(iconTarget.toFloat(), label = "iconRotation")
    return angle
}

/** Snap a 0..359 sensor orientation to 0/90/180/270 with hysteresis around [current]. */
internal fun snapOrientation(orientation: Int, current: Int): Int {
    val dist = abs(((orientation - current) % 360 + 540) % 360 - 180)
    if (dist < 60) return current
    return when (orientation) {
        in 45 until 135 -> 90
        in 135 until 225 -> 180
        in 225 until 315 -> 270
        else -> 0
    }
}

/** Device orientation (clockwise degrees) to the target rotation CameraX expects (per CameraX docs). */
internal fun surfaceRotationFor(deg: Int): Int = when (deg) {
    90 -> Surface.ROTATION_270
    180 -> Surface.ROTATION_180
    270 -> Surface.ROTATION_90
    else -> Surface.ROTATION_0
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
