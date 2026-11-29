package io.github.wolfraam.knooppunten.ui.navigate

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.doOnLayout
import kotlinx.coroutines.delay
import io.github.wolfraam.knooppunten.data.Knooppunt
import io.github.wolfraam.knooppunten.data.KnooppuntNetwork
import io.github.wolfraam.knooppunten.navigation.Fix
import io.github.wolfraam.knooppunten.navigation.NavigateUiState
import io.github.wolfraam.knooppunten.navigation.Rejoin
import io.github.wolfraam.knooppunten.navigation.RouteTrack
import io.github.wolfraam.knooppunten.ui.map.MapAttribution
import io.github.wolfraam.knooppunten.ui.map.NL_CENTER
import io.github.wolfraam.knooppunten.ui.map.PDOK_STYLE_URI
import io.github.wolfraam.knooppunten.ui.map.rememberPdokMapView
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.gestures.MoveGestureDetector
import org.maplibre.android.gestures.RotateGestureDetector
import org.maplibre.android.gestures.StandardScaleGestureDetector
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log2
import kotlin.math.sin

/** Hoe de navigatiekaart gedraaid staat. */
enum class MapRotation {
    /** Rijrichting boven: de kaart draait mee. */
    HEADING_UP,
    NORTH_UP,
    /** Met twee vingers zelf gedraaid: de kaart blijft zo staan. */
    FREE,
}

/**
 * Kaart tijdens het navigeren: vectorkaart van PDOK via MapLibre, zodat straatnamen rechtop
 * blijven als de kaart meedraait. Met [follow] blijft de eigen positie in beeld (iets onder het
 * midden, zodat je verder vooruit kijkt); [rotation] bepaalt hoe de kaart draait. Draaien met twee
 * vingers meldt [onUserRotate] (dan hoort [rotation] [MapRotation.FREE] te worden).
 * [onOrientation] meldt hoe de kaart gedraaid staat (graden, tegen de klok in), voor het kompas.
 * [contentPadding] is wat er boven en onder over de kaart ligt (zwevende kaart, paneel): de camera
 * houdt de eigen positie in het vrije deel ertussen.
 */
