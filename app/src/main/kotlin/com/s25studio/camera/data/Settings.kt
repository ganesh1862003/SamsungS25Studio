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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class UiStyle(val title: String) { GALAXY_NATIVE("Galaxy Native"), STUDIO_PRO("Studio Pro") }
enum class ThemeMode(val title: String) { SYSTEM("System"), DARK("Dark"), LIGHT("Light") }

data class AppSettings(
    val uiStyle: UiStyle = UiStyle.GALAXY_NATIVE,
    val theme: ThemeMode = ThemeMode.DARK,
    val grid: GridType = GridType.THIRDS,
    val histogram: Boolean = true,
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
    val defaultLook: LookId = LookId.NAT,
    val defaultLookIntensity: Float = 1f,
    val jpegQuality: Int = 95,
    val keepOriginals: Boolean = true,
    val stripLocation: Boolean = true,
    val onboardingDone: Boolean = false,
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
        val look = stringPreferencesKey("look")
        val lookIntensity = floatPreferencesKey("look_intensity")
        val jpegQuality = intPreferencesKey("jpeg_quality")
        val keepOriginals = booleanPreferencesKey("keep_originals")
        val stripLocation = booleanPreferencesKey("strip_location")
        val onboarding = booleanPreferencesKey("onboarding")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { p ->
        val d = AppSettings()
        AppSettings(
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
            defaultLook = p[K.look]?.let { runCatching { LookId.valueOf(it) }.getOrNull() } ?: d.defaultLook,
            defaultLookIntensity = p[K.lookIntensity] ?: d.defaultLookIntensity,
            jpegQuality = p[K.jpegQuality] ?: d.jpegQuality,
            keepOriginals = p[K.keepOriginals] ?: d.keepOriginals,
            stripLocation = p[K.stripLocation] ?: d.stripLocation,
            onboardingDone = p[K.onboarding] ?: d.onboardingDone,
        )
    }

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.dataStore.edit { p ->
            val cur = AppSettings(
                uiStyle = p[K.uiStyle]?.let { runCatching { UiStyle.valueOf(it) }.getOrNull() } ?: UiStyle.GALAXY_NATIVE,
                theme = p[K.theme]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.DARK,
                grid = p[K.grid]?.let { runCatching { GridType.valueOf(it) }.getOrNull() } ?: GridType.THIRDS,
                histogram = p[K.histogram] ?: true, zebra = p[K.zebra] ?: false, zebraThreshold = p[K.zebraThreshold] ?: 0.95f,
                focusPeaking = p[K.peaking] ?: false, level = p[K.level] ?: true, haptics = p[K.haptics] ?: true,
                smartDirector = p[K.director] ?: true, directorAutoApply = p[K.directorAuto] ?: false, liveCalibration = p[K.liveCal] ?: true, forceTelephoto = p[K.forceTele] ?: false, fastShutter = p[K.fastShutter] ?: true,
                defaultLook = p[K.look]?.let { runCatching { LookId.valueOf(it) }.getOrNull() } ?: LookId.NAT,
                defaultLookIntensity = p[K.lookIntensity] ?: 1f, jpegQuality = p[K.jpegQuality] ?: 95,
                keepOriginals = p[K.keepOriginals] ?: true, stripLocation = p[K.stripLocation] ?: true,
                onboardingDone = p[K.onboarding] ?: false,
            )
            val n = transform(cur)
            p[K.uiStyle] = n.uiStyle.name; p[K.theme] = n.theme.name; p[K.grid] = n.grid.name
            p[K.histogram] = n.histogram; p[K.zebra] = n.zebra; p[K.zebraThreshold] = n.zebraThreshold
            p[K.peaking] = n.focusPeaking; p[K.level] = n.level; p[K.haptics] = n.haptics
            p[K.director] = n.smartDirector; p[K.directorAuto] = n.directorAutoApply; p[K.liveCal] = n.liveCalibration; p[K.forceTele] = n.forceTelephoto; p[K.fastShutter] = n.fastShutter
            p[K.look] = n.defaultLook.name; p[K.lookIntensity] = n.defaultLookIntensity; p[K.jpegQuality] = n.jpegQuality
            p[K.keepOriginals] = n.keepOriginals; p[K.stripLocation] = n.stripLocation; p[K.onboarding] = n.onboardingDone
        }
    }
}
