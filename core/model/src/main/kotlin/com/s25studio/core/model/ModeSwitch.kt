package com.s25studio.core.model

/**
 * The settings a newly chosen mode starts from. A preset's own choices end with it: on the S25 (preview.44) Food
 * mode's Vibrant look, quality and single focus were still on after going back to Auto Scene. What the user
 * locked by setting it by hand stays, and so do the zoom and the drive counts.
 */
object ModeSwitch {
    /** [leavingFlash]: the preset being left had turned the flash on itself. */
    fun start(cur: CaptureSettings, target: CameraMode, locks: ManualLocks, defaultLook: LookId, defaultLookIntensity: Float, leavingFlash: Boolean = false): CaptureSettings {
        val base = cur.copy(
            drive = target.defaultDrive, timerSeconds = 0,
            look = if (locks.look) cur.look else defaultLook,
            lookIntensity = if (locks.look) cur.lookIntensity else defaultLookIntensity,
            format = if (locks.format) cur.format else ImageFormat.JPEG,
            focus = if (locks.focus) cur.focus else FocusStrategy.Continuous,
            flash = cur.flash && !leavingFlash,
        )
        // Pro Manual starts from the exposure the camera is using now.
        if (target == CameraMode.PRO_MANUAL) return base
        return base.copy(
            iso = if (locks.iso) cur.iso else null,
            shutterNs = if (locks.shutter) cur.shutterNs else null,
            whiteBalance = if (locks.whiteBalance) cur.whiteBalance else WhiteBalance.Auto,
            metering = if (locks.metering) cur.metering else MeteringMode.MATRIX,
            exposureCompensationEv = if (locks.ev) cur.exposureCompensationEv else 0f,
        )
    }
}
