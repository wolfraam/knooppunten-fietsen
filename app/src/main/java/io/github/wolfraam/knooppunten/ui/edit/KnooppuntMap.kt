package io.github.wolfraam.knooppunten.ui.edit

import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.location.LocationManagerCompat
import androidx.core.view.doOnLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.wolfraam.knooppunten.data.Knooppunt
import io.github.wolfraam.knooppunten.data.KnooppuntNetwork
import io.github.wolfraam.knooppunten.data.Place
import io.github.wolfraam.knooppunten.data.PlaceKind
import io.github.wolfraam.knooppunten.ui.map.MapAttribution
import io.github.wolfraam.knooppunten.data.MapArea
import io.github.wolfraam.knooppunten.ui.map.NL_CENTER
import io.github.wolfraam.knooppunten.ui.map.PDOK_STYLE_URI
import io.github.wolfraam.knooppunten.ui.map.rememberPdokMapView
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import kotlin.math.abs
import kotlin.math.min

/** Verzoek om de kaart op een knooppunt te centreren; [nonce] maakt herhaalde verzoeken uniek. */
data class FocusRequest(val knooppunten: List<Knooppunt>, val nonce: Long = System.nanoTime()) {
    constructor(knooppunt: Knooppunt) : this(listOf(knooppunt))
}

/** Speld op een gezochte plaats; een nieuw verzoek ([nonce]) laat de kaart er ook heen gaan. */
data class PinRequest(val place: Place, val nonce: Long = System.nanoTime())

/**
 * Kaart van het bewerkscherm: PDOK-vectorkaart via MapLibre (dezelfde stijl als bij het navigeren)
 * met het knooppuntennetwerk, de route en de invoegpositie erop; zie [EditMapLayers].
 */
