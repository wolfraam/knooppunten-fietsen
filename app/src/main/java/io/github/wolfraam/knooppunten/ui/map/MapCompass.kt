package io.github.wolfraam.knooppunten.ui.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * Kompasknop: de naald wijst naar het noorden zoals de kaart gedraaid staat. [orientation] is de
 * draaiing van de kaart in graden tegen de klok in (min de bearing van de camera).
 */
@Composable
fun MapCompass(orientation: Float, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    SmallFloatingActionButton(
        onClick = onClick,
        modifier = modifier.semantics { contentDescription = label; role = Role.Button },
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        val grey = MaterialTheme.colorScheme.outline
        Canvas(Modifier.size(24.dp).rotate(orientation)) {
            val w = size.width
            val h = size.height
            val north = Path().apply {
                moveTo(w / 2, 0f); lineTo(w * 0.72f, h / 2); lineTo(w * 0.28f, h / 2); close()
            }
            val south = Path().apply {
                moveTo(w / 2, h); lineTo(w * 0.72f, h / 2); lineTo(w * 0.28f, h / 2); close()
            }
            drawPath(north, Color(0xFFD93025))
            drawPath(south, grey)
            drawCircle(Color.White, radius = w * 0.07f, center = Offset(w / 2, h / 2))
        }
    }
}