@Composable
fun NavigationMap(
    track: RouteTrack,
    /** Voor de knooppunten naast de route; dezelfde zoomregels als op het bewerkscherm (zie [NavigationLayers]). */
    network: KnooppuntNetwork,
    ui: NavigateUiState,
    rotation: MapRotation,
    follow: Boolean,
    onUserDrag: () -> Unit,
    onUserRotate: () -> Unit,
    onOrientation: (Float) -> Unit,
    /** Elk nieuw verzoek schuift de kaart naar dat knooppunt (zonder te volgen), om vooruit te kijken. */
    focus: NodeFocus? = null,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val topPx = with(density) { contentPadding.calculateTopPadding().roundToPx() }
    val bottomPx = with(density) { contentPadding.calculateBottomPadding().roundToPx() }
    // Pas als het paneel uitgeschoven is de camera verplaatsen, niet bij elk beeldje van de animatie.
    var insets by remember { mutableStateOf(MapInsets(topPx, bottomPx)) }
    LaunchedEffect(topPx, bottomPx) {
        delay(INSETS_SETTLE_MS)
        insets = MapInsets(topPx, bottomPx)
    }
    val currentOnUserDrag by rememberUpdatedState(onUserDrag)
    val currentOnUserRotate by rememberUpdatedState(onUserRotate)
    val currentOnOrientation by rememberUpdatedState(onOrientation)

    val mapView = rememberPdokMapView(MIN_ZOOM, MAX_ZOOM, CameraPosition.Builder().target(NL_CENTER).zoom(7.0).build())
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var layers by remember { mutableStateOf<NavigationLayers?>(null) }
    /** Tijdens knijpen of draaien niet aan de camera trekken. */
    val scaling = remember { booleanArrayOf(false) }
    val rotating = remember { booleanArrayOf(false) }
    /** Bij de eerste positie en bij opnieuw volgen inzoomen als de kaart ver uitgezoomd staat. */
    val zoomInOnFollow = remember { booleanArrayOf(true) }
    /** Zelf gezoomd terwijl je naast de route zit: dan alleen nog uitzoomen als het terugkeerpunt buiten beeld valt. */
    val zoomedOffRoute = remember { booleanArrayOf(false) }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { m ->
            m.uiSettings.apply {
                // Draaien met twee vingers mag; kantelen is niet nodig.
                isRotateGesturesEnabled = true
                isTiltGesturesEnabled = false
            }
            m.addOnRotateListener(object : MapLibreMap.OnRotateListener {
                override fun onRotateBegin(detector: RotateGestureDetector) {
                    rotating[0] = true
                    currentOnUserRotate()
                }
                override fun onRotate(detector: RotateGestureDetector) = Unit
                override fun onRotateEnd(detector: RotateGestureDetector) { rotating[0] = false }
            })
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
            // Netwerk rond het beeld bijladen. Bij het volgen staat de camera bijna nooit stil, dus ook
            // tijdens het bewegen (hooguit eens per WINDOW_CHECK_MS; meestal hoeft er dan niets).
            var windowCheckedAt = 0L
            val updateWindow = {
                windowCheckedAt = SystemClock.elapsedRealtime()
                layers?.updateWindow(m.projection.visibleRegion.latLngBounds, m.cameraPosition.zoom)
            }
            m.addOnCameraMoveListener {
                // Hele graden: het kompas hoeft niet bij elk beeldje opnieuw getekend te worden.
                currentOnOrientation(-Math.round(m.cameraPosition.bearing).toFloat())
                if (SystemClock.elapsedRealtime() - windowCheckedAt >= WINDOW_CHECK_MS) updateWindow()
            }
            m.addOnCameraIdleListener { updateWindow() }
            m.setStyle(Style.Builder().fromUri(PDOK_STYLE_URI)) { style ->
                val metrics = context.resources.displayMetrics
                layers = NavigationLayers(style, track, network, metrics.density, metrics.densityDpi)
                updateWindow()
            }
            map = m
        }
    }

    // Tot de eerste positie: de hele route in beeld.
    LaunchedEffect(map, track, insets) {
        val m = map ?: return@LaunchedEffect
        val points = track.knooppunten.map { LatLng(it.lat, it.lon) }
        val bounds = LatLngBounds.Builder().includes(points).build()
        mapView.doOnLayout {
            if (ui.position == null) {
                val pad = (48 * context.resources.displayMetrics.density).toInt()
                m.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, pad, insets.top + pad, pad, insets.bottom + pad))
            }
        }
    }

    // Kompas aangetikt terwijl je rondkijkt op de kaart: alleen draaien, niet verspringen.
    LaunchedEffect(map, rotation) {
        val m = map ?: return@LaunchedEffect
        if (follow || rotation == MapRotation.FREE) return@LaunchedEffect
        m.animateCamera(CameraUpdateFactory.bearingTo(targetBearing(rotation, ui.heading, m)), ANIMATION_MS)
    }

    LaunchedEffect(map, ui.position, ui.heading, follow, rotation, ui.rejoin, insets) {
        if (!follow) {
            // De gebruiker kijkt rond; bij weer volgen (knop "Volg mijn positie") opnieuw inzoomen.
            zoomInOnFollow[0] = true
            return@LaunchedEffect
        }
        val m = map ?: return@LaunchedEffect
        val pos = ui.position ?: return@LaunchedEffect
        if (mapView.height == 0 || scaling[0] || rotating[0]) return@LaunchedEffect
        val current = m.cameraPosition
        val bearing = targetBearing(rotation, ui.heading, m)
        val rejoin = ui.rejoin
        // Het vrije deel van de kaart tussen zwevende kaart en paneel (nooit minder dan een derde).
        val visible = (mapView.height - insets.top - insets.bottom).coerceAtLeast(mapView.height / 3)
        val zoom = if (rejoin != null) {
            // Naast de route: zo ver uitzoomen dat het terugkeerpunt in beeld is; terug op de route weer inzoomen.
            val dpScale = context.resources.displayMetrics.density
            val fit = fitZoom(pos, rejoin, bearing, mapView.width / dpScale, visible / dpScale)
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
        // Eigen positie op ~70% van het vrije deel: meer zicht op wat komt. MapLibre zet het doel
        // midden in wat de padding overlaat: (top + hoogte - onder) / 2.
        val top = insets.top + visible * 0.4
        val bottom = (mapView.height - insets.top - visible).toDouble()
        val camera = CameraPosition.Builder(current)
            .target(LatLng(pos.lat, pos.lon))
            .zoom(zoom)
            .bearing(bearing)
            .padding(0.0, top, 0.0, bottom)
            .build()
        m.animateCamera(CameraUpdateFactory.newCameraPosition(camera), ANIMATION_MS)
    }

    // Aangetikt knooppunt onderin: het midden van het vrije deel van de kaart, draaiing blijft.
    LaunchedEffect(map, focus) {
        val m = map ?: return@LaunchedEffect
        val k = focus?.knooppunt ?: return@LaunchedEffect
        val camera = CameraPosition.Builder(m.cameraPosition)
            .target(LatLng(k.lat, k.lon))
            .zoom(maxOf(m.cameraPosition.zoom, FOCUS_ZOOM))
            .padding(0.0, insets.top.toDouble(), 0.0, insets.bottom.toDouble())
            .build()
        m.animateCamera(CameraUpdateFactory.newCameraPosition(camera), ANIMATION_MS)
    }

    // Route aangepast tijdens het navigeren: het nieuwe traject tekenen.
    LaunchedEffect(layers, track) { layers?.setTrack(track) }

    // Richtingspijltjes alleen als je (nog) niet de goede kant op over de route rijdt.
    val showDirection = !ui.onRoute || ui.wrongWay
    LaunchedEffect(layers, track, ui.along, ui.position, ui.heading, ui.info?.next, ui.rejoin, showDirection) {
        layers?.update(ui.along, ui.position, ui.heading, ui.info?.next, ui.rejoin, showDirection)
    }

    Box(modifier) {
        AndroidView(factory = { mapView }, modifier = Modifier.matchParentSize())
        MapAttribution(
            Modifier.align(Alignment.BottomStart).padding(bottom = contentPadding.calculateBottomPadding()),
            clickable = false,
        )
    }
}