@Composable
fun KnooppuntMap(
    network: KnooppuntNetwork,
    state: EditState,
    onTap: (Knooppunt) -> Unit,
    onZoomChanged: (Double) -> Unit,
    /** Midden van de kaart na elke verschuiving of zoom (voor de volgorde van zoekresultaten). */
    onCenterChanged: (lat: Double, lon: Double, zoom: Double) -> Unit,
    focus: FocusRequest?,
    pin: PinRequest?,
    onPinTap: () -> Unit,
    locate: LocateRequest?,
    onLocateMessage: (String) -> Unit,
    /** Hoe de kaart gedraaid staat (graden, tegen de klok in; 0 = noord boven), voor het kompas. */
    onOrientation: (Float) -> Unit,
    /** Elke nieuwe waarde (> 0) draait de kaart terug naar noord boven. */
    northUpRequest: Int,
    /** Waar de kaart was bij het vorige gebruik; beginpunt voor een lege route zonder bekende eigen locatie. */
    lastArea: MapArea?,
    modifier: Modifier = Modifier,
    /** Tijdens het navigeren: het volgende knooppunt; de kaart begint bij wat er nog komt. */
    next: Long? = null,
) {
    val context = LocalContext.current
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnZoom by rememberUpdatedState(onZoomChanged)
    val currentOnCenter by rememberUpdatedState(onCenterChanged)
    val currentOnPinTap by rememberUpdatedState(onPinTap)
    val currentOnLocateMessage by rememberUpdatedState(onLocateMessage)
    val currentOnOrientation by rememberUpdatedState(onOrientation)
    val latestLocate by rememberUpdatedState(locate)

    // Een bestaande route komt hieronder in beeld. Een lege route begint waar je bent (als dat
    // bekend is), anders waar je de vorige keer keek, anders heel Nederland.
    // Begint de kaart op de eigen locatie (lege route), dan komt er straks ook een knooppunt in beeld.
    val (start, startsAtLocation) = remember {
        val empty = state.points.isEmpty()
        // Alleen als er knooppunten in de buurt zijn: buiten Nederland is de kaart leeg.
        val known = if (empty && hasLocationPermission(context)) {
            recentKnownLocation(context.getSystemService(LocationManager::class.java), START_LOCATION_MAX_AGE_MS)
                ?.takeIf { nearestKnooppunt(network, it.latitude, it.longitude) != null }
        } else {
            null
        }
        when {
            known != null -> CameraPosition.Builder().target(LatLng(known.latitude, known.longitude)).zoom(DETAIL_ZOOM).build() to true
            empty && lastArea != null -> CameraPosition.Builder().target(LatLng(lastArea.lat, lastArea.lon))
                .zoom(lastArea.zoom.coerceIn(EditMapLayers.MIN_ZOOM_NETWORK, MAX_ZOOM)).build() to false
            else -> CameraPosition.Builder().target(NL_CENTER).zoom(START_ZOOM).build() to false
        }
    }
    val mapView = rememberPdokMapView(MIN_ZOOM, MAX_ZOOM, start)
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var layers by remember { mutableStateOf<EditMapLayers?>(null) }
    val tracker = remember { LocationTracker(context) }
    /** De gebruiker heeft (ooit) toestemming gegeven: dan volgt de stip zolang het scherm zichtbaar is. */
    var trackLocation by remember { mutableStateOf(false) }

    LaunchedEffect(mapView, network) {
        mapView.getMapAsync { m ->
            m.uiSettings.apply {
                // Draaien met twee vingers mag (het kompas zet noord weer boven); kantelen is niet nodig.
                isRotateGesturesEnabled = true
                isTiltGesturesEnabled = false
            }
            m.addOnCameraMoveListener {
                currentOnZoom(m.cameraPosition.zoom)
                // Hele graden: het kompas hoeft niet bij elk beeldje opnieuw getekend te worden.
                currentOnOrientation(-(Math.round(m.cameraPosition.bearing) % 360).toFloat())
            }
            m.addOnCameraIdleListener {
                val camera = m.cameraPosition
                currentOnZoom(camera.zoom)
                camera.target?.let { currentOnCenter(it.latitude, it.longitude, camera.zoom) }
                layers?.updateWindow(m.projection.visibleRegion.latLngBounds, camera.zoom)
            }
            m.addOnMapClickListener { latLng ->
                val l = layers ?: return@addOnMapClickListener false
                val screen = m.projection.toScreenLocation(latLng)
                when (val hit = l.hitTest(m.projection, screen.x, screen.y)) {
                    EditMapLayers.Hit.Pin -> currentOnPinTap()
                    is EditMapLayers.Hit.Node -> currentOnTap(hit.knooppunt)
                    null -> {
                        // Uitgezoomd staat alleen het overzicht (zonder nummers): een tik zoomt daar in om te kiezen.
                        if (m.cameraPosition.zoom >= EditMapLayers.MIN_ZOOM_NETWORK) return@addOnMapClickListener false
                        m.animateCamera(CameraUpdateFactory.newLatLngZoom(latLng, DETAIL_ZOOM))
                    }
                }
                true
            }
            m.setStyle(Style.Builder().fromUri(PDOK_STYLE_URI)) { style ->
                val metrics = context.resources.displayMetrics
                layers = EditMapLayers(style, network, metrics.density, metrics.densityDpi).also {
                    it.setLocation(tracker.last)
                    it.updateWindow(m.projection.visibleRegion.latLngBounds, m.cameraPosition.zoom)
                }
            }
            currentOnZoom(m.cameraPosition.zoom)
            map = m
        }
    }

    // Stip bijwerken bij elke positie; alleen volgen zolang het scherm zichtbaar is.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, trackLocation) {
        tracker.onUpdate = { layers?.setLocation(it) }
        if (trackLocation && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) tracker.start()
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> if (trackLocation) tracker.start()
                Lifecycle.Event.ON_PAUSE -> tracker.stop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            tracker.stop()
        }
    }

    // Eén keer bij openen: inzoomen op de bestaande route.
    LaunchedEffect(map, network) {
        val m = map ?: return@LaunchedEffect
        // Tijdens het navigeren alleen wat er nog komt, vanaf het laatste gefietste knooppunt.
        val from = (state.locked - 1).coerceAtLeast(0)
        val points = state.points.drop(from).mapNotNull { network[it] }.map { LatLng(it.lat, it.lon) }.distinct()
        if (points.isEmpty()) {
            val here = start.target
            if (startsAtLocation && here != null) mapView.doOnLayout {
                val pad = (min(mapView.width, mapView.height) * 0.15).toInt()
                m.moveCamera(CameraUpdateFactory.zoomTo(locateZoom(m, network, here.latitude, here.longitude, pad, DETAIL_ZOOM)))
            }
            return@LaunchedEffect
        }
        mapView.doOnLayout {
            if (points.size == 1) {
                m.moveCamera(CameraUpdateFactory.newLatLngZoom(points[0], DETAIL_ZOOM))
            } else {
                // Wat ruimte rond de route, zodat de knooppunten aan de rand niet tegen de rand plakken.
                val pad = (min(mapView.width, mapView.height) * 0.15).toInt()
                m.moveCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.Builder().includes(points).build(), pad))
            }
        }
    }

    LaunchedEffect(map, focus) {
        val m = map ?: return@LaunchedEffect
        val ks = focus?.knooppunten.orEmpty()
        if (ks.isEmpty()) return@LaunchedEffect
        if (ks.size > 1) {
            // Meerdere knooppunten (een rij tussenpunten): allemaal in beeld, maar niet verder ingezoomd dan bij één.
            val bounds = LatLngBounds.Builder().includes(ks.map { LatLng(it.lat, it.lon) }).build()
            val pad = (min(mapView.width, mapView.height) * 0.15).toInt()
            val camera = m.getCameraForLatLngBounds(bounds, intArrayOf(pad, pad, pad, pad))
            if (camera?.target != null) {
                val zoom = camera.zoom.coerceAtMost(maxOf(DETAIL_ZOOM, m.cameraPosition.zoom))
                m.animateCamera(CameraUpdateFactory.newLatLngZoom(camera.target!!, zoom))
                return@LaunchedEffect
            }
        }
        val k = ks.first()
        val target = LatLng(k.lat, k.lon)
        val update = if (m.cameraPosition.zoom < EditMapLayers.MIN_ZOOM_NETWORK) {
            CameraUpdateFactory.newLatLngZoom(target, DETAIL_ZOOM)
        } else {
            CameraUpdateFactory.newLatLng(target)
        }
        m.animateCamera(update)
    }

    LaunchedEffect(map, northUpRequest) {
        val m = map ?: return@LaunchedEffect
        if (northUpRequest > 0) m.animateCamera(CameraUpdateFactory.bearingTo(0.0), NORTH_UP_MS)
    }

    LaunchedEffect(layers, pin) {
        layers?.setPlace(pin?.place)
    }

    LaunchedEffect(map, pin) {
        val m = map ?: return@LaunchedEffect
        val place = pin?.place ?: return@LaunchedEffect
        // Ver genoeg ingezoomd om de knooppunten rond de plaats te zien; steden zijn groter.
        val zoom = if (place.kind == PlaceKind.CITY) DETAIL_ZOOM - 1 else DETAIL_ZOOM
        mapView.doOnLayout { m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(place.lat, place.lon), zoom)) }
    }

    LaunchedEffect(map, locate) {
        // Stip tonen zodra er toestemming is, ook zonder dat er op de knop is gedrukt.
        if (!hasLocationPermission(context)) return@LaunchedEffect
        trackLocation = true
        val request = locate ?: return@LaunchedEffect
        val m = map ?: return@LaunchedEffect

        val manager = context.getSystemService(LocationManager::class.java)
        if (!LocationManagerCompat.isLocationEnabled(manager)) {
            currentOnLocateMessage("Zet locatie aan om je positie op de kaart te zien")
            return@LaunchedEffect
        }
        // Buiten Nederland (of ver van het netwerk) is er geen kaart en zijn er geen knooppunten: niet heen springen.
        val inNetwork = { l: Location -> nearestKnooppunt(network, l.latitude, l.longitude) != null }
        val zoomTo = { l: Location ->
            val zoom = locateZoom(m, network, l.latitude, l.longitude, (min(mapView.width, mapView.height) * 0.15).toInt())
            m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(l.latitude, l.longitude), zoom))
        }
        val noNodes = "Er zijn geen knooppunten in de buurt van je locatie"
        val current = tracker.last
        // Een opgeslagen positie van het toestel kan van een andere plek zijn (net terug uit het
        // buitenland): alleen meteen verspringen als die in het netwerk ligt.
        val known = current ?: recentKnownLocation(manager)
        if (known != null && inNetwork(known)) {
            zoomTo(known)
            return@LaunchedEffect
        }
        currentOnLocateMessage(if (current != null) noNodes else "Locatie zoeken…")
        // Op verse posities wachten. Ligt er een buiten het netwerk (soms is de eerste fix nog een oude
        // plek), dan dat melden maar blijven luisteren, zodat een volgende goede positie nog telt.
        var warned = current != null
        fun waitForFix() {
            tracker.runOnFirstFix { fix ->
                // Niet meer verspringen als er intussen een nieuwer verzoek is of het zo lang duurde
                // dat de gebruiker waarschijnlijk al verder is.
                val fresh = SystemClock.elapsedRealtime() - request.requestedAt <= LOCATE_TIMEOUT_MS
                if (latestLocate !== request || !fresh) return@runOnFirstFix
                if (inNetwork(fix)) {
                    zoomTo(fix)
                } else {
                    if (!warned) currentOnLocateMessage(noNodes)
                    warned = true
                    waitForFix()
                }
            }
        }
        waitForFix()
    }

    LaunchedEffect(layers, state, next) {
        val l = layers ?: return@LaunchedEffect
        val manual = state.route.filterNot { it.auto }.mapTo(HashSet()) { it.id }
        val before = state.anchorBefore
        val after = state.anchorAfter
        // Achteraan: ring om het laatste knooppunt. Tussenvoegen: ring om beide buren en een
        // gestippelde lijn ertussen.
        val base = before ?: after
        l.setMarks(
            EditMapLayers.Marks(
                route = state.points,
                autoOnly = state.route.filter { it.auto && it.id !in manual }.mapTo(HashSet()) { it.id },
                suggestions = base?.let { network.neighboursOf(it) }.orEmpty(),
                gap = if (state.inserting && before != null && after != null) before to after else null,
                anchors = if (state.inserting) setOfNotNull(before, after) else setOfNotNull(before),
                passed = state.locked,
                next = next,
            ),
        )
    }

    Box(modifier) {
        AndroidView(factory = { mapView }, modifier = Modifier.matchParentSize())
        MapAttribution(Modifier.align(Alignment.BottomStart), clickable = false)
    }
}

