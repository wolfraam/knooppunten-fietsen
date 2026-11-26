package nl.fietsknooppunt.ui.navigate

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import nl.fietsknooppunt.navigation.RouteTrack
import nl.fietsknooppunt.ui.edit.PdokTiles
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay

/**
 * Kaart tijdens het navigeren. Met [follow] blijft de eigen positie in beeld (iets onder het
 * midden, zodat je verder vooruit kijkt); met [headingUp] draait de kaart mee met de rijrichting.
 * [onOrientation] meldt hoe de kaart gedraaid staat, voor het kompas.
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
    val density = LocalDensity.current.density
    val currentOnUserDrag by rememberUpdatedState(onUserDrag)
    val currentOnOrientation by rememberUpdatedState(onOrientation)

    val mapView = remember {
        MapView(context).apply {
            setTileSource(PdokTiles.PASTEL)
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
    val overlay = remember(track) {
        NavigationOverlay(track, density).also { mapView.overlays.add(0, it) }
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

    // Tot de eerste positie: de hele route in beeld.
    LaunchedEffect(track) {
        val box = BoundingBox.fromGeoPoints(track.knooppunten.map { GeoPoint(it.lat, it.lon) })
        val show = { mapView.zoomToBoundingBox(box.increaseByScale(1.3f), false) }
        if (mapView.width > 0) show() else mapView.addOnFirstLayoutListener { _, _, _, _, _ -> show() }
    }

    /** Doelstand van de kaart, zo dicht mogelijk bij de huidige zodat hij de korte kant op draait. */
    fun targetOrientation(): Float {
        val current = mapView.mapOrientation
        val target = if (headingUp) ui.heading?.let { -it } ?: current else 0f
        var delta = (target - current) % 360f
        if (delta > 180f) delta -= 360f
        if (delta < -180f) delta += 360f
        return current + delta
    }

    // Kompas aangetikt terwijl je rondkijkt op de kaart: alleen draaien, niet verspringen.
    LaunchedEffect(headingUp) {
        if (follow) return@LaunchedEffect
        val target = targetOrientation()
        mapView.setMapOrientation(target)
        currentOnOrientation(target)
    }

    var firstFix by remember { mutableStateOf(true) }
    LaunchedEffect(ui.position, ui.heading, follow, headingUp) {
        val pos = ui.position ?: return@LaunchedEffect
        if (!follow || mapView.height == 0) return@LaunchedEffect
        // Eigen positie op ~70% van de hoogte: meer zicht op wat komt.
        val offsetY = (mapView.height * 0.2f).toInt()
        if (mapView.mapCenterOffsetY != offsetY) mapView.setMapCenterOffset(0, offsetY)
        val target = targetOrientation()
        val zoom = if (firstFix && mapView.zoomLevelDouble < FOLLOW_ZOOM) FOLLOW_ZOOM else null
        firstFix = false
        mapView.controller.animateTo(GeoPoint(pos.lat, pos.lon), zoom, ANIMATION_MS, target)
        currentOnOrientation(target)
    }

    AndroidView(
        factory = { mapView },
        modifier = modifier,
        update = { view ->
            overlay.along = ui.along
            overlay.position = ui.position
            overlay.heading = ui.heading
            overlay.next = ui.info?.next
            overlay.onDrag = { currentOnUserDrag() }
            view.invalidate()
        },
    )
}

private const val FOLLOW_ZOOM = 16.5
private const val ANIMATION_MS = 800L
