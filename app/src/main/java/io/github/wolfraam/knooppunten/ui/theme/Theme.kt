package io.github.wolfraam.knooppunten.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Green = Color(0xFF1E7348)
val Orange = Color(0xFFC2410C)
val OrangeContainer = Color(0xFFFFF6EF)
val OnOrangeContainer = Color(0xFF9A3412)
val TimelineLine = Color(0xFF9DBFA9)

private val Light = lightColorScheme(
    primary = Green,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCEFE2),
    onPrimaryContainer = Color(0xFF0E3B23),
    background = Color(0xFFF5F7F4),
    surface = Color(0xFFF5F7F4),
    surfaceContainer = Color(0xFFEDF1EE),
    onSurface = Color(0xFF17211B),
    onSurfaceVariant = Color(0xFF56635B),
    outline = Color(0xFF8A968F),
    error = Color(0xFFB3261E),
    // De rollen hieronder gebruiken de Material-onderdelen zelf (gekozen filterchips, dialogen, snackbar,
    // schakelaars, scheidingslijnen). Niet ingevuld vallen ze terug op het paarse standaardpalet van Material.
    secondary = Color(0xFF4E6355),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD3E8D9),
    onSecondaryContainer = Color(0xFF10301E),
    tertiary = Color(0xFF3D6373),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFC1E8FB),
    onTertiaryContainer = Color(0xFF001F29),
    surfaceVariant = Color(0xFFDDE5DF),
    surfaceTint = Green,
    surfaceBright = Color(0xFFF9FBF8),
    surfaceDim = Color(0xFFD6DCD7),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF0F3F0),
    surfaceContainerHigh = Color(0xFFE7ECE8),
    surfaceContainerHighest = Color(0xFFE1E7E2),
    outlineVariant = Color(0xFFC3CCC6),
    inverseSurface = Color(0xFF2C322E),
    inverseOnSurface = Color(0xFFEEF2EE),
    inversePrimary = Color(0xFF8FD4AA),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8FD4AA),
    onPrimary = Color(0xFF003920),
    primaryContainer = Color(0xFF1E5A3B),
    onPrimaryContainer = Color(0xFFDCEFE2),
    background = Color(0xFF101512),
    surface = Color(0xFF101512),
    onSurface = Color(0xFFE0E4E1),
    onSurfaceVariant = Color(0xFFBFC9C2),
    // Zie hierboven: anders paars.
    secondary = Color(0xFFB5CCBC),
    onSecondary = Color(0xFF213529),
    secondaryContainer = Color(0xFF374B3E),
    onSecondaryContainer = Color(0xFFD1E8D8),
    tertiary = Color(0xFFA5CCDE),
    onTertiary = Color(0xFF063543),
    tertiaryContainer = Color(0xFF244C5A),
    onTertiaryContainer = Color(0xFFC1E8FB),
    surfaceVariant = Color(0xFF404943),
    surfaceTint = Color(0xFF8FD4AA),
    surfaceBright = Color(0xFF353A37),
    surfaceDim = Color(0xFF101512),
    surfaceContainerLowest = Color(0xFF0B0F0D),
    surfaceContainerLow = Color(0xFF181D1A),
    surfaceContainer = Color(0xFF1C211E),
    surfaceContainerHigh = Color(0xFF262B28),
    surfaceContainerHighest = Color(0xFF313633),
    outline = Color(0xFF8A938C),
    outlineVariant = Color(0xFF404943),
    inverseSurface = Color(0xFFE0E4E1),
    inverseOnSurface = Color(0xFF2C322E),
    inversePrimary = Green,
)

@Composable
fun KnooppuntenTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
