package nl.fietsknooppunt.ui.edit

import android.location.LocationManager
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import nl.fietsknooppunt.data.Knooppunt
import nl.fietsknooppunt.data.KnooppuntNetwork
import nl.fietsknooppunt.data.Place
import nl.fietsknooppunt.data.PlaceKind
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay

/** Verzoek om de kaart op een knooppunt te centreren; [nonce] maakt herhaalde verzoeken uniek. */
data class FocusRequest(val knooppunt: Knooppunt, val nonce: Long = System.nanoTime())

/** Speld op een gezochte plaats; een nieuw verzoek ([nonce]) laat de kaart er ook heen gaan. */
data class PinRequest(val place: Place, val nonce: Long = System.nanoTime())

@Composable
fun KnooppuntMap(
    network: KnooppuntNetwork,
    state: EditState,
    onTap: (Knooppunt) -> Unit,
    onRouteTap: (position: Int) -> Unit,
    onZoomChanged: (Double) -> Unit,
    /** Midden van de kaart na elke verschuiving of zoom (voor de volgorde van zoekresultaten). */
    onCenterChanged: (lat: Double, lon: Double) -> Unit,
    focus: FocusRequest?,
    pin: PinRequest?,
    onPinTap: () -> Unit,
    locate: LocateRequest?,
    onLocateMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnRouteTap by rememberUpdatedState(onRouteTap)
    val currentOnZoom by rememberUpdatedState(onZoomChanged)
    val currentOnCenter by rememberUpdatedState(onCenterChanged)
    val currentOnPinTap by rememberUpdatedState(onPinTap)
    val currentOnLocateMessage by rememberUpdatedState(onLocateMessage)
    val latestLocate by rememberUpdatedState(locate)

    val mapView = remember {
        MapView(context).apply {
            setTileSource(PdokTiles.PASTEL)
            // Tegels meeschalen met de schermdichtheid, anders zijn de kaartlabels piepklein.
            isTilesScaledToDpi = true
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            minZoomLevel = 7.0
            maxZoomLevel = 19.0
            controller.setZoom(8.0)
            controller.setCenter(GeoPoint(52.15, 5.3))
            overlays.add(CopyrightOverlay(context))
        }
    }
    val overlay = remember(network) {
        // Onder de copyright-regel, zodat die altijd leesbaar blijft.
        KnooppuntOverlay(network, density).also { mapView.overlays.add(0, it) }
    }
    val pinOverlay = remember {
        // Boven de knooppunten, zodat de kop van de speld eerst een tik krijgt.
        PlacePinOverlay(density).also { mapView.overlays.add(mapView.overlays.size - 1, it) }
    }
    val locationOverlay = remember {
        // Boven de knooppunten, maar onder de copyright-regel.
        createMyLocationOverlay(context, mapView, density).also { mapView.overlays.add(mapView.overlays.size - 1, it) }
    }

    DisposableEffect(mapView) {
        val listener = object : MapListener {
            override fun onScroll(event: ScrollEvent?): Boolean {
                reportCenter()
                return false
            }
            override fun onZoom(event: ZoomEvent?): Boolean {
                currentOnZoom(mapView.zoomLevelDouble)
                reportCenter()
                return false
            }
            private fun reportCenter() = mapView.mapCenter.let { currentOnCenter(it.latitude, it.longitude) }
        }
        mapView.addMapListener(listener)
        currentOnZoom(mapView.zoomLevelDouble)
        onDispose { mapView.removeMapListener(listener) }
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            mapView.onDetach()
        }
    }

    // Eén keer bij openen: inzoomen op de bestaande route.
    LaunchedEffect(network) {
        val points = state.points.mapNotNull { network[it] }
        if (points.isEmpty()) return@LaunchedEffect
        val zoomToRoute = {
            if (points.size == 1) {
                mapView.controller.setZoom(14.0)
                mapView.controller.setCenter(GeoPoint(points[0].lat, points[0].lon))
            } else {
                val box = BoundingBox.fromGeoPoints(points.map { GeoPoint(it.lat, it.lon) })
                mapView.zoomToBoundingBox(box.increaseByScale(1.4f), false)
            }
        }
        if (mapView.width > 0) zoomToRoute() else mapView.addOnFirstLayoutListener { _, _, _, _, _ -> zoomToRoute() }
    }

    LaunchedEffect(focus) {
        val k = focus?.knooppunt ?: return@LaunchedEffect
        if (mapView.zoomLevelDouble < KnooppuntOverlay.MIN_ZOOM_NETWORK) mapView.controller.setZoom(14.0)
        mapView.controller.animateTo(GeoPoint(k.lat, k.lon))
    }

    LaunchedEffect(pin) {
        val place = pin?.place ?: return@LaunchedEffect
        val zoomTo = {
            // Ver genoeg ingezoomd om de knooppunten rond de plaats te zien; steden zijn groter.
            val zoom = if (place.kind == PlaceKind.CITY) 13.0 else 14.0
            mapView.controller.stopAnimation(false)
            mapView.controller.animateTo(GeoPoint(place.lat, place.lon), zoom, null)
        }
        if (mapView.width > 0) zoomTo() else mapView.addOnFirstLayoutListener { _, _, _, _, _ -> zoomTo() }
    }

    LaunchedEffect(locate) {
        // Stip tonen zodra er toestemming is, ook zonder dat er op de knop is gedrukt.
        if (!hasLocationPermission(context)) return@LaunchedEffect
        if (!locationOverlay.isMyLocationEnabled) locationOverlay.enableMyLocation()
        val request = locate ?: return@LaunchedEffect

        val manager = context.getSystemService(LocationManager::class.java)
        if (!LocationManagerCompat.isLocationEnabled(manager)) {
            currentOnLocateMessage("Zet locatie aan om je positie op de kaart te zien")
            return@LaunchedEffect
        }
        val zoomTo = { point: GeoPoint ->
            // osmdroid annuleert een lopende kaartanimatie of veegbeweging niet zelf bij een nieuwe
            // animateTo; die liepen dan tegelijk door. Eerst stoppen, dan naar de locatie.
            mapView.controller.stopAnimation(false)
            mapView.controller.animateTo(point, maxOf(mapView.zoomLevelDouble, LOCATE_ZOOM), null)
        }
        val known = locationOverlay.myLocation ?: recentKnownLocation(manager)?.let { GeoPoint(it) }
        if (known != null) {
            zoomTo(known)
            return@LaunchedEffect
        }
        currentOnLocateMessage("Locatie zoeken…")
        locationOverlay.runOnFirstFix {
            // Draait op een achtergrondthread. Niet meer verspringen als er intussen een nieuwer
            // verzoek is of het zo lang duurde dat de gebruiker waarschijnlijk al verder is.
            mapView.post {
                val fresh = SystemClock.elapsedRealtime() - request.requestedAt <= LOCATE_TIMEOUT_MS
                if (latestLocate === request && fresh) locationOverlay.myLocation?.let(zoomTo)
            }
        }
    }

    AndroidView(
        factory = { mapView },
        modifier = modifier,
        update = { view ->
            overlay.route = state.points
            val manual = state.route.filterNot { it.auto }.mapTo(HashSet()) { it.id }
            overlay.autoOnly = state.route.filter { it.auto && it.id !in manual }.mapTo(HashSet()) { it.id }
            overlay.anchor = state.before
            overlay.gap = state.before?.let { b -> state.after?.let { a -> b to a } }
            val base = state.before ?: state.after
            overlay.suggestions = base?.let { network.neighboursOf(it) }.orEmpty()
            overlay.onTap = { currentOnTap(it) }
            pinOverlay.place = pin?.place
            pinOverlay.onTap = { currentOnPinTap() }
            overlay.onRouteTap = { position, at ->
                currentOnRouteTap(position)
                // Uitgezoomd zijn de knooppunten niet te zien; zoom in op de gekozen plek.
                if (view.zoomLevelDouble < KnooppuntOverlay.MIN_ZOOM_NETWORK) {
                    view.controller.animateTo(at, 14.0, null)
                }
            }
            view.invalidate()
        },
    )
}

private const val LOCATE_ZOOM = 15.0
private const val LOCATE_TIMEOUT_MS = 30_000L
