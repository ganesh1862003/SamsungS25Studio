package com.s25studio.camera.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.s25studio.core.model.GridType
import com.s25studio.core.model.LookId
import com.s25studio.core.model.ProcessingLevel
import com.s25studio.engine.imaging.PortraitBlur
import com.s25studio.engine.imaging.SkinFinish
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class UiStyle(val title: String) { GALAXY_NATIVE("Galaxy Native"), STUDIO_PRO("Studio Pro") }
enum class ThemeMode(val title: String) { SYSTEM("System"), DARK("Dark"), LIGHT("Light") }

data class AppSettings(
    val uiStyle: UiStyle = UiStyle.GALAXY_NATIVE,
    val theme: ThemeMode = ThemeMode.DARK,
    val grid: GridType = GridType.THIRDS,
    /** Off by default: a clean viewfinder first; Settings > Viewfinder turns it on. */
    val histogram: Boolean = false,
    val zebra: Boolean = false,
    val zebraThreshold: Float = 0.95f,
    val focusPeaking: Boolean = false,
    val level: Boolean = true,
    val haptics: Boolean = true,
    val smartDirector: Boolean = true,
    /** Off by default: Director only suggests; the user taps Apply. */
    val directorAutoApply: Boolean = false,
    /** Keep the active mode's exposure, white balance and focus matched to the live view. */
    val liveCalibration: Boolean = true,
    /** Stream straight from the telephoto at its zoom and above, instead of letting the camera pick a lens. */
    val forceTelephoto: Boolean = false,
    /** Short shutter lag (zero-shutter-lag / minimum-latency capture) instead of the slower maximum-quality sequence. */
    val fastShutter: Boolean = true,
    /** Dim handheld shots: merge several short frames instead of one slow, blurry frame. */
    val lowLightMerge: Boolean = true,
    /** Dim shots: use the phone's own Night processing when it offers it to apps (see PhoneNight). */
    val phoneNight: Boolean = true,
    /** Ask the on-phone language model (Gemini Nano) about the scene when the other models are unsure. */
    val aiSceneCheck: Boolean = true,
    /** Auto Scene merges 3 exposures when a bright window or sky would wash out. */
    val autoHdr: Boolean = true,
    /** Auto Scene blurs the background of selfies and portraits a little and touches up food, sky and plant colours. */
    val autoTouches: Boolean = true,
    /** Every new photo with a look: grain cleaned, dark areas opened, bright ones held. */
    val photoFinish: Boolean = true,
    /** Set when this phone was seen ignoring a direct telephoto stream (the S25 does): the Telephoto option is then unavailable. */
    val telephotoIgnored: Boolean = false,
    /** How flash photos are taken (a FlashMethod name), chosen by the self-test on this phone. */
    val flashMethod: String = "PRE_FLASH",
    val defaultLook: LookId = LookId.NAT,
    val defaultLookIntensity: Float = 1f,
    val jpegQuality: Int = 95,
    val keepOriginals: Boolean = true,
    val stripLocation: Boolean = true,
    val onboardingDone: Boolean = false,
    /** How much of the phone's own noise reduction and sharpening each photo gets. */
    val processing: ProcessingLevel = ProcessingLevel.STOCK,
    /** Optical stabilisation; tripod users may turn it off. */
    val opticalStabilization: Boolean = true,
    /** Save captures as lossless PNG instead of JPEG. */
    val capturePng: Boolean = false,
    /** Portrait mode: how strongly the background is blurred. */
    val portraitBlur: PortraitBlur = PortraitBlur.MEDIUM,
    val skinFinish: SkinFinish = SkinFinish.NATURAL,
    /** Save front-camera photos mirrored, as the preview shows them. */
    val mirrorSelfies: Boolean = false,
    /** Editor tool use counts and pinned tools, for the Faves row (see engine Faves). */
    val editorUsage: String = "",
    val editorPinned: String = "",
)

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

class SettingsRepository(private val context: Context) {
    private object K {
        val uiStyle = stringPreferencesKey("ui_style")
        val theme = stringPreferencesKey("theme")
        val grid = stringPreferencesKey("grid")
        val histogram = booleanPreferencesKey("histogram")
        val zebra = booleanPreferencesKey("zebra")
        val zebraThreshold = floatPreferencesKey("zebra_threshold")
        val peaking = booleanPreferencesKey("peaking")
        val level = booleanPreferencesKey("level")
        val haptics = booleanPreferencesKey("haptics")
        val director = booleanPreferencesKey("director")
        val directorAuto = booleanPreferencesKey("director_auto")
        val liveCal = booleanPreferencesKey("live_calibration")
        val forceTele = booleanPreferencesKey("force_telephoto")
        val fastShutter = booleanPreferencesKey("fast_shutter")
        val lowLightMerge = booleanPreferencesKey("low_light_merge")
        val phoneNight = booleanPreferencesKey("phone_night")
        val aiScene = booleanPreferencesKey("ai_scene_check")
        val autoHdr = booleanPreferencesKey("auto_hdr")
        val autoTouches = booleanPreferencesKey("auto_touches")
        val photoFinish = booleanPreferencesKey("photo_finish")
        val telephotoIgnored = booleanPreferencesKey("telephoto_ignored")
        // v2: preview.40's self-test saved the brightest method (the torch, at ISO 785); that choice is dropped.
        val flashMethod = stringPreferencesKey("flash_method_v2")
        val look = stringPreferencesKey("look")
        val lookIntensity = floatPreferencesKey("look_intensity")
        val jpegQuality = intPreferencesKey("jpeg_quality")
        val keepOriginals = booleanPreferencesKey("keep_originals")
        val stripLocation = booleanPreferencesKey("strip_location")
        val onboarding = booleanPreferencesKey("onboarding")
        val processing = stringPreferencesKey("processing")
        val ois = booleanPreferencesKey("ois")
        val png = booleanPreferencesKey("capture_png")
        val portraitBlur = stringPreferencesKey("portrait_blur")
        val skinFinish = stringPreferencesKey("skin_finish")
        val mirrorSelfies = booleanPreferencesKey("mirror_selfies")
        val usage = stringPreferencesKey("editor_usage")
        val pinned = stringPreferencesKey("editor_pinned")
    }

