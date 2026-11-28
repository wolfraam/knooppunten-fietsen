package nl.fietsknooppunt.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Green = Color(0xFF1E7348)
val Orange = Color(0xFFC2410C)
/** Het volgende knooppunt tijdens het navigeren: opvallend, maar zonder de lading van rood/oranje (= let op). */
val NextNode = Color(0xFF6D28D9)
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
)

@Composable
fun FietsknooppuntTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
