package nl.fietsknooppunt.ui.navigate

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.doOnLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import nl.fietsknooppunt.navigation.RouteTrack
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.gestures.MoveGestureDetector
import org.maplibre.android.gestures.StandardScaleGestureDetector
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style

/**
 * Kaart tijdens het navigeren: vectorkaart van PDOK via MapLibre, zodat straatnamen rechtop
 * blijven als de kaart meedraait. Met [follow] blijft de eigen positie in beeld (iets onder het
 * midden, zodat je verder vooruit kijkt); met [headingUp] draait de kaart mee met de rijrichting.
 * [onOrientation] meldt hoe de kaart gedraaid staat (graden, tegen de klok in), voor het kompas.
 */
@Composable
fun NavigationMap(
    track: RouteTrack,
    ui: NavigateUiState,
    headingUp: Boolean,
    follow: Boolean,
    onUserDrag: () -> Unit,
    onOrientation: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val currentOnUserDrag by rememberUpdatedState(onUserDrag)
    val currentOnOrientation by rememberUpdatedState(onOrientation)

    val mapView = remember {
        val options = MapLibreMapOptions.createFromAttributes(context)
            .minZoomPreference(MIN_ZOOM)
            .maxZoomPreference(MAX_ZOOM)
            .camera(CameraPosition.Builder().target(LatLng(52.15, 5.3)).zoom(7.0).build())
            // Eigen kompas en bronvermelding in Compose.
            .compassEnabled(false)
            .logoEnabled(false)
            .attributionEnabled(false)
        MapView(context, options).apply { onCreate(null) }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var layers by remember { mutableStateOf<NavigationLayers?>(null) }
    /** Tijdens knijpen niet aan de camera trekken. */
    val scaling = remember { booleanArrayOf(false) }
    /** Bij de eerste positie en bij opnieuw volgen inzoomen als de kaart ver uitgezoomd staat. */
    val zoomInOnFollow = remember { booleanArrayOf(true) }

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

    LaunchedEffect(mapView) {
        mapView.getMapAsync { m ->
            m.uiSettings.apply {
                // Draaien doet de app zelf (rijrichting of noord boven); kantelen is niet nodig.
                isRotateGesturesEnabled = false
                isTiltGesturesEnabled = false
            }
            m.addOnMoveListener(object : MapLibreMap.OnMoveListener {
                override fun onMoveBegin(detector: MoveGestureDetector) = Unit
                override fun onMove(detector: MoveGestureDetector) {
                    // Slepen met één vinger stopt het volgen; knijpen om te zoomen niet.
                    if (detector.pointersCount == 1 && !scaling[0]) currentOnUserDrag()
                }
                override fun onMoveEnd(detector: MoveGestureDetector) = Unit
            })
            m.addOnScaleListener(object : MapLibreMap.OnScaleListener {
                override fun onScaleBegin(detector: StandardScaleGestureDetector) { scaling[0] = true }
                override fun onScale(detector: StandardScaleGestureDetector) = Unit
                override fun onScaleEnd(detector: StandardScaleGestureDetector) { scaling[0] = false }
            })
            // Hele graden: het kompas hoeft niet bij elk beeldje opnieuw getekend te worden.
            m.addOnCameraMoveListener { currentOnOrientation(-Math.round(m.cameraPosition.bearing).toFloat()) }
            m.setStyle(Style.Builder().fromUri(STYLE_URI)) { style ->
                val metrics = context.resources.displayMetrics
                layers = NavigationLayers(style, track, metrics.density, metrics.densityDpi)
            }
            map = m
        }
    }

    // Tot de eerste positie: de hele route in beeld.
    LaunchedEffect(map, track) {
        val m = map ?: return@LaunchedEffect
        val points = track.knooppunten.map { LatLng(it.lat, it.lon) }
        val bounds = LatLngBounds.Builder().includes(points).build()
        mapView.doOnLayout {
            if (ui.position == null) {
                val pad = (48 * context.resources.displayMetrics.density).toInt()
                m.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, pad))
            }
        }
    }

    // Kompas aangetikt terwijl je rondkijkt op de kaart: alleen draaien, niet verspringen.
    LaunchedEffect(map, headingUp) {
        val m = map ?: return@LaunchedEffect
        if (follow) return@LaunchedEffect
        m.animateCamera(CameraUpdateFactory.bearingTo(targetBearing(headingUp, ui.heading, m)), ANIMATION_MS)
    }

    LaunchedEffect(map, ui.position, ui.heading, follow, headingUp) {
        if (!follow) {
            // De gebruiker kijkt rond; bij weer volgen (knop "Volg mijn positie") opnieuw inzoomen.
            zoomInOnFollow[0] = true
            return@LaunchedEffect
        }
        val m = map ?: return@LaunchedEffect
        val pos = ui.position ?: return@LaunchedEffect
        if (mapView.height == 0 || scaling[0]) return@LaunchedEffect
        val current = m.cameraPosition
        val zoom = if (zoomInOnFollow[0]) maxOf(current.zoom, FOLLOW_ZOOM) else current.zoom
        zoomInOnFollow[0] = false
        // Eigen positie op ~70% van de hoogte: meer zicht op wat komt.
        val top = mapView.height * 0.4
        val camera = CameraPosition.Builder(current)
            .target(LatLng(pos.lat, pos.lon))
            .zoom(zoom)
            .bearing(targetBearing(headingUp, ui.heading, m))
            .padding(0.0, top, 0.0, 0.0)
            .build()
        m.animateCamera(CameraUpdateFactory.newCameraPosition(camera), ANIMATION_MS)
    }

    LaunchedEffect(layers, ui.along, ui.position, ui.heading, ui.info?.next) {
        layers?.update(ui.along, ui.position, ui.heading, ui.info?.next)
    }

    Box(modifier) {
        AndroidView(factory = { mapView }, modifier = Modifier.matchParentSize())
        Text(
            ATTRIBUTION,
            style = MaterialTheme.typography.labelSmall,
            color = Color(0xFF444444),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .background(Color.White.copy(alpha = 0.7f))
                .padding(horizontal = 4.dp, vertical = 1.dp),
        )
    }
}

/** Rijrichting boven (als die bekend is), anders noord boven. */
private fun targetBearing(headingUp: Boolean, heading: Float?, map: MapLibreMap): Double =
    if (headingUp) heading?.toDouble() ?: map.cameraPosition.bearing else 0.0

/** Pastelversie van de PDOK-vectorstijl; zie tools/make_pastel_style.py. */
private const val STYLE_URI = "asset://pdok-pastel.json"
private const val ATTRIBUTION = "© Kadaster · Knooppunten © OpenStreetMap-bijdragers"

// MapLibre rekent met tegels van 512 px: zoom 15,5 hier is zoom 16,5 bij osmdroid.
private const val MIN_ZOOM = 6.0
private const val MAX_ZOOM = 18.5
private const val FOLLOW_ZOOM = 15.5
private const val ANIMATION_MS = 800
