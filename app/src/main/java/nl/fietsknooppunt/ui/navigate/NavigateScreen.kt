package nl.fietsknooppunt.ui.navigate

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.fietsknooppunt.R
import nl.fietsknooppunt.navigation.Fix
import nl.fietsknooppunt.navigation.RouteTrack
import nl.fietsknooppunt.navigation.formatDistance
import nl.fietsknooppunt.ui.edit.LOCATION_PERMISSIONS
import nl.fietsknooppunt.ui.edit.hasLocationPermission
import nl.fietsknooppunt.ui.edit.recentKnownLocation
import nl.fietsknooppunt.ui.theme.Orange

/** Waarom er (nog) geen positie is. */
private enum class LocationStatus { OK, NO_PERMISSION, DISABLED }

@Composable
fun NavigateScreen(viewModel: NavigateViewModel, onClose: () -> Unit) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var status by remember { mutableStateOf(if (hasLocationPermission(context)) LocationStatus.OK else LocationStatus.NO_PERMISSION) }
    var askedOnce by remember { mutableStateOf(false) }
    var headingUp by remember { mutableStateOf(true) }
    var follow by remember { mutableStateOf(true) }
    var mapOrientation by remember { mutableFloatStateOf(0f) }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        askedOnce = true
        if (result.values.any { it }) status = LocationStatus.OK
    }
    val requestPermission = {
        if (askedOnce) {
            // Na een weigering toont Android de vraag vaak niet meer: open dan de app-instellingen.
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            )
        } else {
            permissionLauncher.launch(LOCATION_PERMISSIONS)
        }
    }

    KeepScreenOn()
    LightStatusBarIcons()
    LocationUpdates(
        enabled = status != LocationStatus.NO_PERMISSION,
        onLocation = { loc ->
            val bearing = if (loc.hasBearing() && loc.hasSpeed() && loc.speed > MIN_SPEED_FOR_BEARING) loc.bearing else null
            viewModel.onLocation(Fix(loc.latitude, loc.longitude, if (loc.hasAccuracy()) loc.accuracy.toDouble() else 0.0), bearing)
        },
        onStatus = { status = it },
        onResumeCheck = {
            if (hasLocationPermission(context)) {
                if (status == LocationStatus.NO_PERMISSION) status = LocationStatus.OK
            } else {
                status = LocationStatus.NO_PERMISSION
            }
        },
    )
    LaunchedEffect(Unit) {
        if (status == LocationStatus.NO_PERMISSION) permissionLauncher.launch(LOCATION_PERMISSIONS)
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        TopPanel(ui, status, mapOrientation, onRequestPermission = requestPermission)
        Box(Modifier.fillMaxWidth().weight(1f).clipToBounds()) {
            val track = ui.track
            if (track != null) {
                NavigationMap(
                    track = track,
                    ui = ui,
                    headingUp = headingUp,
                    follow = follow,
                    onUserDrag = { follow = false },
                    onOrientation = { mapOrientation = it },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (track != null) {
                Compass(
                    orientation = mapOrientation,
                    headingUp = headingUp,
                    onClick = { headingUp = !headingUp },
                    modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
                )
            }
            if (!follow && ui.position != null) {
                SmallFloatingActionButton(
                    onClick = { follow = true },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.primary,
                ) {
                    Icon(painterResource(R.drawable.ic_my_location), contentDescription = "Volg mijn positie")
                }
            }
        }
        BottomPanel(ui, onClose)
    }
}

@Composable
private fun TopPanel(ui: NavigateUiState, status: LocationStatus, mapOrientation: Float, onRequestPermission: () -> Unit) {
    // Van de route af of verkeerd om: oranje, zodat het ook vanuit een ooghoek opvalt.
    val warn = (ui.rejoin != null && ui.started || ui.wrongWay) && !ui.arrived && status == LocationStatus.OK
    val green = if (warn) Orange else MaterialTheme.colorScheme.primary
    val onGreen = if (warn) Color.White else MaterialTheme.colorScheme.onPrimary
    Box(
        Modifier.fillMaxWidth().background(green).statusBarsPadding()
            .heightIn(min = 96.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        val track = ui.track
        val info = ui.info
        when {
            ui.loading -> CircularProgressIndicator(color = onGreen, modifier = Modifier.size(32.dp))
            track == null -> PanelMessage("Deze route heeft te weinig knooppunten om te navigeren.", onGreen)
            ui.arrived -> Column {
                Text("Je bent er!", color = onGreen, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Knooppunt ${track.knooppunten.last().ref} · ${formatDistance(ui.ridden)} gefietst",
                    color = onGreen.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            status == LocationStatus.NO_PERMISSION -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PanelMessage("Voor navigeren is je locatie nodig.", onGreen)
                Button(
                    onClick = onRequestPermission,
                    colors = ButtonDefaults.buttonColors(containerColor = onGreen, contentColor = green),
                ) { Text("Toestemming geven") }
            }
            status == LocationStatus.DISABLED -> PanelMessage("Zet locatie aan om te navigeren.", onGreen)
            info == null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(color = onGreen, strokeWidth = 3.dp, modifier = Modifier.size(24.dp))
                PanelMessage("Locatie zoeken…", onGreen)
            }
            ui.wrongWay && ui.routeHeading != null -> {
                val next = info.next?.let { track.knooppunten[it] }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Wijst de kant van de route op, zoals op de kaart: meestal naar beneden.
                    DirectionBadge(
                        ui.routeHeading + mapOrientation,
                        size = 60.dp,
                        fill = onGreen,
                        arrowColor = green,
                        description = "Richting van de route",
                    )
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text("Keer om", color = onGreen, fontSize = 32.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(
                            "je fietst de verkeerde kant op",
                            color = onGreen.copy(alpha = 0.85f),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (next != null) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("naar", color = onGreen.copy(alpha = 0.85f), style = MaterialTheme.typography.labelMedium)
                            NodeBadge(next.ref, size = 42.dp, fontSize = 17.sp, fill = Color.Transparent, textColor = onGreen, border = onGreen)
                        }
                    }
                }
            }
            ui.rejoin != null && ui.position != null -> {
                val pos = ui.position
                val r = ui.rejoin
                val next = info.next?.let { track.knooppunten[it] }
                // Richting zoals op de kaart: koers naar het terugkeerpunt min de draaiing van de kaart.
                val direction = RouteTrack.bearing(pos.lat, pos.lon, r.lat, r.lon) + mapOrientation
                Row(verticalAlignment = Alignment.CenterVertically) {
                    DirectionBadge(direction, size = 60.dp, fill = onGreen, arrowColor = green)
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(
                            formatDistance(r.distance),
                            color = onGreen,
                            fontSize = 32.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                        Text(
                            when {
                                ui.started -> "terug naar de route"
                                r.along <= 0.0 -> "naar het begin van de route"
                                else -> "naar de route"
                            },
                            color = onGreen.copy(alpha = 0.85f),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (next != null) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("dan naar", color = onGreen.copy(alpha = 0.85f), style = MaterialTheme.typography.labelMedium)
                            NodeBadge(next.ref, size = 42.dp, fontSize = 17.sp, fill = Color.Transparent, textColor = onGreen, border = onGreen)
                        }
                    }
                }
            }
            else -> {
                val next = info.next?.let { track.knooppunten[it] }
                val after = info.afterNext?.let { track.knooppunten[it] }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (next != null) NodeBadge(next.ref, size = 60.dp, fontSize = 26.sp, fill = onGreen, textColor = green)
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(
                            formatDistance(info.distanceToNext),
                            color = onGreen,
                            fontSize = 32.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                        Text(
                            next?.let { "naar knooppunt ${it.ref}" }.orEmpty(),
                            color = onGreen.copy(alpha = 0.85f),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("daarna", color = onGreen.copy(alpha = 0.85f), style = MaterialTheme.typography.labelMedium)
                        if (after != null) {
                            NodeBadge(after.ref, size = 42.dp, fontSize = 17.sp, fill = Color.Transparent, textColor = onGreen, border = onGreen)
                        } else {
                            Text("einde", color = onGreen, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 10.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PanelMessage(text: String, color: Color) {
    Text(text, color = color, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun NodeBadge(ref: String, size: Dp, fontSize: TextUnit, fill: Color, textColor: Color, border: Color? = null) {
    Box(
        Modifier.size(size).background(fill, CircleShape)
            .then(if (border != null) Modifier.border(2.dp, border, CircleShape) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Text(ref, color = textColor, fontSize = fontSize, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun BottomPanel(ui: NavigateUiState, onClose: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val track = ui.track
            val info = ui.info
            val text = when {
                track == null -> ui.routeName
                ui.arrived -> "Route voltooid"
                info == null -> "${track.knooppunten.size} knooppunten · ${formatDistance(track.length)}"
                else -> "nog ${info.remainingNodes} ${if (info.remainingNodes == 1) "knooppunt" else "knooppunten"} · " +
                    formatDistance(info.remainingDistance)
            }
            Text(
                text,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(onClick = onClose) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = null, modifier = Modifier.size(18.dp))
                Text(if (ui.arrived || track == null) "Sluiten" else "Stoppen", modifier = Modifier.padding(start = 6.dp))
            }
        }
    }
}

/** Rond vlak met een pijl die [direction] graden met de klok mee vanaf boven wijst. */
@Composable
private fun DirectionBadge(
    direction: Float,
    size: Dp,
    fill: Color,
    arrowColor: Color,
    description: String = "Richting naar de route",
) {
    Box(
        Modifier.size(size).background(fill, CircleShape).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(size * 0.6f).rotate(direction)) {
            val w = this.size.width
            val h = this.size.height
            val arrow = Path().apply {
                moveTo(w / 2, 0f)
                lineTo(w * 0.86f, h * 0.9f)
                lineTo(w / 2, h * 0.7f)
                lineTo(w * 0.14f, h * 0.9f)
                close()
            }
            drawPath(arrow, arrowColor)
        }
    }
}

/** Kompasnaald die naar het noorden wijst; tikken wisselt tussen rijrichting boven en noord boven. */
@Composable
private fun Compass(orientation: Float, headingUp: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = if (headingUp) "Kaart met noord boven" else "Kaart in rijrichting"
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

/** Houdt het scherm aan zolang dit scherm zichtbaar is. */
@Composable
private fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

/** Witte statusbalk-iconen op de groene balk; daarna weer zoals het was. */
@Composable
private fun LightStatusBarIcons() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = (view.context as? Activity)?.window ?: return@DisposableEffect onDispose { }
        val controller = WindowCompat.getInsetsController(window, view)
        val before = controller.isAppearanceLightStatusBars
        controller.isAppearanceLightStatusBars = false
        onDispose { controller.isAppearanceLightStatusBars = before }
    }
}

/**
 * Vraagt posities op (elke seconde, zo nauwkeurig mogelijk) zolang het scherm zichtbaar is
 * en [enabled] geldt. Bij scherm uit stopt het; bij terugkomen gaat het verder.
 */
@Composable
private fun LocationUpdates(
    enabled: Boolean,
    onLocation: (Location) -> Unit,
    onStatus: (LocationStatus) -> Unit,
    onResumeCheck: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentOnLocation by rememberUpdatedState(onLocation)
    val currentOnStatus by rememberUpdatedState(onStatus)
    val currentOnResumeCheck by rememberUpdatedState(onResumeCheck)

    DisposableEffect(lifecycle, enabled) {
        val manager = context.getSystemService(LocationManager::class.java)
        var listening = false
        lateinit var listener: LocationListenerCompat

        fun stop() {
            if (listening) LocationManagerCompat.removeUpdates(manager, listener)
            listening = false
        }

        fun start() {
            stop()
            if (!enabled || !hasLocationPermission(context)) return
            // Ook een uitgeschakelde provider aanmelden: dan komt er een seintje als locatie weer aan gaat.
            val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            val all = manager.allProviders
            val provider = listOfNotNull(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) LocationManager.FUSED_PROVIDER else null,
                if (fine) LocationManager.GPS_PROVIDER else null,
                LocationManager.NETWORK_PROVIDER,
            ).firstOrNull { it in all }
            if (provider == null) {
                currentOnStatus(LocationStatus.DISABLED)
                return
            }
            val request = LocationRequestCompat.Builder(UPDATE_INTERVAL_MS)
                .setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY)
                .setMinUpdateIntervalMillis(UPDATE_INTERVAL_MS / 2)
                .build()
            try {
                LocationManagerCompat.requestLocationUpdates(manager, provider, request, ContextCompat.getMainExecutor(context), listener)
                listening = true
            } catch (_: SecurityException) {
                currentOnStatus(LocationStatus.NO_PERMISSION)
                return
            }
            val on = LocationManagerCompat.isLocationEnabled(manager)
            currentOnStatus(if (on) LocationStatus.OK else LocationStatus.DISABLED)
            // Meteen iets tonen terwijl de eerste echte positie onderweg is.
            if (on) recentKnownLocation(manager, maxAgeMillis = 60_000L)?.let { currentOnLocation(it) }
        }

        listener = object : LocationListenerCompat {
            override fun onLocationChanged(location: Location) = currentOnLocation(location)
            override fun onProviderDisabled(provider: String) = currentOnStatus(LocationStatus.DISABLED)
            override fun onProviderEnabled(provider: String) = currentOnStatus(LocationStatus.OK)
        }

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> { currentOnResumeCheck(); start() }
                Lifecycle.Event.ON_PAUSE -> stop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            stop()
        }
    }
}

private const val UPDATE_INTERVAL_MS = 1_000L
/** Onder deze snelheid (m/s) is de koers van het toestel onbetrouwbaar. */
private const val MIN_SPEED_FOR_BEARING = 1.5f
