package io.github.wolfraam.knooppunten.ui.map

import android.app.Activity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/**
 * Donkere statusbalk-iconen boven de (altijd lichte) kaart, ook in de donkere modus; daarna, of
 * zodra [enabled] false wordt, weer zoals het was.
 */
@Composable
internal fun DarkStatusBarIcons(enabled: Boolean = true) {
    val view = LocalView.current
    DisposableEffect(view, enabled) {
        val window = (view.context as? Activity)?.window
        if (!enabled || window == null) return@DisposableEffect onDispose { }
        val controller = WindowCompat.getInsetsController(window, view)
        val before = controller.isAppearanceLightStatusBars
        controller.isAppearanceLightStatusBars = true
        onDispose { controller.isAppearanceLightStatusBars = before }
    }
}
