package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.data.preferences.StudioBackdropStyle

private val AuroraDarkScheme = darkColorScheme(
    primary = CyanElectric,
    onPrimary = Color(0xFF00242B),
    primaryContainer = CyanMuted,
    onPrimaryContainer = Color(0xFFB3F7FF),
    secondary = VioletHyper,
    onSecondary = Color.White,
    secondaryContainer = VioletSoft,
    onSecondaryContainer = Color(0xFFE9DDFF),
    tertiary = EmeraldTurbo,
    onTertiary = Color(0xFF00261A),
    tertiaryContainer = EmeraldSoft,
    onTertiaryContainer = Color(0xFFA7F3D0),
    background = DarkBackground,
    onBackground = DarkOnSurface,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceElevated,
    onSurfaceVariant = DarkOnSurfaceMuted,
    surfaceContainerLow = DarkSurface,
    surfaceContainer = DarkSurfaceElevated,
    surfaceContainerHigh = DarkSurfaceHigh,
    outline = DarkOutline,
    error = CrimsonError,
    onError = Color.White
)

private val EmeraldDarkScheme = AuroraDarkScheme.copy(
    primary = EmeraldTurbo,
    onPrimary = Color(0xFF00261A),
    primaryContainer = EmeraldSoft,
    onPrimaryContainer = Color(0xFFA7F3D0),
    secondary = CyanElectric,
    onSecondary = Color(0xFF00242B),
    tertiary = AmberSpark
)

private val RoyalVioletDarkScheme = AuroraDarkScheme.copy(
    primary = Color(0xFFA78BFA),
    onPrimary = Color(0xFF1E1044),
    primaryContainer = VioletSoft,
    onPrimaryContainer = Color(0xFFEDE9FE),
    secondary = CyanElectric,
    onSecondary = Color(0xFF00242B),
    tertiary = EmeraldTurbo
)

private val MediaFlowLightColorScheme = lightColorScheme(
    primary = LightPrimary,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCFF6FE),
    onPrimaryContainer = Color(0xFF003640),
    secondary = LightSecondary,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEDE9FE),
    onSecondaryContainer = Color(0xFF3B0764),
    tertiary = LightTertiary,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFD1FAE5),
    onTertiaryContainer = Color(0xFF064E3B),
    background = LightBackground,
    onBackground = LightOnSurface,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceElevated,
    onSurfaceVariant = LightOnSurfaceMuted,
    surfaceContainerLow = LightSurface,
    surfaceContainer = LightSurfaceElevated,
    surfaceContainerHigh = LightSurfaceHigh,
    outline = LightOutline,
    error = CrimsonError,
    onError = Color.White
)

private val MediaFlowShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun MediaFlowTheme(
    darkTheme: Boolean = true,
    backdropStyle: StudioBackdropStyle = StudioBackdropStyle.AURORA_MIDNIGHT,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) {
        when (backdropStyle) {
            StudioBackdropStyle.AURORA_MIDNIGHT -> AuroraDarkScheme
            StudioBackdropStyle.CYBER_EMERALD -> EmeraldDarkScheme
            StudioBackdropStyle.ROYAL_VIOLET -> RoyalVioletDarkScheme
        }
    } else {
        MediaFlowLightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = MediaFlowTypography,
        shapes = MediaFlowShapes,
        content = content
    )
}