/** Verzoek om de kaart naar [knooppunt] te schuiven; [nonce] maakt herhaalde verzoeken uniek. */
data class NodeFocus(val knooppunt: Knooppunt, val nonce: Long = System.nanoTime())

/** Wat er boven en onder over de kaart ligt, in pixels. */
private data class MapInsets(val top: Int, val bottom: Int)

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

/** Rijrichting boven (als die bekend is), noord boven, of zoals de gebruiker de kaart zelf draaide. */
private fun targetBearing(rotation: MapRotation, heading: Float?, map: MapLibreMap): Double = when (rotation) {
    MapRotation.HEADING_UP -> heading?.toDouble() ?: map.cameraPosition.bearing
    MapRotation.NORTH_UP -> 0.0
    MapRotation.FREE -> map.cameraPosition.bearing
}

// MapLibre rekent met tegels van 512 px: zoom 15,5 hier is zoom 16,5 bij osmdroid.
private const val MIN_ZOOM = 6.0
private const val MAX_ZOOM = 18.5
private const val FOLLOW_ZOOM = 15.5
/** Minstens zo ver ingezoomd bij het tonen van een aangetikt knooppunt: de wegen eromheen zijn te zien. */
private const val FOCUS_ZOOM = 14.0
private const val ANIMATION_MS = 800
/** Tijdens het bewegen van de kaart hooguit zo vaak kijken of het netwerk rond het beeld bijgeladen moet worden. */
private const val WINDOW_CHECK_MS = 500L
/** Verder dan dit zoomt de kaart niet vanzelf uit om het terugkeerpunt te tonen. */
private const val MIN_FIT_ZOOM = 12.0
private const val FIT_MARGIN_DP = 40.0
/** Zo lang moet [NavigationMap]'s contentPadding stilstaan voordat de camera zich eraan aanpast. */
private const val INSETS_SETTLE_MS = 150L
private const val EARTH_CIRCUMFERENCE = 40_075_016.686
