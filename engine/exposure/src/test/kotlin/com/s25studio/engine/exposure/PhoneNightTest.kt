package com.s25studio.engine.exposure

import com.s25studio.core.model.CameraMode
import com.s25studio.core.model.CaptureSettings
import com.s25studio.core.model.DriveMode
import com.s25studio.core.model.FocusStrategy
import com.s25studio.core.model.ImageFormat
import com.s25studio.core.model.WhiteBalance
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneNightTest {
    /** The snack plate of 29 Dec: Food mode, Restaurant Table preset (EV -0.4, night stack), auto everything. */
    private val snack = PhoneNight.Situation(offered = true, enabled = true, mode = CameraMode.FOOD,
        settings = CaptureSettings(drive = DriveMode.NIGHT_STACK, exposureCompensationEv = -0.4f), dimHandheld = false)

    @Test fun aDimPlateOfFoodGoesToThePhone() = assertTrue(PhoneNight.use(snack))

    @Test fun aSingleShotOnlyWhenDim() {
        for (d in listOf(DriveMode.SINGLE, DriveMode.TIMER)) {
            val s = snack.copy(settings = snack.settings.copy(drive = d))
            assertFalse(PhoneNight.use(s)); assertTrue(PhoneNight.use(s.copy(dimHandheld = true)))
        }
    }

    @Test fun notOfferedOrSwitchedOffStaysWithTheApp() {
        assertFalse(PhoneNight.use(snack.copy(offered = false))); assertFalse(PhoneNight.use(snack.copy(enabled = false)))
    }

    @Test fun whatTheUserSetByHandIsKept() {
        val c = snack.settings
        for (s in listOf(c.copy(iso = 800), c.copy(shutterNs = 20_000_000L), c.copy(whiteBalance = WhiteBalance.Kelvin(3200)),
            c.copy(focus = FocusStrategy.Manual(2f)), c.copy(focus = FocusStrategy.Infinity))) assertFalse("$s", PhoneNight.use(snack.copy(settings = s)))
        assertFalse(PhoneNight.use(snack.copy(locked = true)))
        for (f in ImageFormat.entries.filter { it.needsRaw || it == ImageFormat.ULTRA_HDR }) assertFalse("$f", PhoneNight.use(snack.copy(settings = c.copy(format = f))))
    }

    @Test fun screensMovementFlashAndOtherDrivesStayWithTheApp() {
        assertFalse(PhoneNight.use(snack.copy(onScreen = true))); assertFalse(PhoneNight.use(snack.copy(peopleMoving = true)))
        assertFalse(PhoneNight.use(snack.copy(flash = true))); assertFalse(PhoneNight.use(snack.copy(directLens = true)))
        for (d in DriveMode.entries - setOf(DriveMode.NIGHT_STACK, DriveMode.SINGLE, DriveMode.TIMER))
            assertFalse("$d", PhoneNight.use(snack.copy(settings = snack.settings.copy(drive = d), dimHandheld = true)))
        for (m in listOf(CameraMode.PRO_MANUAL, CameraMode.RAW_STUDIO, CameraMode.ASTRO)) assertFalse("$m", PhoneNight.use(snack.copy(mode = m)))
    }
}
