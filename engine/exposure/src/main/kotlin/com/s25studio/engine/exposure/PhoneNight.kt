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
        /** Brightness of the scene metered from the live view (EV100). */
        val meteredEv: Double? = null,
    )

    private val OWN_MODES = setOf(CameraMode.PRO_MANUAL, CameraMode.RAW_STUDIO, CameraMode.ASTRO, CameraMode.HDR, CameraMode.LONG_EXPOSURE, CameraMode.PANORAMA)

    /** At this brightness (EV100) and below a handheld photo is dim; the same light as [HandheldNight]'s limit at f/1.8. */
    const val DIM_EV = 3.3
    /**
     * A preset's own shutter in this range (1/160 to 1/4 s) only suits the light and a posing person: portrait
     * presets use up to 1/160 s. A faster one is there to freeze movement, a slower one to blur it.
     */
    private val ORDINARY_SHUTTER = 6_000_000L..250_000_000L

    fun use(s: Situation): Boolean = whyNot(s) == null

    /** Too dark for one good frame by hand. With ISO and shutter fixed by a preset, only the metered light tells. */
    fun dim(s: Situation): Boolean = s.dimHandheld || s.settings.drive == DriveMode.NIGHT_STACK ||
        (s.settings.isManualExposure && s.meteredEv != null && s.meteredEv <= DIM_EV)

    /**
     * Why a photo stays with the app, in plain words for its record; null when it goes to the phone.
     * A preset fixes ISO and shutter too (S25, 30 Dec: portraits at ISO 1684 to 3368 stayed noisy because the app
     * took a preset's values for the user's), so only [Situation.locked] says that the user set them.
     */
    fun whyNot(s: Situation): String? {
        val c = s.settings
        return when {
            !s.enabled -> "off in Settings"
            !s.offered -> "not offered at this camera and zoom, or it failed before"
            s.mode in OWN_MODES -> "${s.mode.title} mode"
            c.drive != DriveMode.NIGHT_STACK && c.drive != DriveMode.SINGLE && c.drive != DriveMode.TIMER -> "drive ${c.drive.name.lowercase()}"
            !dim(s) -> "bright enough"
            // A film shows another picture in each frame; someone dancing needs frames shorter than the phone's night ones.
            s.onScreen -> "a screen or projection"
            s.flash -> "flash on"
            s.peopleMoving -> "people moving"
            s.locked -> "exposure, colour or focus set by hand"
            s.directLens -> "direct telephoto stream"
            c.format.needsRaw || c.format == ImageFormat.ULTRA_HDR -> "format ${c.format.label}"
            c.shutterNs != null && c.shutterNs !in ORDINARY_SHUTTER -> "the preset's shutter is for movement"
            c.whiteBalance != WhiteBalance.Auto -> "fixed white balance"
            c.focus is FocusStrategy.Manual || c.focus == FocusStrategy.Infinity -> "fixed focus"
            else -> null
        }
    }
}
