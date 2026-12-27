package com.s25studio.camera.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.s25studio.camera.data.ThemeMode
import com.s25studio.camera.data.UiStyle

/**
 * S25 Studio design system. Original styling (no Samsung assets). Minimal by rule: neutral greys
 * that never tint the photo next to them, one accent colour used only for what is on or active,
 * and no outlines or dividers where spacing does the job. Two interface styles share the components:
 *  - Galaxy Native: blue accent, roomier controls.
 *  - Studio Pro: amber accent, denser controls.
 */
@Immutable
data class StudioTokens(
    val style: UiStyle,
    val accent: Color,
    val accentOn: Color,
    val warning: Color,
    val ok: Color,
    val overlayScrim: Color,
    val cornerLarge: Dp,
    val cornerSmall: Dp,
    val touchTarget: Dp,
    val readoutFont: FontFamily,
    val controlSpacing: Dp,
)

val LocalStudio = staticCompositionLocalOf {
    StudioTokens(UiStyle.GALAXY_NATIVE, Color(0xFF4FA3FF), Color.Black, Color(0xFFFFB020), Color(0xFF3DDC84),
        Color(0xA6000000), 24.dp, 16.dp, 56.dp, FontFamily.Default, 12.dp)
}

/**
 * Camera overlay tokens. The scrims are dark enough that white text on them keeps at least 4.5:1
 * contrast (WCAG AA) even when the live preview behind is pure white (checked in ThemeContrastTest).
 */
internal fun studioTokens(style: UiStyle) = when (style) {
    UiStyle.GALAXY_NATIVE -> StudioTokens(style, Color(0xFF4FA3FF), Color(0xFF00182F), Color(0xFFFFB020), Color(0xFF3DDC84),
        Color(0xA6000000), 24.dp, 16.dp, 56.dp, FontFamily.Default, 12.dp)
    UiStyle.STUDIO_PRO -> StudioTokens(style, Color(0xFFFFB300), Color(0xFF1F1400), Color(0xFFFF5A36), Color(0xFF7CFF6B),
        Color(0xB3000000), 20.dp, 12.dp, 48.dp, FontFamily.Default, 8.dp)
}

/**
 * Full Material 3 colour scheme. Every role that components read is set explicitly: leaving roles
 * such as secondaryContainer or surfaceContainer at their defaults makes Material fall back to its
 * purple baseline palette, so chips, the navigation bar, dialogs and sheets would not match the app.
 */
