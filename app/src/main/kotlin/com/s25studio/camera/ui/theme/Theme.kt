package com.s25studio.camera.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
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

private fun tokens(style: UiStyle) = when (style) {
    UiStyle.GALAXY_NATIVE -> StudioTokens(style, Color(0xFF4FA3FF), Color(0xFF00182F), Color(0xFFFFB020), Color(0xFF3DDC84),
        Color(0x8C000000), 28.dp, 16.dp, 56.dp, FontFamily.Default, 12.dp)
    UiStyle.STUDIO_PRO -> StudioTokens(style, Color(0xFFFFB300), Color(0xFF1F1400), Color(0xFFFF5A36), Color(0xFF7CFF6B),
        Color(0xB3000000), 10.dp, 6.dp, 48.dp, FontFamily.Monospace, 8.dp)
}

@Composable
fun S25Theme(style: UiStyle, mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.DARK -> true; ThemeMode.LIGHT -> false }
    val t = tokens(style)
    val scheme = if (dark) darkColorScheme(
        primary = t.accent, onPrimary = t.accentOn, secondary = Color(0xFF9DB4CC), background = Color(0xFF0B0D10),
        surface = Color(0xFF14171C), surfaceVariant = Color(0xFF1E232A), onSurface = Color(0xFFE8EEF5), onBackground = Color(0xFFE8EEF5),
        onSurfaceVariant = Color(0xFFB8C2CE), outline = Color(0xFF3A434E), error = Color(0xFFFF5A5A),
    ) else lightColorScheme(
        primary = if (style == UiStyle.STUDIO_PRO) Color(0xFF8A5A00) else Color(0xFF0B63CE), onPrimary = Color.White,
        background = Color(0xFFF6F8FA), surface = Color.White, surfaceVariant = Color(0xFFE9EDF2), onSurface = Color(0xFF111418),
        onSurfaceVariant = Color(0xFF46505C), outline = Color(0xFFC2CAD3),
    )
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
