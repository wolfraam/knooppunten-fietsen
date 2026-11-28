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
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import nl.fietsknooppunt.ui.theme.Green
import nl.fietsknooppunt.ui.theme.Orange
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Waarom er (nog) geen positie is. */
private enum class LocationState { OK, NO_PERMISSION, DISABLED }

/** Wat het navigatiescherm aan toestemming vraagt: locatie, en voor de melding (Android 13+) meldingen. */
private val NAVIGATION_PERMISSIONS: Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) LOCATION_PERMISSIONS + Manifest.permission.POST_NOTIFICATIONS
    else LOCATION_PERMISSIONS

@Composable
fun NavigateScreen(
    viewModel: NavigateViewModel,
    keepScreenOn: Boolean,
    voiceOn: Boolean,
    onVoiceChange: (Boolean) -> Unit,
    onSettings: () -> Unit,
    /** Route aanpassen terwijl de navigatie doorloopt. */
    onEditRoute: () -> Unit,
    onClose: () -> Unit,
) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var permitted by remember { mutableStateOf(hasLocationPermission(context)) }
    var askedOnce by remember { mutableStateOf(false) }
    var rotation by remember { mutableStateOf(MapRotation.HEADING_UP) }
    var follow by remember { mutableStateOf(true) }
    var mapOrientation by remember { mutableFloatStateOf(0f) }
    /** Knooppunt dat onderin is aangetikt: de kaart schuift ernaartoe om vooruit te kijken. */
    var focus by remember { mutableStateOf<NodeFocus?>(null) }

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
    // De (altijd lichte) kaart loopt onder de statusbalk door.
    if (ui.track != null) DarkStatusBarIcons()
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

    // Onderpaneel uitgeklapt of ingeklapt; onthouden voor de volgende rit.
    var panelExpanded by rememberSaveable { mutableStateOf(!panelCollapsedPref(context)) }
    // Wat er boven en onder over de kaart ligt, zodat de camera de positie in het vrije deel houdt.
    val density = LocalDensity.current
    var topInset by remember { mutableStateOf(0.dp) }
    var bottomInset by remember { mutableStateOf(0.dp) }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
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
                focus = focus,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = topInset, bottom = bottomInset),
            )
        }
        // Boven: zwevende kaart met het volgende knooppunt, daaronder kompas, spraak en instellingen.
        Column(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TopCard(
                ui,
                status,
                mapOrientation,
                onRequestPermission = requestPermission,
                modifier = Modifier.fillMaxWidth().onGloballyPositioned { c ->
                    topInset = with(density) { (c.positionInRoot().y + c.size.height).toDp() } + 8.dp
                },
            )
            if (track != null) {
                // Tikken: noord boven; nog eens: weer rijrichting boven. Zelf gedraaid gaat eerst naar noord.
                MapCompass(
                    orientation = mapOrientation,
                    label = if (rotation == MapRotation.NORTH_UP) "Kaart in rijrichting" else "Kaart met noord boven",
                    onClick = {
                        rotation = if (rotation == MapRotation.NORTH_UP) MapRotation.HEADING_UP else MapRotation.NORTH_UP
                    },
                )
            }
            MapButton(
                icon = if (voiceOn) R.drawable.ic_volume else R.drawable.ic_volume_off,
                label = if (voiceOn) "Spraak uitzetten" else "Spraak aanzetten",
                tint = if (voiceOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                onClick = { onVoiceChange(!voiceOn) },
            )
            MapButton(icon = R.drawable.ic_settings, label = "Instellingen", onClick = onSettings)
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), horizontalAlignment = Alignment.End) {
            if (!follow && ui.position != null) {
                SmallFloatingActionButton(
                    onClick = { follow = true },
                    modifier = Modifier.padding(12.dp),
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.primary,
                ) {
                    Icon(painterResource(R.drawable.ic_my_location), contentDescription = "Volg mijn positie")
                }
            }
            // Stoppen stopt de navigatie; het scherm sluit dan vanzelf (zie hierboven).
            BottomPanel(
                ui,
                expanded = panelExpanded,
                onExpandedChange = {
                    panelExpanded = it
                    savePanelCollapsed(context, !it)
                },
                onClose = viewModel::stop,
                onEditRoute = onEditRoute,
                onShowNode = { i ->
                    val k = track?.knooppunten?.getOrNull(i)
                    if (k != null) {
                        follow = false
                        focus = NodeFocus(k)
                    }
                },
                modifier = Modifier.onSizeChanged { bottomInset = with(density) { it.height.toDp() } },
            )
        }
    }
}