    private fun read(p: Preferences): AppSettings {
        val d = AppSettings()
        return AppSettings(
            uiStyle = p[K.uiStyle]?.let { runCatching { UiStyle.valueOf(it) }.getOrNull() } ?: d.uiStyle,
            theme = p[K.theme]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: d.theme,
            grid = p[K.grid]?.let { runCatching { GridType.valueOf(it) }.getOrNull() } ?: d.grid,
            histogram = p[K.histogram] ?: d.histogram,
            zebra = p[K.zebra] ?: d.zebra,
            zebraThreshold = p[K.zebraThreshold] ?: d.zebraThreshold,
            focusPeaking = p[K.peaking] ?: d.focusPeaking,
            level = p[K.level] ?: d.level,
            haptics = p[K.haptics] ?: d.haptics,
            smartDirector = p[K.director] ?: d.smartDirector,
            directorAutoApply = p[K.directorAuto] ?: d.directorAutoApply,
            liveCalibration = p[K.liveCal] ?: d.liveCalibration,
            forceTelephoto = p[K.forceTele] ?: d.forceTelephoto,
            fastShutter = p[K.fastShutter] ?: d.fastShutter,
            lowLightMerge = p[K.lowLightMerge] ?: d.lowLightMerge,
            phoneNight = p[K.phoneNight] ?: d.phoneNight,
            aiSceneCheck = p[K.aiScene] ?: d.aiSceneCheck,
            autoHdr = p[K.autoHdr] ?: d.autoHdr,
            autoTouches = p[K.autoTouches] ?: d.autoTouches,
            photoFinish = p[K.photoFinish] ?: d.photoFinish,
            telephotoIgnored = p[K.telephotoIgnored] ?: d.telephotoIgnored,
            flashMethod = p[K.flashMethod] ?: d.flashMethod,
            defaultLook = p[K.look]?.let { runCatching { LookId.valueOf(it) }.getOrNull() } ?: d.defaultLook,
            defaultLookIntensity = p[K.lookIntensity] ?: d.defaultLookIntensity,
            jpegQuality = p[K.jpegQuality] ?: d.jpegQuality,
            keepOriginals = p[K.keepOriginals] ?: d.keepOriginals,
            stripLocation = p[K.stripLocation] ?: d.stripLocation,
            onboardingDone = p[K.onboarding] ?: d.onboardingDone,
            processing = p[K.processing]?.let { runCatching { ProcessingLevel.valueOf(it) }.getOrNull() } ?: d.processing,
            opticalStabilization = p[K.ois] ?: d.opticalStabilization,
            capturePng = p[K.png] ?: d.capturePng,
            portraitBlur = p[K.portraitBlur]?.let { runCatching { PortraitBlur.valueOf(it) }.getOrNull() } ?: d.portraitBlur,
            skinFinish = p[K.skinFinish]?.let { runCatching { SkinFinish.valueOf(it) }.getOrNull() } ?: d.skinFinish,
            mirrorSelfies = p[K.mirrorSelfies] ?: d.mirrorSelfies,
            editorUsage = p[K.usage] ?: d.editorUsage,
            editorPinned = p[K.pinned] ?: d.editorPinned,
        )
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { p -> read(p) }

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.dataStore.edit { p ->
            val cur = read(p)
            val n = transform(cur)
            p[K.uiStyle] = n.uiStyle.name; p[K.theme] = n.theme.name; p[K.grid] = n.grid.name
            p[K.histogram] = n.histogram; p[K.zebra] = n.zebra; p[K.zebraThreshold] = n.zebraThreshold
            p[K.peaking] = n.focusPeaking; p[K.level] = n.level; p[K.haptics] = n.haptics
            p[K.director] = n.smartDirector; p[K.directorAuto] = n.directorAutoApply; p[K.liveCal] = n.liveCalibration; p[K.forceTele] = n.forceTelephoto; p[K.fastShutter] = n.fastShutter; p[K.lowLightMerge] = n.lowLightMerge; p[K.phoneNight] = n.phoneNight; p[K.aiScene] = n.aiSceneCheck; p[K.autoHdr] = n.autoHdr; p[K.telephotoIgnored] = n.telephotoIgnored; p[K.flashMethod] = n.flashMethod
            p[K.look] = n.defaultLook.name; p[K.lookIntensity] = n.defaultLookIntensity; p[K.jpegQuality] = n.jpegQuality
            p[K.keepOriginals] = n.keepOriginals; p[K.stripLocation] = n.stripLocation; p[K.onboarding] = n.onboardingDone
            p[K.processing] = n.processing.name; p[K.ois] = n.opticalStabilization; p[K.png] = n.capturePng
            p[K.autoTouches] = n.autoTouches; p[K.photoFinish] = n.photoFinish; p[K.portraitBlur] = n.portraitBlur.name; p[K.skinFinish] = n.skinFinish.name; p[K.mirrorSelfies] = n.mirrorSelfies
            p[K.usage] = n.editorUsage; p[K.pinned] = n.editorPinned
        }
    }
}
