package com.s25studio.engine.exposure

import com.s25studio.core.model.CameraMode
import com.s25studio.core.model.CaptureSettings
import com.s25studio.core.model.DriveMode
import com.s25studio.core.model.FocusStrategy
import com.s25studio.core.model.ImageFormat
import com.s25studio.core.model.WhiteBalance

/**
 * When a dim photo is handed to the phone maker's own night processing (Android's Night camera extension)
 * instead of the app's merge. The phone then chooses the exposure, takes the frames and merges them itself,
 * so nothing the user set by hand could be honoured: any such setting keeps the photo with the app.
 */
object PhoneNight {
    /** What is known at the press. [dimHandheld]: the app would merge short frames now (see [HandheldNight]). */
    data class Situation(
        val offered: Boolean,
        val enabled: Boolean,
        val mode: CameraMode,
        val settings: CaptureSettings,
        val dimHandheld: Boolean,
        val onScreen: Boolean = false,
        val flash: Boolean = false,
        val peopleMoving: Boolean = false,
        /** ISO, shutter, exposure or focus held by the user. */
        val locked: Boolean = false,
        /** Streaming straight from one physical lens, which the extension can't do. */
        val directLens: Boolean = false,
    )

    private val OWN_MODES = setOf(CameraMode.PRO_MANUAL, CameraMode.RAW_STUDIO, CameraMode.ASTRO, CameraMode.HDR, CameraMode.LONG_EXPOSURE, CameraMode.PANORAMA)

    fun use(s: Situation): Boolean {
        val c = s.settings
        if (!s.offered || !s.enabled || s.mode in OWN_MODES) return false
        val night = c.drive == DriveMode.NIGHT_STACK
        if (!night && !(s.dimHandheld && (c.drive == DriveMode.SINGLE || c.drive == DriveMode.TIMER))) return false
        // A film shows another picture in each frame; someone dancing needs frames shorter than the phone's night ones.
        if (s.onScreen || s.flash || s.peopleMoving || s.locked || s.directLens) return false
        if (c.format.needsRaw || c.format == ImageFormat.ULTRA_HDR) return false
        return c.iso == null && c.shutterNs == null && c.whiteBalance == WhiteBalance.Auto &&
            c.focus !is FocusStrategy.Manual && c.focus != FocusStrategy.Infinity
    }
}
