package nl.fietsknooppunt.ui.navigate

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.fietsknooppunt.R
import nl.fietsknooppunt.navigation.LocationStatus
import nl.fietsknooppunt.navigation.NavigateUiState
import nl.fietsknooppunt.navigation.NavigationService
import nl.fietsknooppunt.navigation.RouteTrack
import nl.fietsknooppunt.navigation.TripStats
import nl.fietsknooppunt.navigation.formatDistance
import nl.fietsknooppunt.navigation.formatSpeed
import nl.fietsknooppunt.ui.edit.LOCATION_PERMISSIONS
import nl.fietsknooppunt.ui.edit.hasLocationPermission
import nl.fietsknooppunt.ui.map.MapCompass
import nl.fietsknooppunt.ui.theme.Orange

/** Waarom er (nog) geen positie is. */
private enum class LocationState { OK, NO_PERMISSION, DISABLED }

/** Wat het navigatiescherm aan toestemming vraagt: locatie, en voor de melding (Android 13+) meldingen. */
private val NAVIGATION_PERMISSIONS: Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) LOCATION_PERMISSIONS + Manifest.permission.POST_NOTIFICATIONS
    else LOCATION_PERMISSIONS

@Composable
fun NavigateScreen(viewModel: NavigateViewModel, keepScreenOn: Boolean, onClose: () -> Unit) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var permitted by remember { mutableStateOf(hasLocationPermission(context)) }
    var askedOnce by remember { mutableStateOf(false) }
    var rotation by remember { mutableStateOf(MapRotation.HEADING_UP) }
    var follow by remember { mutableStateOf(true) }
    var mapOrientation by remember { mutableFloatStateOf(0f) }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        askedOnce = true
        if (LOCATION_PERMISSIONS.any { result[it] == true }) {
            permitted = true
            NavigationService.start(context)
        }
    }
    val requestPermission = {
        if (askedOnce) {
            // Na een weigering toont Android de vraag vaak niet meer: open dan de app-instellingen.
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            )
        } else {
            permissionLauncher.launch(NAVIGATION_PERMISSIONS)
        }
    }
    val status = when {
        !permitted -> LocationState.NO_PERMISSION
        ui.locationStatus == LocationStatus.DISABLED -> LocationState.DISABLED
        else -> LocationState.OK
    }

    // Gestopt (Stoppen hieronder of de knop in de melding): scherm sluiten.
    val stopped = viewModel.isStopped(ui)
    val currentOnClose by rememberUpdatedState(onClose)
    LaunchedEffect(stopped) { if (stopped) currentOnClose() }

    if (keepScreenOn) KeepScreenOn()
    LightStatusBarIcons()
    // Bij elke terugkeer naar het scherm: toestemming nagaan en de service (opnieuw) starten.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permitted = hasLocationPermission(context)
                if (permitted && !viewModel.isStopped(viewModel.state.value)) NavigationService.start(context)
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    // Eerst in gewone woorden uitleggen waarom, dan pas de vraag van Android. Alleen als de locatie
    // ontbreekt of de meldingen (eenmalig) nog niet gevraagd zijn.
    val missing = remember {
        NAVIGATION_PERMISSIONS.filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
    }
    var explain by rememberSaveable { mutableStateOf(missing.isNotEmpty() && (!permitted || !askedNotifications(context))) }
    if (explain) {
        PermissionExplanation(
            needsLocation = !permitted,
            onContinue = {
                explain = false
                markNotificationsAsked(context)
                permissionLauncher.launch(missing.toTypedArray())
            },
            onDismiss = {
                explain = false
                // Alleen de meldingen ontbraken: daar niet elke rit opnieuw om vragen.
                if (permitted) markNotificationsAsked(context)
            },
        )
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        TopPanel(ui, status, mapOrientation, onRequestPermission = requestPermission)
        Box(Modifier.fillMaxWidth().weight(1f).clipToBounds()) {
            val track = ui.track
            val network = ui.network
            if (track != null && network != null) {
                NavigationMap(
                    track = track,
                    network = network,
                    ui = ui,
                    rotation = rotation,
                    follow = follow,
                    onUserDrag = { follow = false },
                    onUserRotate = { rotation = MapRotation.FREE },
                    onOrientation = { mapOrientation = it },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (track != null) {
                // Tikken: noord boven; nog eens: weer rijrichting boven. Zelf gedraaid gaat eerst naar noord.
                MapCompass(
                    orientation = mapOrientation,
                    label = if (rotation == MapRotation.NORTH_UP) "Kaart in rijrichting" else "Kaart met noord boven",
                    onClick = {
                        rotation = if (rotation == MapRotation.NORTH_UP) MapRotation.HEADING_UP else MapRotation.NORTH_UP
                    },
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
        // Stoppen stopt de navigatie; het scherm sluit dan vanzelf (zie hierboven).
        BottomPanel(ui, onClose = viewModel::stop)
    }
}

private fun askedNotifications(context: Context): Boolean =
    context.getSharedPreferences("toestemming", Context.MODE_PRIVATE).getBoolean("meldingen", false)

private fun markNotificationsAsked(context: Context) =
    context.getSharedPreferences("toestemming", Context.MODE_PRIVATE).edit().putBoolean("meldingen", true).apply()

@Composable
private fun TopPanel(ui: NavigateUiState, status: LocationState, mapOrientation: Float, onRequestPermission: () -> Unit) {
    // Van de route af of verkeerd om: oranje, zodat het ook vanuit een ooghoek opvalt.
    val warn = (ui.rejoin != null && ui.started || ui.wrongWay) && !ui.arrived && status == LocationState.OK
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
            status == LocationState.NO_PERMISSION -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PanelMessage("Voor navigeren is je locatie nodig.", onGreen)
                Button(
                    onClick = onRequestPermission,
                    colors = ButtonDefaults.buttonColors(containerColor = onGreen, contentColor = green),
                ) { Text("Toestemming geven") }
            }
            status == LocationState.DISABLED -> PanelMessage("Zet locatie aan om te navigeren.", onGreen)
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
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            // Ritgegevens vanaf de eerste positie.
            if (ui.position != null) {
                TripRow(ui.trip)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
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
}

/** Afgelegd, snelheid nu en gemiddeld (stilstand telt niet mee). */
@Composable
private fun TripRow(trip: TripStats) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TripValue("Afgelegd", formatDistance(trip.distance), Modifier.weight(1f))
        TripValue(
            "Snelheid",
            if (trip.finished) "–" else trip.speed?.let { formatSpeed(it) } ?: "–",
            Modifier.weight(1f),
        )
        TripValue("Gemiddeld", trip.averageSpeed?.let { formatSpeed(it, decimals = 1) } ?: "–", Modifier.weight(1f))
    }
}

@Composable
private fun TripValue(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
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

/** Uitleg vóór de systeemvraag om toestemming: waarvoor locatie en meldingen nodig zijn. */
@Composable
private fun PermissionExplanation(needsLocation: Boolean, onContinue: () -> Unit, onDismiss: () -> Unit) {
    val notifications = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (needsLocation) "Je locatie gebruiken" else "Meldingen tonen") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (needsLocation) {
                    Text("Om je langs de route te leiden moet de app weten waar je bent.")
                }
                if (notifications) {
                    Text(
                        "Met een melding loopt de navigatie door als je scherm uitgaat of als je even een andere " +
                            "app gebruikt. In de melding staat het volgende knooppunt.",
                    )
                }
                Text("Android vraagt je hierna om toestemming.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = onContinue) { Text("Doorgaan") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Niet nu") } },
    )
}
