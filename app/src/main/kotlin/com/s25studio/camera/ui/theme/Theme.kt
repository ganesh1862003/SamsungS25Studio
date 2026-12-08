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
 * S25 Studio design system. Original styling (no Samsung assets): two interface styles share the
 * same components but differ in density, shape and accent.
 *  - Galaxy Native: rounded, airy, large touch targets, soft accent.
 *  - Studio Pro: denser, squarer, high-contrast amber accent with monospaced readouts.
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
        Color(0x99000000), 28.dp, 14.dp, 56.dp, FontFamily.Default, 12.dp)
}

/**
 * Camera overlay tokens. The scrims are dark enough that white text on them keeps at least 4.5:1
 * contrast (WCAG AA) even when the live preview behind is pure white (checked in ThemeContrastTest).
 */
internal fun studioTokens(style: UiStyle) = when (style) {
    UiStyle.GALAXY_NATIVE -> StudioTokens(style, Color(0xFF4FA3FF), Color(0xFF00182F), Color(0xFFFFB020), Color(0xFF3DDC84),
        Color(0xA6000000), 28.dp, 16.dp, 56.dp, FontFamily.Default, 12.dp)
    UiStyle.STUDIO_PRO -> StudioTokens(style, Color(0xFFFFB300), Color(0xFF1F1400), Color(0xFFFF5A36), Color(0xFF7CFF6B),
        Color(0xB3000000), 10.dp, 6.dp, 48.dp, FontFamily.Monospace, 8.dp)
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
        secondary = Color(0xFF9DB4CC), onSecondary = Color(0xFF0B1A29),
        secondaryContainer = Color(0xFF2A3440), onSecondaryContainer = Color(0xFFDCE6F1),
        tertiary = Color(0xFF7FD3C4), onTertiary = Color(0xFF00201B),
        tertiaryContainer = Color(0xFF1F3B36), onTertiaryContainer = Color(0xFFC9F1E9),
        background = Color(0xFF0B0D10), onBackground = Color(0xFFE8EEF5),
        surface = Color(0xFF14171C), onSurface = Color(0xFFE8EEF5),
        surfaceVariant = Color(0xFF1E232A), onSurfaceVariant = Color(0xFFB8C2CE),
        surfaceTint = t.accent,
        surfaceDim = Color(0xFF0B0D10), surfaceBright = Color(0xFF2A3038),
        surfaceContainerLowest = Color(0xFF080A0C), surfaceContainerLow = Color(0xFF111418), surfaceContainer = Color(0xFF171B20),
        surfaceContainerHigh = Color(0xFF1E232A), surfaceContainerHighest = Color(0xFF262C34),
        inverseSurface = Color(0xFFE8EEF5), inverseOnSurface = Color(0xFF14171C), inversePrimary = if (pro) Color(0xFF8A5A00) else Color(0xFF0B63CE),
        outline = Color(0xFF6B7682), outlineVariant = Color(0xFF3A434E),
        error = Color(0xFFFF5A5A), onError = Color(0xFF2D0000), errorContainer = Color(0xFF5A1010), onErrorContainer = Color(0xFFFFDAD6),
        scrim = Color.Black,
    ) else lightColorScheme(
        primary = if (pro) Color(0xFF8A5A00) else Color(0xFF0B63CE), onPrimary = Color.White,
        primaryContainer = if (pro) Color(0xFFFFDDA6) else Color(0xFFD4E6FF), onPrimaryContainer = if (pro) Color(0xFF281800) else Color(0xFF001C3A),
        secondary = Color(0xFF4C5F73), onSecondary = Color.White,
        secondaryContainer = Color(0xFFDCE6F1), onSecondaryContainer = Color(0xFF0B1A29),
        tertiary = Color(0xFF006B5E), onTertiary = Color.White,
        tertiaryContainer = Color(0xFFC9F1E9), onTertiaryContainer = Color(0xFF00201B),
        background = Color(0xFFF6F8FA), onBackground = Color(0xFF111418),
        surface = Color.White, onSurface = Color(0xFF111418),
        surfaceVariant = Color(0xFFE9EDF2), onSurfaceVariant = Color(0xFF46505C),
        surfaceTint = if (pro) Color(0xFF8A5A00) else Color(0xFF0B63CE),
        surfaceDim = Color(0xFFDCE1E7), surfaceBright = Color.White,
        surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF6F8FA), surfaceContainer = Color(0xFFF0F3F6),
        surfaceContainerHigh = Color(0xFFEAEEF2), surfaceContainerHighest = Color(0xFFE3E8ED),
        inverseSurface = Color(0xFF2A3038), inverseOnSurface = Color(0xFFEEF2F6), inversePrimary = if (pro) Color(0xFFFFB300) else Color(0xFF4FA3FF),
        outline = Color(0xFF737D88), outlineVariant = Color(0xFFC2CAD3),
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
        titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 22.sp),
        titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 17.sp),
        bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 21.sp),
        bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
        labelLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 15.sp),
        labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 13.sp, fontFamily = t.readoutFont),
        labelSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 11.sp, fontFamily = t.readoutFont),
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