/** Ronde knop op de kaart, net als het kompas. */
@Composable
private fun MapButton(icon: Int, label: String, onClick: () -> Unit, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    SmallFloatingActionButton(
        onClick = onClick,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = tint,
    ) {
        Icon(painterResource(icon), contentDescription = label)
    }
}

private fun askedNotifications(context: Context): Boolean =
    context.getSharedPreferences("toestemming", Context.MODE_PRIVATE).getBoolean("meldingen", false)

private fun markNotificationsAsked(context: Context) =
    context.getSharedPreferences("toestemming", Context.MODE_PRIVATE).edit().putBoolean("meldingen", true).apply()

private fun panelCollapsedPref(context: Context): Boolean =
    context.getSharedPreferences("navigatie", Context.MODE_PRIVATE).getBoolean("paneel_ingeklapt", false)

private fun savePanelCollapsed(context: Context, collapsed: Boolean) =
    context.getSharedPreferences("navigatie", Context.MODE_PRIVATE).edit().putBoolean("paneel_ingeklapt", collapsed).apply()

/**
 * Zwevende kaart boven de kaart: links wat nu komt (knooppunt en afstand, of terug naar de route),
 * rechts in een donkerder vak het knooppunt daarna.
 */
@Composable
private fun TopCard(
    ui: NavigateUiState,
    status: LocationState,
    mapOrientation: Float,
    onRequestPermission: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Van de route af of verkeerd om: oranje, zodat het ook vanuit een ooghoek opvalt.
    val warn = (ui.rejoin != null && ui.started || ui.wrongWay) && !ui.arrived && status == LocationState.OK
    val green = if (warn) Orange else MaterialTheme.colorScheme.primary
    val onGreen = if (warn) Color.White else MaterialTheme.colorScheme.onPrimary
    val darkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val segment = lerp(green, Color.Black, if (darkTheme && !warn) 0.18f else 0.28f)
    val track = ui.track
    val info = ui.info
    val guiding = !ui.loading && track != null && !ui.arrived && status == LocationState.OK && info != null
    // Rechts: wat er na het eerstvolgende komt.
    val after: Pair<String, String>? = if (!guiding) null else when {
        ui.wrongWay && ui.routeHeading != null -> info.next?.let { "naar" to track.knooppunten[it].ref }
        ui.rejoin != null && ui.position != null -> info.next?.let { "dan naar" to track.knooppunten[it].ref }
        else -> "daarna" to (info.afterNext?.let { track.knooppunten[it].ref } ?: "einde")
    }
    Surface(modifier, shape = RoundedCornerShape(20.dp), color = green, contentColor = onGreen, shadowElevation = 6.dp) {
        Row(Modifier.height(IntrinsicSize.Min)) {
            Box(
                Modifier.weight(1f).heightIn(min = 88.dp).padding(horizontal = 16.dp, vertical = 14.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                when {
                    ui.loading -> CircularProgressIndicator(color = onGreen, modifier = Modifier.size(32.dp))
                    track == null -> PanelMessage("Deze route heeft te weinig knooppunten om te navigeren.", onGreen)
                    ui.arrived -> Column {
                        Text("Je bent er!", color = onGreen, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "Knooppunt ${track.knooppunten.last().ref} · ${formatDistance(ui.riddenTotal)} gefietst",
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
                    ui.wrongWay && ui.routeHeading != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                        // Wijst de kant van de route op, zoals op de kaart: meestal naar beneden.
                        DirectionBadge(
                            ui.routeHeading + mapOrientation,
                            size = 60.dp,
                            fill = onGreen,
                            arrowColor = green,
                            description = "Richting van de route",
                        )
                        Headline("Keer om", "je fietst de verkeerde kant op", onGreen)
                    }
                    ui.rejoin != null && ui.position != null -> {
                        val pos = ui.position
                        val r = ui.rejoin
                        // Richting zoals op de kaart: koers naar het terugkeerpunt min de draaiing van de kaart.
                        val direction = RouteTrack.bearing(pos.lat, pos.lon, r.lat, r.lon) + mapOrientation
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            DirectionBadge(direction, size = 60.dp, fill = onGreen, arrowColor = green)
                            Headline(
                                formatDistance(r.distance),
                                when {
                                    ui.started -> "terug naar de route"
                                    r.along <= 0.0 -> "naar het begin van de route"
                                    else -> "naar de route"
                                },
                                onGreen,
                            )
                        }
                    }
                    else -> {
                        val next = info.next?.let { track.knooppunten[it] }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (next != null) NodeBadge(next.ref, size = 60.dp, fontSize = 26.sp, fill = onGreen, textColor = green)
                            Headline(
                                formatDistance(info.distanceToNext),
                                next?.let { "naar knooppunt ${it.ref}" }.orEmpty(),
                                onGreen,
                            )
                        }
                    }
                }
            }
            if (after != null) {
                val (label, value) = after
                Column(
                    Modifier.width(78.dp).fillMaxHeight().background(segment).padding(vertical = 12.dp)
                        .semantics(mergeDescendants = true) {},
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
                ) {
                    Text(label, color = onGreen.copy(alpha = 0.85f), style = MaterialTheme.typography.labelMedium)
                    Text(
                        value,
                        color = onGreen,
                        fontSize = if (value.length <= 3) 26.sp else 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** Grote regel (afstand of opdracht) met een kleinere eronder. */
@Composable
private fun RowScope.Headline(title: String, subtitle: String, color: Color) {
    Column(Modifier.weight(1f).padding(start = 14.dp)) {
        Text(title, color = color, fontSize = 32.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(
            subtitle,
            color = color.copy(alpha = 0.85f),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PanelMessage(text: String, color: Color) {
    Text(text, color = color, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun NodeBadge(
    ref: String,
    size: Dp,
    fontSize: TextUnit,
    fill: Color,
    textColor: Color,
    border: Color? = null,
    borderWidth: Dp = 2.dp,
) {
    Box(
        Modifier.size(size).background(fill, CircleShape)
            .then(if (border != null) Modifier.border(borderWidth, border, CircleShape) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Text(ref, color = textColor, fontSize = fontSize, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/**
 * Paneel onderin. Uitgeklapt: wat er nog komt, de knooppunten op een rij, ritgegevens en Stoppen.
 * Ingeklapt: alleen te gaan, snelheid en afgelegd. Wisselen met het streepje bovenaan of door te slepen:
 * het paneel volgt de vinger en springt bij loslaten naar de dichtstbijzijnde stand.
 */
@Composable
private fun BottomPanel(
    ui: NavigateUiState,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onClose: () -> Unit,
    onEditRoute: () -> Unit,
    onShowNode: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val track = ui.track
    // Zonder route valt er niets in te klappen.
    val collapsible = track != null
    val currentExpanded by rememberUpdatedState(expanded)
    val currentOnExpandedChange by rememberUpdatedState(onExpandedChange)
    val density = LocalDensity.current
    val commitDistance = with(density) { DRAG_COMMIT_DP.toPx() }
    val flingVelocity = with(density) { DRAG_FLING_DP.toPx() }
    val fallbackTravel = with(density) { DRAG_FALLBACK_TRAVEL_DP.toPx() }
    // Natuurlijke hoogte van de inhoud per stand, voor hoe ver het paneel vrij mag meebewegen.
    var expandedHeight by remember { mutableIntStateOf(0) }
    var collapsedHeight by remember { mutableIntStateOf(0) }
    // Sleepafstand in px, positief is omlaag. Omlaag schuift het paneel weg, omhoog groeit het.
    var drag by remember { mutableFloatStateOf(0f) }
    var settle by remember { mutableStateOf<Job?>(null) }
    val dragState = rememberDraggableState { delta ->
        val travel = (expandedHeight - collapsedHeight).toFloat().takeIf { it > 0f } ?: fallbackTravel
        val range = if (currentExpanded) 0f..travel else -travel..0f
        // Binnen het bereik één op één, daarbuiten met tegenzin.
        val next = drag + delta
        drag = if (next in range) next else drag + delta * DRAG_RESISTANCE
    }
    Surface(
        modifier.fillMaxWidth()
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                val pull = (-drag).coerceAtLeast(0f).roundToInt().coerceAtMost(placeable.height)
                // Omhoog: de extra hoogte steekt boven het paneel uit, zodat de kaart niet meeschuift.
                layout(placeable.width, placeable.height - pull) {
                    placeable.place(0, drag.coerceAtLeast(0f).roundToInt() - pull)
                }
            },
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 8.dp,
    ) {
        Column(
            Modifier.fillMaxWidth().draggable(
                state = dragState,
                orientation = Orientation.Vertical,
                enabled = collapsible,
                onDragStarted = { settle?.cancel() },
                onDragStopped = { velocity ->
                    val toggle = if (currentExpanded) {
                        velocity > flingVelocity || (drag > commitDistance && velocity > -flingVelocity)
                    } else {
                        velocity < -flingVelocity || (drag < -commitDistance && velocity < flingVelocity)
                    }
                    if (toggle) currentOnExpandedChange(!currentExpanded)
                    // Zelfde veer als de hoogte van het paneel, zodat beide samen landen.
                    settle = launch {
                        animate(drag, 0f, animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) { value, _ -> drag = value }
                    }
                },
            ).navigationBarsPadding(),
        ) {
            if (collapsible) {
                Box(
                    Modifier.fillMaxWidth().height(36.dp)
                        .clickable(onClickLabel = if (expanded) "Inklappen" else "Uitklappen") { onExpandedChange(!expanded) }
                        .semantics {
                            role = Role.Button
                            contentDescription = if (expanded) "Paneel inklappen" else "Paneel uitklappen"
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(width = 40.dp, height = 5.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f), RoundedCornerShape(3.dp)))
                }
            }
            AnimatedContent(
                targetState = expanded || !collapsible,
                transitionSpec = { fadeIn(tween(220, delayMillis = 60)) togetherWith fadeOut(tween(120)) using SizeTransform(clip = true) },
                label = "onderpaneel",
            ) { open ->
                Box(
                    Modifier.onSizeChanged { if (open) expandedHeight = it.height else collapsedHeight = it.height },
                ) {
                    if (open) {
                        ExpandedPanel(ui, onClose, onEditRoute, onShowNode, topPadding = if (collapsible) 0.dp else 16.dp)
                    } else {
                        CollapsedPanel(ui, onClose)
                    }
                }
            }
            // Ruimte die erbij komt als het paneel omhoog wordt gesleept.
            Box(
                Modifier.fillMaxWidth().layout { _, constraints ->
                    layout(constraints.maxWidth, (-drag).coerceAtLeast(0f).roundToInt()) {}
                },
            )
        }
    }
}

@Composable
private fun ExpandedPanel(
    ui: NavigateUiState,
    onClose: () -> Unit,
    onEditRoute: () -> Unit,
    onShowNode: (Int) -> Unit,
    topPadding: Dp,
) {
    val track = ui.track
    val info = ui.info
    Column(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = topPadding, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                summary(ui),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (track != null && info != null && !ui.arrived && track.length > 0.0) {
                val percent = ((track.length - info.remainingDistance) / track.length * 100).roundToInt().coerceIn(0, 100)
                Text(
                    "$percent%",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        val next = info?.next
        if (track != null && next != null && !ui.arrived) NodeStrip(track, next, onShowNode)
        // Ritgegevens vanaf de eerste positie.
        if (ui.position != null) TripTiles(ui.trip)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // Aanpassen kan zolang er nog iets te fietsen is; de navigatie loopt intussen door.
            if (track != null && !ui.arrived) {
                FilledTonalButton(
                    onClick = onEditRoute,
                    modifier = Modifier.weight(1f).height(52.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_edit), contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(
                        "Route aanpassen",
                        modifier = Modifier.padding(start = 8.dp),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            OutlinedButton(
                onClick = onClose,
                modifier = Modifier.weight(1f).height(52.dp),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.15f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
                contentPadding = PaddingValues(horizontal = 12.dp),
            ) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = null, modifier = Modifier.size(18.dp))
                Text(closeLabel(ui), modifier = Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleSmall)
            }
        }
    }
}

@Composable
private fun CollapsedPanel(ui: NavigateUiState, onClose: () -> Unit) {
    val track = ui.track
    val trip = ui.trip
    val remaining = when {
        track == null -> "–"
        ui.arrived -> formatDistance(0.0)
        else -> formatDistance(ui.info?.remainingDistance ?: track.length)
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TripValue("Te gaan", remaining, Modifier.weight(1f))
        TripValue("Snelheid", currentSpeed(trip), Modifier.weight(1f))
        TripValue("Afgelegd", formatDistance(trip.distance), Modifier.weight(1f))
        FilledTonalIconButton(
            onClick = onClose,
            modifier = Modifier.size(52.dp),
            shape = RoundedCornerShape(14.dp),
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                contentColor = MaterialTheme.colorScheme.onSurface,
            ),
        ) {
            Icon(painterResource(R.drawable.ic_close), contentDescription = closeLabel(ui))
        }
    }
}

private fun summary(ui: NavigateUiState): String {
    val track = ui.track
    val info = ui.info
    return when {
        track == null -> ui.routeName
        ui.arrived -> "Route voltooid"
        info == null -> "${track.knooppunten.size} knooppunten · ${formatDistance(track.length)}"
        else -> "nog ${info.remainingNodes} ${if (info.remainingNodes == 1) "knooppunt" else "knooppunten"} · " +
            formatDistance(info.remainingDistance)
    }
}

private fun closeLabel(ui: NavigateUiState) = if (ui.arrived || ui.track == null) "Sluiten" else "Stoppen"

private fun currentSpeed(trip: TripStats) = if (trip.finished) "–" else trip.speed?.let { formatSpeed(it) } ?: "–"

/**
 * Alle knooppunten van de route op een rij: gehad (grijs), het volgende (wit bordje met groene rand, zoals op de
 * kaart) en wat er daarna komt (groen). Past de rij niet, dan schuif je hem heen en weer; hij springt dan vanzelf
 * zo dat het volgende knooppunt in beeld is, met hooguit twee gehad ervoor. Een vervaagde rand laat zien dat er
 * aan die kant meer is. Tikken op een knooppunt laat het op de kaart zien ([onShow] met de index in de route).
 */
@Composable
private fun NodeStrip(track: RouteTrack, next: Int, onShow: (Int) -> Unit) {
    val nodes = track.knooppunten
    val count = nodes.size
    val line = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    BoxWithConstraints(Modifier.fillMaxWidth().height(STRIP_TOUCH)) {
        // Past alles met genoeg ruimte ertussen, dan over de hele breedte verdeeld; anders vaste afstand en schuiven.
        // In hele pixels, zoals de vakjes en de tussenruimte ook echt geplaatst worden: anders is de rij net een
        // pixel breder dan het scherm, kan hij "schuiven" en vervaagt het laatste knooppunt terwijl alles past.
        val density = LocalDensity.current
        val touchPx = with(density) { STRIP_TOUCH.roundToPx() }
        val spreadPx = if (count > 1) (constraints.maxWidth - touchPx * count) / (count - 1) else 0
        val gapPx = maxOf(spreadPx, with(density) { STRIP_GAP.roundToPx() })
        val gap = with(density) { gapPx.toDp() }
        val scroll = rememberScrollState()
        val step = (touchPx + gapPx).toFloat()
        var placed by remember { mutableStateOf(false) }
        LaunchedEffect(next, step) {
            val target = ((next - 2).coerceAtLeast(0) * step).roundToInt()
            // De eerste keer meteen op zijn plek, daarna rustig meeschuiven.
            if (placed) scroll.animateScrollTo(target) else scroll.scrollTo(target)
            placed = true
        }
        Row(
            Modifier.fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    val fade = STRIP_FADE.toPx()
                    if (scroll.canScrollBackward) {
                        drawRect(
                            Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = 0f, endX = fade),
                            size = Size(fade, size.height),
                            blendMode = BlendMode.DstOut,
                        )
                    }
                    if (scroll.canScrollForward) {
                        drawRect(
                            Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), startX = size.width - fade, endX = size.width),
                            topLeft = Offset(size.width - fade, 0f),
                            size = Size(fade, size.height),
                            blendMode = BlendMode.DstOut,
                        )
                    }
                }
                .horizontalScroll(scroll)
                .drawBehind {
                    // Van het midden van het eerste tot het laatste aantikvlak; grijs tot het volgende knooppunt.
                    val inset = (STRIP_TOUCH / 2).toPx()
                    val y = size.height / 2
                    val stroke = 4.dp.toPx()
                    val end = size.width - inset
                    drawLine(line, Offset(inset, y), Offset(end, y), strokeWidth = stroke, cap = StrokeCap.Round)
                    if (next > 0) {
                        drawLine(PASSED_GREY, Offset(inset, y), Offset(inset + next * step, y), strokeWidth = stroke, cap = StrokeCap.Round)
                    }
                },
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (i in nodes.indices) {
                val ref = nodes[i].ref
                val label = when {
                    i < next -> "Knooppunt $ref, gehad"
                    i == next -> "Volgende knooppunt $ref"
                    else -> "Knooppunt $ref"
                }
                StripSlot(label, onClick = { onShow(i) }) {
                    when {
                        i < next -> NodeBadge(ref, size = 28.dp, fontSize = 11.sp, fill = PASSED_GREY, textColor = Color.White)
                        i == next -> Box(
                            Modifier.size(42.dp).background(Green.copy(alpha = 0.3f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            NodeBadge(ref, size = 36.dp, fontSize = 13.sp, fill = Color.White, textColor = Green, border = Green, borderWidth = 3.dp)
                        }
                        else -> NodeBadge(ref, size = 28.dp, fontSize = 11.sp, fill = primary, textColor = onPrimary)
                    }
                }
            }
        }
    }
}

/** Aantikbaar vlak van 44dp rond een bordje in de rij knooppunten. */
@Composable
private fun StripSlot(label: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier.size(STRIP_TOUCH).clip(CircleShape)
            .clickable(onClickLabel = "Toon op de kaart", onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** Afgelegd, snelheid nu en gemiddeld (stilstand telt niet mee), elk in een eigen vakje. */
@Composable
private fun TripTiles(trip: TripStats) {
    val tile = if (MaterialTheme.colorScheme.surface.luminance() >= 0.5f) Color.White
    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val tileModifier = Modifier.weight(1f).background(tile, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 10.dp)
        TripValue("Afgelegd", formatDistance(trip.distance), tileModifier)
        TripValue("Snelheid", currentSpeed(trip), tileModifier)
        TripValue("Gemiddeld", trip.averageSpeed?.let { formatSpeed(it, decimals = 1) } ?: "–", tileModifier)
    }
}

@Composable
private fun TripValue(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier.semantics(mergeDescendants = true) {}) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** Grijs van gehad, zoals de gereden route en de gepasseerde knooppunten op de kaart. */
private val PASSED_GREY = Color(0xFF9AA59F) // = NavigationLayers.GREY
/** Kleinste ruimte tussen de aantikvlakken in de rij knooppunten; past het zo niet, dan schuift de rij. */
private val STRIP_GAP = 12.dp
/** Breedte van de vervaagde rand aan een kant van de rij waar nog meer knooppunten zijn. */
private val STRIP_FADE = 28.dp
/** Hoogte en breedte van het aantikvlak per knooppunt in de rij. */
private val STRIP_TOUCH = 44.dp
/** Zo ver slepen klapt het paneel bij loslaten in of uit. */
private val DRAG_COMMIT_DP = 48.dp
/** Zo snel vegen klapt het paneel om, ook als het nog maar een klein stukje is gesleept. */
private val DRAG_FLING_DP = 700.dp
/** Hoe ver het paneel vrij meebeweegt zolang de hoogte van de andere stand nog onbekend is. */
private val DRAG_FALLBACK_TRAVEL_DP = 160.dp
/** Voorbij het bereik beweegt het paneel nog maar zoveel mee met de vinger. */
private const val DRAG_RESISTANCE = 0.3f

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

/** Donkere statusbalk-iconen boven de lichte kaart; daarna weer zoals het was. */
@Composable
private fun DarkStatusBarIcons() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = (view.context as? Activity)?.window ?: return@DisposableEffect onDispose { }
        val controller = WindowCompat.getInsetsController(window, view)
        val before = controller.isAppearanceLightStatusBars
        controller.isAppearanceLightStatusBars = true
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
