package nl.fietsknooppunt.ui.edit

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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import nl.fietsknooppunt.data.Knooppunt
import nl.fietsknooppunt.data.KnooppuntNetwork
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

@Composable
fun KnooppuntMap(
    network: KnooppuntNetwork,
    state: EditState,
    onTap: (Knooppunt) -> Unit,
    onRouteTap: (position: Int) -> Unit,
    onZoomChanged: (Double) -> Unit,
    focus: FocusRequest?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnRouteTap by rememberUpdatedState(onRouteTap)
    val currentOnZoom by rememberUpdatedState(onZoomChanged)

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

    DisposableEffect(mapView) {
        val listener = object : MapListener {
            override fun onScroll(event: ScrollEvent?) = false
            override fun onZoom(event: ZoomEvent?): Boolean {
                currentOnZoom(mapView.zoomLevelDouble)
                return false
            }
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