/**
 * Zoom om op ([lat], [lon]) te centreren: [wanted] (standaard zo ver ingezoomd als nu, minstens [LOCATE_ZOOM]), maar
 * ver genoeg uitgezoomd dat het dichtstbijzijnde knooppunt (met [pad] pixels marge) in beeld is,
 * zodat je meteen ziet waar je kunt beginnen. Niet verder uit dan waar het netwerk nog getoond wordt.
 */
private fun locateZoom(
    m: MapLibreMap,
    network: KnooppuntNetwork,
    lat: Double,
    lon: Double,
    pad: Int,
    wanted: Double = maxOf(m.cameraPosition.zoom, LOCATE_ZOOM),
): Double {
    val nearest = nearestKnooppunt(network, lat, lon) ?: return wanted
    // Een kader met de locatie in het midden en het knooppunt (gespiegeld) aan beide kanten.
    val dLat = abs(nearest.lat - lat)
    val dLon = abs(nearest.lon - lon)
    val bounds = LatLngBounds.from(lat + dLat, lon + dLon, lat - dLat, lon - dLon)
    val fit = m.getCameraForLatLngBounds(bounds, intArrayOf(pad, pad, pad, pad), m.cameraPosition.bearing, 0.0)?.zoom
        ?: return wanted
    return min(wanted, fit).coerceAtLeast(EditMapLayers.MIN_ZOOM_NETWORK)
}

