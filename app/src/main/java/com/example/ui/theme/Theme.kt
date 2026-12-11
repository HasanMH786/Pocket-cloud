package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

enum class ThemeMode {
    OLED_DARK,
    PURE_LIGHT,
    SYSTEM
}

data class PocketCloudExtras(
    val hairlineBorder: Color,
    val elevatedSurface: Color,
    val subtleSurface: Color,
    val isDark: Boolean
)

val LocalPocketCloudExtras = staticCompositionLocalOf {
    PocketCloudExtras(
        hairlineBorder = DarkBorderHairline,
        elevatedSurface = DarkSurfaceElevated,
        subtleSurface = DarkSurface,
        isDark = true
    )
}

private val OledDarkColorScheme = darkColorScheme(
    primary = AccentBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF0A2A4A),
    onPrimaryContainer = Color(0xFFD6EAFF),
    secondary = Color(0xFF8E8E93),
    onSecondary = Color.White,
    background = DarkBackground,
    onBackground = DarkTextPrimary,
    surface = DarkSurface,
    onSurface = DarkTextPrimary,
    surfaceVariant = DarkSurfaceElevated,
    onSurfaceVariant = DarkTextSecondary,
    outline = DarkBorderHairline,
    outlineVariant = DarkBorderHairline,
    error = StatusLockedRed,
    onError = Color.White
)

private val PureLightColorScheme = lightColorScheme(
    primary = AccentBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE5F1FF),
    onPrimaryContainer = Color(0xFF003B7A),
    secondary = LightTextSecondary,
    onSecondary = Color.White,
    background = LightBackground,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceElevated,
    onSurfaceVariant = LightTextSecondary,
    outline = LightBorderHairline,
    outlineVariant = LightBorderHairline,
    error = StatusLockedRed,
    onError = Color.White
)

val PocketCloudShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun PocketCloudTheme(
    themeMode: ThemeMode = ThemeMode.OLED_DARK,
    content: @Composable () -> Unit
) {
    val useDark = when (themeMode) {
        ThemeMode.OLED_DARK -> true
        ThemeMode.PURE_LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val colorScheme = if (useDark) OledDarkColorScheme else PureLightColorScheme
    val extras = if (useDark) {
        PocketCloudExtras(
            hairlineBorder = DarkBorderHairline,
            elevatedSurface = DarkSurfaceElevated,
            subtleSurface = DarkSurface,
            isDark = true
        )
    } else {
        PocketCloudExtras(
            hairlineBorder = LightBorderHairline,
            elevatedSurface = LightSurfaceElevated,
            subtleSurface = LightSurface,
            isDark = false
        )
    }

    CompositionLocalProvider(LocalPocketCloudExtras provides extras) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = PocketCloudTypography,
            shapes = PocketCloudShapes,
            content = content
        )
    }
}