internal fun studioColorScheme(style: UiStyle, dark: Boolean): ColorScheme {
    val t = studioTokens(style)
    val pro = style == UiStyle.STUDIO_PRO
    return if (dark) darkColorScheme(
        primary = t.accent, onPrimary = t.accentOn,
        primaryContainer = if (pro) Color(0xFF4A3300) else Color(0xFF0D3A66), onPrimaryContainer = if (pro) Color(0xFFFFDDA6) else Color(0xFFD4E6FF),
        secondary = Color(0xFFC8C8C8), onSecondary = Color(0xFF141414),
        secondaryContainer = Color(0xFF2E2E2E), onSecondaryContainer = Color(0xFFF2F2F2),
        tertiary = Color(0xFF7FD3C4), onTertiary = Color(0xFF00201B),
        tertiaryContainer = Color(0xFF1F3B36), onTertiaryContainer = Color(0xFFC9F1E9),
        background = Color.Black, onBackground = Color(0xFFF2F2F2),
        surface = Color.Black, onSurface = Color(0xFFF2F2F2),
        surfaceVariant = Color(0xFF232323), onSurfaceVariant = Color(0xFFB3B3B3),
        surfaceTint = t.accent,
        surfaceDim = Color.Black, surfaceBright = Color(0xFF2E2E2E),
        surfaceContainerLowest = Color.Black, surfaceContainerLow = Color(0xFF161616), surfaceContainer = Color(0xFF1C1C1C),
        surfaceContainerHigh = Color(0xFF222222), surfaceContainerHighest = Color(0xFF2A2A2A),
        inverseSurface = Color(0xFFF2F2F2), inverseOnSurface = Color(0xFF161616), inversePrimary = if (pro) Color(0xFF8A5A00) else Color(0xFF0B63CE),
        outline = Color(0xFF757575), outlineVariant = Color(0xFF333333),
        error = Color(0xFFFF5A5A), onError = Color(0xFF2D0000), errorContainer = Color(0xFF5A1010), onErrorContainer = Color(0xFFFFDAD6),
        scrim = Color.Black,
    ) else lightColorScheme(
        primary = if (pro) Color(0xFF8A5A00) else Color(0xFF0B63CE), onPrimary = Color.White,
        primaryContainer = if (pro) Color(0xFFFFDDA6) else Color(0xFFD4E6FF), onPrimaryContainer = if (pro) Color(0xFF281800) else Color(0xFF001C3A),
        secondary = Color(0xFF4A4A4A), onSecondary = Color.White,
        secondaryContainer = Color(0xFFE2E2E2), onSecondaryContainer = Color(0xFF161616),
        tertiary = Color(0xFF006B5E), onTertiary = Color.White,
        tertiaryContainer = Color(0xFFC9F1E9), onTertiaryContainer = Color(0xFF00201B),
        background = Color(0xFFF7F7F7), onBackground = Color(0xFF161616),
        surface = Color(0xFFF7F7F7), onSurface = Color(0xFF161616),
        surfaceVariant = Color(0xFFECECEC), onSurfaceVariant = Color(0xFF565656),
        surfaceTint = if (pro) Color(0xFF8A5A00) else Color(0xFF0B63CE),
        surfaceDim = Color(0xFFDEDEDE), surfaceBright = Color.White,
        surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White, surfaceContainer = Color.White,
        surfaceContainerHigh = Color.White, surfaceContainerHighest = Color(0xFFE8E8E8),
        inverseSurface = Color(0xFF2E2E2E), inverseOnSurface = Color(0xFFF2F2F2), inversePrimary = if (pro) Color(0xFFFFB300) else Color(0xFF4FA3FF),
        outline = Color(0xFF757575), outlineVariant = Color(0xFFDADADA),
        // Studio Pro's brown-amber primary and a brick red look the same with deuteranopia, so Pro uses a crimson error.
        error = if (pro) Color(0xFFB0005A) else Color(0xFFB3261E), onError = Color.White, errorContainer = Color(0xFFF9DEDC), onErrorContainer = Color(0xFF410E0B),
        scrim = Color.Black,
    )
}

@Composable
fun S25Theme(style: UiStyle, mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.DARK -> true; ThemeMode.LIGHT -> false }
    val t = studioTokens(style)
    val scheme = studioColorScheme(style, dark)
    val typography = Typography(
        titleLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 22.sp, lineHeight = 28.sp),
        titleMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 17.sp, lineHeight = 23.sp),
        titleSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
        bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 22.sp),
        bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 21.sp),
        bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
        labelLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 15.sp),
        labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 13.sp, fontFamily = t.readoutFont, fontFeatureSettings = "tnum"),
        labelSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, fontFamily = t.readoutFont, fontFeatureSettings = "tnum"),
    )
    val shapes = Shapes(
        small = RoundedCornerShape(t.cornerSmall), medium = RoundedCornerShape(t.cornerSmall), large = RoundedCornerShape(t.cornerLarge),
        extraLarge = RoundedCornerShape(t.cornerLarge),
    )
    CompositionLocalProvider(LocalStudio provides t) {
        MaterialTheme(colorScheme = scheme, typography = typography, shapes = shapes, content = content)
    }
}

/**
 * Top app bar height that grows with the user's font size. Material's fixed 64 dp clips the title
 * at the largest system font sizes (found by ScreenQualityTest at 200% on a small phone).
 */
@Composable
fun scaledAppBarHeight(): Dp {
    val titleDp = with(androidx.compose.ui.platform.LocalDensity.current) { MaterialTheme.typography.titleLarge.fontSize.toDp() }
    return maxOf(64.dp, titleDp * 1.35f + 36.dp)
}

/**
 * Status and navigation bar icons that contrast with what is behind them. Android picks them from
 * the phone's own dark mode, which is wrong when the app's theme differs from the phone's, and on
 * the camera, which is always black.
 */
@Composable
fun SystemBarIcons(onDark: Boolean) {
    val view = androidx.compose.ui.platform.LocalView.current
    val window = (view.context as? android.app.Activity)?.window ?: return
    androidx.compose.runtime.SideEffect {
        androidx.core.view.WindowCompat.getInsetsController(window, view).run {
            isAppearanceLightStatusBars = !onDark
            isAppearanceLightNavigationBars = !onDark
        }
        // The app draws its own plain background there, so Android's grey veil isn't needed.
        window.isNavigationBarContrastEnforced = false
    }
}
