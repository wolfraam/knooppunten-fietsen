package io.github.wolfraam.knooppunten.ui.map

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.wolfraam.knooppunten.ui.about.Sources
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView

/**
 * Pastelversie van de PDOK-vectorstijl (BRT-Achtergrondkaart); zie tools/make_pastel_style.py.
 * Alle kaarten in de app gebruiken deze stijl, zodat ze er hetzelfde uitzien en één tegelcache delen.
 */
const val PDOK_STYLE_ASSET = "pdok-pastel.json"
const val PDOK_STYLE_URI = "asset://$PDOK_STYLE_ASSET"

const val MAP_ATTRIBUTION = "© Kadaster · Knooppunten © OpenStreetMap-bijdragers"

/** Lettertype dat de PDOK-glyphserver levert. */
const val PDOK_BOLD_FONT = "Liberation Sans Bold"

/** Midden van Nederland: beginbeeld zolang er niets beters is. */
val NL_CENTER = LatLng(52.15, 5.3)

/**
 * Een MapLibre-kaart die de levenscyclus van het scherm volgt. Logo, kompas en bronvermelding
 * van MapLibre staan uit: die tekent de app zelf in Compose ([MapAttribution]).
 */
@Composable
fun rememberPdokMapView(minZoom: Double, maxZoom: Double, start: CameraPosition): MapView {
    val context = LocalContext.current
    val mapView = remember {
        val options = MapLibreMapOptions.createFromAttributes(context)
            .minZoomPreference(minZoom)
            .maxZoomPreference(maxZoom)
            .camera(start)
            .compassEnabled(false)
            .logoEnabled(false)
            .attributionEnabled(false)
        MapView(context, options).apply { onCreate(null) }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            val state = lifecycle.currentState
            if (state.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
            if (state.isAtLeast(Lifecycle.State.STARTED)) mapView.onStop()
            mapView.onDestroy()
        }
    }
    return mapView
}

/**
 * Bronvermelding linksonder op de kaart; tikken toont de bronnen met links naar hun licenties.
 * Met [clickable] uit is het alleen tekst, voor schermen waar er vaak per ongeluk op getikt wordt
 * (navigeren, route wijzigen); de bronnen staan dan nog bij Over.
 */
@Composable
fun MapAttribution(modifier: Modifier = Modifier, clickable: Boolean = true) {
    var open by rememberSaveable { mutableStateOf(false) }
    Text(
        MAP_ATTRIBUTION,
        style = MaterialTheme.typography.labelSmall,
        color = Color(0xFF444444),
        modifier = modifier
            .background(Color.White.copy(alpha = 0.7f))
            .then(if (clickable) Modifier.clickable(onClickLabel = "Bronnen tonen") { open = true } else Modifier)
            .padding(horizontal = 4.dp, vertical = 1.dp),
    )
    if (open) MapSourcesDialog(onDismiss = { open = false })
}

@Composable
private fun MapSourcesDialog(onDismiss: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    fun open(url: String) { runCatching { uriHandler.openUri(url) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Sluiten") } },
        title = { Text("Bronnen") },
        text = {
            Column {
                Text(
                    "Knooppunten en plaatsnamen © OpenStreetMap-bijdragers, beschikbaar onder de Open Database " +
                        "License (ODbL).",
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(onClick = { open(Sources.OSM_COPYRIGHT) }) { Text("Auteursrecht OpenStreetMap") }
                TextButton(onClick = { open(Sources.OSM_FIX) }) { Text("Fout gezien? Verbeter de kaart") }
                Text(
                    "Achtergrondkaart: BRT-Achtergrondkaart © Kadaster, via PDOK, onder CC BY 4.0; kleuren aangepast.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 8.dp),
                )
                TextButton(onClick = { open(Sources.CC_BY) }) { Text("Licentie CC BY 4.0") }
            }
        },
    )
}
