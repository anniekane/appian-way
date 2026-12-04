package com.annie.appianway.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.annie.appianway.platform.SystemAppearance

//Gruvbox inspired dark and light themes

private val LightColors: ColorScheme = lightColorScheme(
    primary = Color(0xFF386B4C),
    onPrimary = Color(0xFFFBF1C7),
    primaryContainer = Color(0xFFBAD49A),
    onPrimaryContainer = Color(0xFF1F3A2B),
    secondary = Color(0xFF427B58),
    onSecondary = Color(0xFFFBF1C7),
    secondaryContainer = Color(0xFFCFD8AB),
    onSecondaryContainer = Color(0xFF2A3F31),
    tertiary = Color(0xFF076678),
    onTertiary = Color(0xFFFBF1C7),
    tertiaryContainer = Color(0xFFC2D6CC),
    onTertiaryContainer = Color(0xFF06343D),
    error = Color(0xFF9D0006),
    onError = Color(0xFFFBF1C7),
    errorContainer = Color(0xFFF3C5B0),
    onErrorContainer = Color(0xFF5A0004),
    background = Color(0xFFFBF1C7),
    onBackground = Color(0xFF3C3836),
    surface = Color(0xFFFBF1C7),
    onSurface = Color(0xFF3C3836),
    surfaceVariant = Color(0xFFEBDBB2),
    onSurfaceVariant = Color(0xFF504945),
    outline = Color(0xFF7C6F64),
    outlineVariant = Color(0xFFD5C4A1),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFF32302F),
    inverseOnSurface = Color(0xFFEBDBB2),
    inversePrimary = Color(0xFF8EC07C),
    surfaceDim = Color(0xFFE0D0AA),
    surfaceBright = Color(0xFFF9F5D7),
    surfaceContainerLowest = Color(0xFFF9F5D7),
    surfaceContainerLow = Color(0xFFF7EBC2),
    surfaceContainer = Color(0xFFF2E5BC),
    surfaceContainerHigh = Color(0xFFEFE0B7),
    surfaceContainerHighest = Color(0xFFEBDBB2),
)

private val DarkColors: ColorScheme = darkColorScheme(
    primary = Color(0xFF8EC07C),
    onPrimary = Color(0xFF1D2021),
    primaryContainer = Color(0xFF3A523D),
    onPrimaryContainer = Color(0xFFE6EECB),
    secondary = Color(0xFF689D6A),
    onSecondary = Color(0xFF1D2021),
    secondaryContainer = Color(0xFF354838),
    onSecondaryContainer = Color(0xFFE6EECB),
    tertiary = Color(0xFF83A598),
    onTertiary = Color(0xFF1D2021),
    tertiaryContainer = Color(0xFF29464B),
    onTertiaryContainer = Color(0xFFD6E8E1),
    error = Color(0xFFFB6A55),
    onError = Color(0xFF1D2021),
    errorContainer = Color(0xFF722623),
    onErrorContainer = Color(0xFFF9D8C8),
    background = Color(0xFF1D2021),
    onBackground = Color(0xFFFBF1C7),
    surface = Color(0xFF1D2021),
    onSurface = Color(0xFFFBF1C7),
    surfaceVariant = Color(0xFF504945),
    onSurfaceVariant = Color(0xFFEBDBB2),
    outline = Color(0xFFA89984),
    outlineVariant = Color(0xFF504945),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFFFBF1C7),
    inverseOnSurface = Color(0xFF282828),
    inversePrimary = Color(0xFF386B4C),
    surfaceDim = Color(0xFF1D2021),
    surfaceBright = Color(0xFF46413E),
    surfaceContainerLowest = Color(0xFF161819),
    surfaceContainerLow = Color(0xFF242525),
    surfaceContainer = Color(0xFF282828),
    surfaceContainerHigh = Color(0xFF32302F),
    surfaceContainerHighest = Color(0xFF3C3836),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

enum class ThemeMode(val label: String, val description: String, val storedName: String) {
    System("Default", "Same as this device", "system"),
    Light("Light", "Always light", "light"),
    Dark("Dark", "Always dark", "dark");

    companion object {
        fun fromStored(name: String?): ThemeMode = entries.firstOrNull { it.storedName == name } ?: System
    }
}

@Composable
fun AppTheme(mode: ThemeMode = ThemeMode.System, content: @Composable () -> Unit) {
    val darkTheme = when (mode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    SystemAppearance(mode, darkTheme)
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        shapes = AppShapes,
        content = content,
    )
}