/** Het knooppunt het dichtst bij ([lat], [lon]), gezocht in steeds grotere vakken tot ~40 km. */
internal fun nearestKnooppunt(network: KnooppuntNetwork, lat: Double, lon: Double): Knooppunt? {
    var radius = 0.02
    while (radius <= 0.4) {
        val found = network.inBox(lat + radius, lat - radius, lon + radius * 1.6, lon - radius * 1.6)
            .minByOrNull { KnooppuntNetwork.distance(lat, lon, it.lat, it.lon) }
        // Alleen zeker de dichtstbijzijnde als hij binnen de cirkel in het vak ligt.
        if (found != null && KnooppuntNetwork.distance(lat, lon, found.lat, found.lon) <= radius * METERS_PER_DEGREE) {
            return found
        }
        radius *= 2
    }
    return null
}

private const val METERS_PER_DEGREE = 111_195.0

// MapLibre rekent met tegels van 512 px: zoom 13 hier is zoom 14 bij een kaart met tegels van 256 px.
private const val MIN_ZOOM = 6.0
private const val MAX_ZOOM = 18.0
private const val START_ZOOM = 7.0
/** Ingezoomd op één knooppunt of plaats: de knooppunten eromheen zijn goed te zien. */
private const val DETAIL_ZOOM = 13.0
private const val LOCATE_ZOOM = 14.0
private const val LOCATE_TIMEOUT_MS = 30_000L
/** Een eigen locatie van een paar uur oud is nog een beter beginpunt dan heel Nederland. */
private const val START_LOCATION_MAX_AGE_MS = 6 * 60 * 60_000L
private const val NORTH_UP_MS = 400
