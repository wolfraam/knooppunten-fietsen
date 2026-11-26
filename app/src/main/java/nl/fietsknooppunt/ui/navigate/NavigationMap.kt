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
import nl.fietsknooppunt.navigation.Fix
import nl.fietsknooppunt.navigation.Rejoin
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
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log2
import kotlin.math.sin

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
    /** Zelf gezoomd terwijl je naast de route zit: dan alleen nog uitzoomen als het terugkeerpunt buiten beeld valt. */
    val zoomedOffRoute = remember { booleanArrayOf(false) }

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
                override fun onScaleBegin(detector: StandardScaleGestureDetector) {
                    scaling[0] = true
                    zoomedOffRoute[0] = true
                    zoomInOnFollow[0] = false
                }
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

    LaunchedEffect(map, ui.position, ui.heading, follow, headingUp, ui.rejoin) {
        if (!follow) {
            // De gebruiker kijkt rond; bij weer volgen (knop "Volg mijn positie") opnieuw inzoomen.
            zoomInOnFollow[0] = true
            return@LaunchedEffect
        }
        val m = map ?: return@LaunchedEffect
        val pos = ui.position ?: return@LaunchedEffect
        if (mapView.height == 0 || scaling[0]) return@LaunchedEffect
        val current = m.cameraPosition
        val bearing = targetBearing(headingUp, ui.heading, m)
        val rejoin = ui.rejoin
        val zoom = if (rejoin != null) {
            // Naast de route: zo ver uitzoomen dat het terugkeerpunt in beeld is; terug op de route weer inzoomen.
            val density = context.resources.displayMetrics.density
            val fit = fitZoom(pos, rejoin, bearing, mapView.width / density, mapView.height / density)
            zoomInOnFollow[0] = true
            if (zoomedOffRoute[0]) minOf(current.zoom, fit) else fit
        } else {
            zoomedOffRoute[0] = false
            val z = if (zoomInOnFollow[0]) maxOf(current.zoom, FOLLOW_ZOOM) else current.zoom
            // Pas klaar als de kaart echt ingezoomd is: een afgebroken animatie (kaart nog aan het
            // laden, routeoverzicht) zou hem anders op landniveau laten staan.
            if (current.zoom >= FOLLOW_ZOOM - 0.5) zoomInOnFollow[0] = false
            z
        }
        // Eigen positie op ~70% van de hoogte: meer zicht op wat komt.
        val top = mapView.height * 0.4
        val camera = CameraPosition.Builder(current)
            .target(LatLng(pos.lat, pos.lon))
            .zoom(zoom)
            .bearing(bearing)
            .padding(0.0, top, 0.0, 0.0)
            .build()
        m.animateCamera(CameraUpdateFactory.newCameraPosition(camera), ANIMATION_MS)
    }

    LaunchedEffect(layers, ui.along, ui.position, ui.heading, ui.info?.next, ui.rejoin) {
        layers?.update(ui.along, ui.position, ui.heading, ui.info?.next, ui.rejoin)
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

/**
 * Zoomniveau waarop [rejoin] nog in beeld is met de eigen positie op 70% van de hoogte van een
 * kaart van [widthDp] × [heightDp], gedraaid naar [bearing]. Hooguit [FOLLOW_ZOOM], minstens [MIN_FIT_ZOOM].
 */
private fun fitZoom(pos: Fix, rejoin: Rejoin, bearing: Double, widthDp: Float, heightDp: Float): Double {
    if (widthDp <= 0f || heightDp <= 0f || rejoin.distance <= 0.0) return FOLLOW_ZOOM
    // Richting op het scherm: 0 = omhoog, met de klok mee.
    val angle = Math.toRadians(RouteTrack.bearing(pos.lat, pos.lon, rejoin.lat, rejoin.lon) - bearing)
    val dx = sin(angle)
    val dy = -cos(angle)
    // Ruimte (dp) vanaf de eigen positie tot de rand in die richting, met marge.
    val x = widthDp / 2.0
    val y = heightDp * 0.7
    val toX = if (abs(dx) < 1e-6) Double.POSITIVE_INFINITY else (if (dx > 0) widthDp - x else x) / abs(dx)
    val toY = if (abs(dy) < 1e-6) Double.POSITIVE_INFINITY else (if (dy > 0) heightDp - y else y) / abs(dy)
    val room = (minOf(toX, toY) - FIT_MARGIN_DP).coerceAtLeast(FIT_MARGIN_DP)
    // MapLibre: meters per dp op zoom z = omtrek·cos(lat) / (512·2^z).
    val metersPerDp = rejoin.distance / room
    val zoom = log2(EARTH_CIRCUMFERENCE * cos(Math.toRadians(pos.lat)) / (512.0 * metersPerDp))
    return zoom.coerceIn(MIN_FIT_ZOOM, FOLLOW_ZOOM)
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
/** Verder dan dit zoomt de kaart niet vanzelf uit om het terugkeerpunt te tonen. */
private const val MIN_FIT_ZOOM = 12.0
private const val FIT_MARGIN_DP = 40.0
private const val EARTH_CIRCUMFERENCE = 40_075_016.686
