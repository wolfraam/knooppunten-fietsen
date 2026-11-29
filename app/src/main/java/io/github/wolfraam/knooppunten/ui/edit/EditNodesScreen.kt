package io.github.wolfraam.knooppunten.ui.edit

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import io.github.wolfraam.knooppunten.R
import io.github.wolfraam.knooppunten.app
import io.github.wolfraam.knooppunten.data.AppSettings
import io.github.wolfraam.knooppunten.navigation.formatDistance
import io.github.wolfraam.knooppunten.ui.map.MapCompass
import io.github.wolfraam.knooppunten.ui.theme.Orange
import io.github.wolfraam.knooppunten.ui.theme.OrangeContainer
import io.github.wolfraam.knooppunten.ui.theme.OnOrangeContainer
import io.github.wolfraam.knooppunten.ui.theme.TimelineLine

/** Een regel in de tijdlijn onder de kaart. */
private sealed interface TimelineRow {
    val key: String

    /** Knop boven de lijst: tussenvoegen vóór het eerste knooppunt. */
    data object BeforeStart : TimelineRow { override val key = "voor-start" }

    /**
     * Een zelfgekozen knooppunt.
     * @param next tijdens het navigeren het volgende knooppunt.
     */
    data class Point(
        val index: Int,
        val id: Long,
        val ref: String,
        val sub: String?,
        val highlighted: Boolean,
        val next: Boolean = false,
    ) : TimelineRow {
        override val key = "p$index"
    }

    /**
     * De automatisch ingevulde tussenpunten tussen twee knooppunten, samen in één regel.
     * @param points leeg: de twee liggen direct naast elkaar ("Geen tussenpunten").
     * @param insertAfter tussenvoegen na het punt met deze index (null: kan nu niet, er wordt al tussengevoegd).
     * @param nextId tijdens het navigeren het tussenpunt waar je nu heen fietst.
     */
    data class Gap(
        val from: Int,
        val points: List<Via>,
        val insertAfter: Int?,
        val nextId: Long? = null,
        val nextSub: String? = null,
    ) : TimelineRow {
        override val key = "t$from"
    }

    data class Via(val id: Long, val ref: String)

    /** Tijdens het navigeren: waar je nu bent. Wat je al gefietst hebt staat niet meer in de lijst. */
    data object Here : TimelineRow { override val key = "hier" }

    /** De plek waar het volgende knooppunt komt: achteraan (groen) of tussengevoegd (oranje). */
    data class Slot(val inserting: Boolean, val title: String, val sub: String) : TimelineRow {
        override val key = "plek"
    }
}

/** Welke helften van de tijdlijnlijn getekend worden. */
private data class Lines(val top: Boolean, val bottom: Boolean)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditNodesScreen(viewModel: EditNodesViewModel, onBack: (discarded: Boolean) -> Unit) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    val leave = { viewModel.leave(onBack) }
    BackHandler(enabled = !ui.search.open, onBack = leave)
    val snackbar = remember { SnackbarHostState() }
    var zoom by remember { mutableDoubleStateOf(7.0) }
    var focus by remember { mutableStateOf<FocusRequest?>(null) }
    var locate by remember { mutableStateOf<LocateRequest?>(null) }
    var mapOrientation by remember { mutableFloatStateOf(0f) }
    var northUpRequest by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val showMessage = { text: String -> scope.launch { snackbar.showSnackbar(text) }; Unit }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.any { it }) locate = LocateRequest()
        else showMessage("Zonder toestemming voor locatie kan de kaart je positie niet tonen")
    }
    val onLocate = {
        if (hasLocationPermission(context)) locate = LocateRequest()
        else permissionLauncher.launch(LOCATION_PERMISSIONS)
    }

    val keyboard = LocalSoftwareKeyboardController.current

    LaunchedEffect(ui.message) {
        ui.message?.let {
            snackbar.showSnackbar(it)
            viewModel.messageShown()
        }
    }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            topBar = {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = leave) {
                            Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Terug")
                        }
                    },
                    title = {
                        Column {
                            Text(if (ui.nav != null) "Route aanpassen" else "Knooppunten", style = MaterialTheme.typography.titleLarge)
                            // Na een wijziging: laten zien dat alles al bewaard is (er is geen opslaan-knop).
                            Text(
                                when {
                                    ui.nav != null && ui.saved -> "Navigatie loopt door · opgeslagen"
                                    ui.nav != null -> "Navigatie loopt door"
                                    ui.saved -> "Opgeslagen · ${ui.routeName}"
                                    else -> ui.routeName
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = viewModel::undo, enabled = ui.edit.canUndo) {
                            Icon(painterResource(R.drawable.ic_undo), contentDescription = "Ongedaan maken")
                        }
                        TextButton(onClick = leave) {
                            Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Klaar")
                        }
                    },
                )
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            val network = ui.network
            if (ui.loading || network == null) {
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                return@Scaffold
            }
            // Lege route: meteen naar de eigen locatie; weet de app nergens van, dan eerst vragen waar.
            var startHandled by rememberSaveable { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                if (startHandled) return@LaunchedEffect
                startHandled = true
                if (ui.edit.points.isNotEmpty()) return@LaunchedEffect
                when {
                    hasLocationPermission(context) -> locate = LocateRequest()
                    viewModel.lastArea == null -> viewModel.openSearch(intro = true)
                }
            }
            val settings = context.app.settings
            var mapFraction by rememberSaveable { mutableFloatStateOf(settings.editMapFraction) }
            var splitHeight by remember { mutableIntStateOf(0) }
            // Begint altijd ingeklapt; open blijft hij alleen zolang je op dit scherm bent.
            var legendExpanded by rememberSaveable { mutableStateOf(false) }
            Column(Modifier.fillMaxSize().padding(padding).onSizeChanged { splitHeight = it.height }) {
                Box(Modifier.fillMaxWidth().weight(mapFraction).clipToBounds()) {
                    KnooppuntMap(
                        network = network,
                        state = ui.edit,
                        onTap = viewModel::onKnooppuntTapped,
                        onZoomChanged = { zoom = it },
                        onCenterChanged = viewModel::onMapCenter,
                        lastArea = viewModel.lastArea,
                        focus = focus,
                        pin = ui.pin,
                        onPinTap = viewModel::clearPin,
                        locate = locate,
                        onLocateMessage = showMessage,
                        onOrientation = { mapOrientation = it },
                        northUpRequest = northUpRequest,
                        modifier = Modifier.fillMaxSize(),
                        next = nextPointId(ui),
                    )
                    Column(
                        Modifier.align(Alignment.TopStart).fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                            val nav = ui.nav
                            if (nav?.nextRef != null && !ui.edit.inserting) {
                                // Tijdens het navigeren: waar je nu heen fietst, in plaats van de uitleg.
                                Box(Modifier.weight(1f)) { NextNodeChip(nav.nextRef, nav.distanceToNext) }
                            } else if (ui.edit.points.isNotEmpty() && !ui.edit.inserting) {
                                // Na het startknooppunt geen uitleg meer: dat maakt de kaart te druk.
                                Spacer(Modifier.weight(1f))
                            } else {
                                InstructionBanner(
                                    edit = ui.edit,
                                    place = viewModel.insertPlace(ui.edit),
                                    onCancel = viewModel::cancelInsert,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            // Alleen als de kaart gedraaid is: tikken zet noord weer boven.
                            if (mapOrientation != 0f) {
                                MapCompass(
                                    orientation = mapOrientation,
                                    label = "Kaart met noord boven",
                                    onClick = { northUpRequest++ },
                                )
                            }
                        }
                        MapLegend(
                            zoomedOut = zoom < EditMapLayers.MIN_ZOOM_NETWORK,
                            expanded = legendExpanded,
                            onExpandedChange = { legendExpanded = it },
                        )
                    }
                    Column(
                        Modifier.align(Alignment.BottomEnd).padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SmallFloatingActionButton(
                            onClick = viewModel::openSearch,
                            containerColor = MaterialTheme.colorScheme.surface,
                            contentColor = MaterialTheme.colorScheme.primary,
                        ) {
                            Icon(painterResource(R.drawable.ic_search), contentDescription = "Zoek plaats")
                        }
                        SmallFloatingActionButton(
                            onClick = onLocate,
                            containerColor = MaterialTheme.colorScheme.surface,
                            contentColor = MaterialTheme.colorScheme.primary,
                        ) {
                            Icon(painterResource(R.drawable.ic_my_location), contentDescription = "Naar mijn locatie")
                        }
                    }
                }
                // Vaste, ondoorzichtige achtergrond zodat de kaart nooit door de routelijst heen schijnt.
                Column(Modifier.fillMaxWidth().weight(1f - mapFraction).background(MaterialTheme.colorScheme.surface)) {
                    SplitHandle(
                        mapFraction = mapFraction,
                        onDrag = { dy ->
                            if (splitHeight > 0) mapFraction = (mapFraction + dy / splitHeight).coerceIn(MIN_MAP_FRACTION, MAX_MAP_FRACTION)
                        },
                        onSet = { mapFraction = it; settings.editMapFraction = it },
                        onDragStopped = { settings.editMapFraction = mapFraction },
                    )
                    // Titel en hint onder elkaar: naast elkaar passen ze niet bij lange routes ("34 knooppunten · 75 km").
                    Column(
                        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 0.dp, bottom = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        val n = ui.edit.points.size
                        // Zoals in de lijst en op het routescherm: "570 m", "12,4 km" (afgerond op hele km stond hier "0 km" of "1 km").
                        val length = remember(network, ui.edit.points) { formatDistance(network.routeLength(ui.edit.points)) }
                        val title = buildString {
                            append("Route · $n ${if (n == 1) "knooppunt" else "knooppunten"}")
                            if (n >= 2) append(" · $length")
                        }
                        Text(title, style = MaterialTheme.typography.titleSmall)
                        val manual = ui.edit.route.count { !it.auto }
                        val hint = when {
                            ui.edit.inserting -> "Tik een knooppunt op de kaart; het komt op de oranje plek."
                            n == 0 -> "Tik op de kaart het knooppunt waar je begint."
                            manual < 2 && ui.edit.locked == 0 -> "Tik nu je bestemming, of een knooppunt waar je langs wilt. " +
                                "De knooppunten ertussen vult de app zelf in."
                            else -> "Nieuwe knooppunten komen achteraan. Ergens tussen? Tik op Tussenvoegen."
                        }
                        Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Timeline(
                        state = ui.edit,
                        nav = ui.nav,
                        refOf = viewModel::refOf,
                        onInsertAfter = viewModel::insertAfter,
                        onInsertAtStart = viewModel::insertAtStart,
                        onCancelInsert = viewModel::cancelInsert,
                        onRemove = viewModel::remove,
                        onShow = { ids ->
                            val ks = ids.mapNotNull { network[it] }
                            if (ks.isNotEmpty()) focus = FocusRequest(ks)
                        },
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    )
                }
            }
        }
        if (ui.search.open) {
            PlaceSearchScreen(
                state = ui.search,
                onQuery = viewModel::onSearchQuery,
                onPick = { keyboard?.hide(); viewModel.onPlacePicked(it) },
                onDismiss = { keyboard?.hide(); viewModel.closeSearch() },
                onUseLocation = { keyboard?.hide(); viewModel.closeSearch(); onLocate() },
            )
        }
    }
}

@Composable
private fun InstructionBanner(edit: EditState, place: String, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val inserting = edit.inserting
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        color = if (inserting) Orange else Color.White.copy(alpha = 0.96f),
        shadowElevation = 3.dp,
    ) {
        Row(
            Modifier.heightIn(min = 44.dp).padding(start = 16.dp, end = if (inserting) 4.dp else 16.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (inserting) {
                Column(Modifier.weight(1f)) {
                    Text("Tussenvoegen $place", style = MaterialTheme.typography.labelLarge, color = Color.White)
                    Text("Tik een knooppunt op de kaart", style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.9f))
                }
                TextButton(onClick = onCancel) { Text("Annuleren", color = Color.White) }
            } else {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Tik je startknooppunt",
                        style = MaterialTheme.typography.labelLarge,
                        color = OnOrangeContainer,
                    )
                    Text(
                        "Zoek een plaats met het vergrootglas",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF56635B),
                    )
                }
            }
        }
    }
}

/**
 * Legenda van de kaart. Ingeklapt is het een knopje; het scherm begint altijd ingeklapt.
 * Uitgezoomd staat er altijd bij dat een tik op de kaart inzoomt.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MapLegend(zoomedOut: Boolean, expanded: Boolean, onExpandedChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val ink = Color(0xFF17211B)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (zoomedOut) {
            Surface(shape = RoundedCornerShape(16.dp), color = Color.White.copy(alpha = 0.94f), shadowElevation = 2.dp) {
                Text(
                    "Tik op de kaart om daar in te zoomen",
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = ink,
                )
            }
        }
        if (!expanded) {
            Surface(
                onClick = { onExpandedChange(true) },
                shape = RoundedCornerShape(16.dp),
                color = Color.White.copy(alpha = 0.94f),
                shadowElevation = 2.dp,
                modifier = Modifier.semantics { contentDescription = "Legenda tonen" },
            ) {
                Row(Modifier.padding(start = 8.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_help), contentDescription = null, tint = ink, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Legenda", style = MaterialTheme.typography.labelMedium, color = ink)
                }
            }
            return@Column
        }
        Surface(shape = RoundedCornerShape(16.dp), color = Color.White.copy(alpha = 0.96f), shadowElevation = 2.dp) {
            Row(verticalAlignment = Alignment.Top) {
                FlowRow(
                    Modifier.weight(1f).padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val green = MaterialTheme.colorScheme.primary
                    LegendItem("Knooppunt", ink) { LegendDot(fill = Color.White, border = EditMapLayers.NODE_BORDER_COLOR) }
                    LegendItem("In je route", ink) { LegendDot(fill = green, border = green) }
                    LegendItem("Tussenpunt", ink) { LegendDot(fill = EditMapLayers.AUTO_FILL_COLOR, border = green) }
                    LegendItem("Volgorde", ink) {
                        Box(
                            Modifier.height(14.dp).background(EditMapLayers.BADGE_COLOR, RoundedCornerShape(7.dp)).padding(horizontal = 5.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text("1", color = Color.White, fontSize = 9.sp, lineHeight = 9.sp, fontWeight = FontWeight.Bold) }
                    }
                    LegendItem("Hier sluit je aan", ink) { LegendDot(fill = Color.White, border = Orange, ring = EditMapLayers.ANCHOR_RING_COLOR) }
                    LegendItem("Direct verbonden", ink) { LegendDot(fill = Color.White, border = green, ring = EditMapLayers.SUGGESTION_RING_COLOR) }
                }
                IconButton(onClick = { onExpandedChange(false) }, modifier = Modifier.size(36.dp)) {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = "Legenda inklappen", tint = ink, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

/** Een knooppunt zoals op de kaart, in het klein; [ring] is de lichte rand eromheen. */
@Composable
private fun LegendDot(fill: Color, border: Color, ring: Color? = null) {
    Box(
        Modifier.size(18.dp).then(if (ring != null) Modifier.background(ring, CircleShape) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(12.dp).background(fill, CircleShape).border(1.5.dp, border, CircleShape))
    }
}

@Composable
private fun LegendItem(label: String, ink: Color, dot: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        dot()
        Text(label, style = MaterialTheme.typography.labelMedium, color = ink)
    }
}

private const val MIN_MAP_FRACTION = 0.3f
private const val MAX_MAP_FRACTION = 0.8f
private const val LARGE_MAP_FRACTION = 0.75f

/**
 * Greep tussen kaart en lijst: slepen maakt de kaart groter of kleiner, tikken wisselt tussen een
 * grote kaart en de gewone verdeling. De verdeling wordt onthouden.
 */
@Composable
private fun SplitHandle(mapFraction: Float, onDrag: (Float) -> Unit, onSet: (Float) -> Unit, onDragStopped: () -> Unit) {
    val large = mapFraction >= LARGE_MAP_FRACTION - 0.01f
    val toggle = { onSet(if (large) AppSettings.DEFAULT_MAP_FRACTION else LARGE_MAP_FRACTION) }
    Box(
        Modifier.fillMaxWidth().height(22.dp)
            .draggable(
                rememberDraggableState(onDrag),
                Orientation.Vertical,
                onDragStopped = { onDragStopped() },
            )
            .clickable(onClickLabel = if (large) "Lijst groter" else "Kaart groter", onClick = toggle)
            .semantics {
                contentDescription = "Verdeling kaart en lijst"
                customActions = listOf(
                    CustomAccessibilityAction("Kaart groter") { onSet((mapFraction + 0.15f).coerceAtMost(MAX_MAP_FRACTION)); true },
                    CustomAccessibilityAction("Lijst groter") { onSet((mapFraction - 0.15f).coerceAtLeast(MIN_MAP_FRACTION)); true },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(width = 36.dp, height = 4.dp).background(MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), RoundedCornerShape(2.dp)))
    }
}

/** Tijdens het navigeren het routepunt waar je nu heen fietst: het eerste na wat je gefietst hebt. */
private fun nextPointId(ui: EditNodesUiState): Long? =
    if (ui.nav == null || ui.edit.locked <= 0) null else ui.edit.points.getOrNull(ui.edit.locked)

/**
 * De regels van de tijdlijn: de zelfgekozen knooppunten, met daartussen telkens één regel voor de
 * tussenpunten. Tijdens het navigeren begint de lijst bij "Je bent hier"; wat gefietst is ligt vast.
 */
private fun buildRows(state: EditState, nav: EditNavState?, refOf: (Long) -> String): List<TimelineRow> {
    val route = state.route
    val n = route.size
    val inserting = state.inserting
    val locked = state.locked.coerceAtMost(n)
    val before = state.anchorBeforeIndex
    val after = state.anchorAfterIndex
    val rows = ArrayList<TimelineRow>()
    // Tussenpunten tussen de twee buren worden bij invoegen opnieuw berekend: die gaan op in de plek.
    val replaced = ArrayList<String>()
    var slotAdded = false

    fun slot(): TimelineRow.Slot = if (inserting) {
        val sub = buildString {
            append("Tik een knooppunt op de kaart")
            if (replaced.isNotEmpty()) {
                append(" · vervangt ")
                append(if (replaced.size == 1) "tussenpunt " else "tussenpunten ")
                append(replaced.joinToString(", "))
            }
        }
        TimelineRow.Slot(inserting = true, title = "Tussenvoegen", sub = sub)
    } else {
        TimelineRow.Slot(
            inserting = false,
            title = if (n == 0) "Startknooppunt" else "Volgende bestemming",
            sub = if (n == 0) "Tik een knooppunt op de kaart" else "Tik een knooppunt op de kaart; wat ertussen ligt komt er vanzelf bij",
        )
    }

    // Vóór de start invoegen kan niet meer als je al onderweg bent.
    if (!inserting && n > 0 && locked == 0) rows.add(TimelineRow.BeforeStart)
    if (locked > 0) rows.add(TimelineRow.Here)
    // Het punt waar het komende stuk op aansluit: het laatste gefietste, of -1 aan het begin.
    var anchor = locked - 1
    var i = locked
    while (true) {
        var j = i
        while (j < n && route[j].auto) j++
        if (inserting && !slotAdded && anchor == before && j == after) {
            (i until j).mapTo(replaced) { refOf(route[it].id) }
            rows.add(slot())
            slotAdded = true
        } else if (anchor >= 0 && j < n) {
            val next = if (nav != null && locked > 0 && locked in i until j) route[locked].id else null
            rows.add(
                TimelineRow.Gap(
                    from = i,
                    points = (i until j).map { TimelineRow.Via(route[it].id, refOf(route[it].id)) },
                    insertAfter = if (inserting) null else anchor,
                    nextId = next,
                    nextSub = next?.let { id -> nextText(refOf(id), nav) },
                ),
            )
        }
        if (j >= n) break
        val ref = refOf(route[j].id)
        val next = nav != null && locked > 0 && j == locked
        val sub = when {
            next -> "Volgende" + (nextText(ref, nav)?.let { " · $it" } ?: "")
            j == 0 -> "Start"
            j == n - 1 -> "Einde"
            else -> null
        }
        rows.add(TimelineRow.Point(index = j, id = route[j].id, ref = ref, sub = sub, highlighted = state.lastAdded == j, next = next))
        anchor = j
        i = j + 1
    }
    if (!slotAdded) rows.add(slot())
    return rows
}

/** "over 600 m" als [ref] het knooppunt is waar de navigatie nu heen gaat. */
private fun nextText(ref: String, nav: EditNavState?): String? =
    if (nav != null && nav.nextRef == ref) "over ${formatDistance(nav.distanceToNext)}" else null

@Composable
private fun Timeline(
    state: EditState,
    nav: EditNavState?,
    refOf: (Long) -> String,
    onInsertAfter: (Int) -> Unit,
    onInsertAtStart: () -> Unit,
    onCancelInsert: () -> Unit,
    onRemove: (Int) -> Unit,
    onShow: (List<Long>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rows = remember(state, nav, refOf) { buildRows(state, nav, refOf) }
    val hereRow = rows.indexOfFirst { it is TimelineRow.Here }
    val first = rows.indexOfFirst { it !is TimelineRow.BeforeStart }
    val last = rows.indexOfLast { it !is TimelineRow.BeforeStart }
    val listState = rememberLazyListState()
    val slotIndex = rows.indexOfFirst { it is TimelineRow.Slot }
    // Net tussengevoegd (niet achteraan): dat punt in beeld houden, niet de plek onderaan.
    val insertedRow = state.lastAdded
        ?.takeIf { it < state.route.lastIndex }
        ?.let { i -> rows.indexOfFirst { it is TimelineRow.Point && it.index == i } }
        ?.takeIf { it >= 0 }
    // Tijdens het navigeren begint de lijst bij waar je bent; na iets achteraan zetten weer bij de plek onderaan.
    val target = insertedRow ?: if (hereRow >= 0 && !state.inserting && state.lastAdded == null) hereRow else slotIndex

    // Houd de plek van het volgende knooppunt (of het net tussengevoegde punt) in beeld.
    LaunchedEffect(target, state.points.size) {
        if (target < 0) return@LaunchedEffect
        val visible = listState.layoutInfo.visibleItemsInfo
        val viewportEnd = listState.layoutInfo.viewportEndOffset
        if (visible.none { it.index == target && it.offset >= 0 && it.offset + it.size <= viewportEnd }) {
            listState.animateScrollToItem((target - 2).coerceAtLeast(0))
        }
    }

    LazyColumn(modifier = modifier, state = listState, contentPadding = PaddingValues(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 16.dp)) {
        items(rows.size, key = { rows[it].key }) { k ->
            val lines = Lines(top = k in (first + 1)..last, bottom = k in first until last)
            when (val row = rows[k]) {
                TimelineRow.BeforeStart -> BeforeStartRow(onClick = onInsertAtStart)
                TimelineRow.Here -> HereRow(lines)
                is TimelineRow.Point -> PointRow(row, lines, onRemove = { onRemove(row.index) }, onShow = { onShow(listOf(row.id)) })
                is TimelineRow.Gap -> GapRow(
                    row,
                    lines,
                    onInsert = { row.insertAfter?.let(onInsertAfter) },
                    onShow = { onShow(row.points.map { it.id }) },
                )
                is TimelineRow.Slot -> SlotRow(row, lines, onCancel = onCancelInsert)
            }
        }
    }
}

/** Linkerkolom van 44dp met de verticale lijn van de tijdlijn. */
private fun Modifier.timelineLines(lines: Lines): Modifier = drawBehind {
    val x = 22.dp.toPx()
    val w = 2.dp.toPx()
    if (lines.top) drawLine(TimelineLine, Offset(x, 0f), Offset(x, size.height / 2), w)
    if (lines.bottom) drawLine(TimelineLine, Offset(x, size.height / 2), Offset(x, size.height), w)
}

@Composable
private fun BeforeStartRow(onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 12.dp)) {
        Icon(painterResource(R.drawable.ic_insert_above), contentDescription = null, tint = OnOrangeContainer, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("Invoegen vóór de start", color = OnOrangeContainer)
    }
}

@Composable
private fun PointRow(row: TimelineRow.Point, lines: Lines, onRemove: () -> Unit, onShow: () -> Unit) {
    val bg = if (row.highlighted) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    val primary = MaterialTheme.colorScheme.primary
    Row(
        Modifier.fillMaxWidth().height(52.dp).background(bg, RoundedCornerShape(14.dp)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).fillMaxHeight().clickable(onClickLabel = "Toon op kaart", onClick = onShow),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(44.dp).fillMaxHeight().timelineLines(lines), contentAlignment = Alignment.Center) {
                // Het volgende knooppunt zoals bij het navigeren: een wit bordje met groene rand.
                Box(
                    Modifier.size(36.dp)
                        .background(if (row.next) Color.White else primary, CircleShape)
                        .then(if (row.next) Modifier.border(3.dp, primary, CircleShape) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(row.ref, color = if (row.next) primary else MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Knooppunt ${row.ref}", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (row.sub != null) {
                    Text(
                        row.sub,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (row.next) primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (row.next) FontWeight.Medium else null,
                        maxLines = 1,
                    )
                }
            }
        }
        IconButton(onClick = onRemove) {
            Icon(
                painterResource(R.drawable.ic_delete),
                contentDescription = "Verwijder knooppunt ${row.ref}, stap ${row.index + 1}",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * De tussenpunten tussen twee knooppunten in één regel ("Via 21 87"), met rechts Tussenvoegen.
 * Tikken laat ze allemaal op de kaart zien.
 */
@Composable
private fun GapRow(row: TimelineRow.Gap, lines: Lines, onInsert: () -> Unit, onShow: () -> Unit) {
    val n = row.points.size
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val primary = MaterialTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
        val content = Modifier.weight(1f).fillMaxHeight()
        Row(
            if (n == 0) content else content.clickable(onClickLabel = "Toon op kaart", onClick = onShow).semantics(mergeDescendants = true) {
                contentDescription = (if (n == 1) "1 tussenpunt: " else "$n tussenpunten: ") + row.points.joinToString(", ") { it.ref }
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(44.dp).fillMaxHeight().timelineLines(lines), contentAlignment = Alignment.Center) {
                if (n > 0) {
                    Box(Modifier.size(12.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape).border(1.5.dp, primary, CircleShape))
                }
            }
            Spacer(Modifier.width(12.dp))
            if (n == 0) {
                Text("Geen tussenpunten", style = MaterialTheme.typography.bodyMedium, color = muted, modifier = Modifier.weight(1f))
            } else {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Via", style = MaterialTheme.typography.bodyMedium, color = muted)
                        Spacer(Modifier.width(4.dp))
                        ViaBadges(row.points, row.nextId, Modifier.weight(1f))
                    }
                    Text(
                        row.nextSub?.let { "Volgende ${row.points.first { p -> p.id == row.nextId }.ref} · $it" }
                            ?: if (n == 1) "1 tussenpunt" else "$n tussenpunten",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (row.nextSub != null) primary else muted,
                        fontWeight = if (row.nextSub != null) FontWeight.Medium else null,
                        maxLines = 1,
                    )
                }
            }
        }
        if (row.insertAfter != null) InsertButton(onClick = onInsert, modifier = Modifier.padding(start = 8.dp, end = 6.dp))
    }
}

/** De tussenpunten als kleine bolletjes, zoals op de kaart; wat niet past wordt "+3". */
@Composable
private fun ViaBadges(points: List<TimelineRow.Via>, nextId: Long?, modifier: Modifier = Modifier) {
    SubcomposeLayout(modifier) { constraints ->
        val gap = 4.dp.roundToPx()
        val free = constraints.copy(minWidth = 0, minHeight = 0)
        val badges = subcompose("bolletjes") { points.forEach { ViaBadge(it.ref, next = it.id == nextId) } }.map { it.measure(free) }
        val total = badges.sumOf { it.width } + gap * (badges.size - 1).coerceAtLeast(0)
        var shown = badges.size
        var more: Placeable? = null
        if (total > constraints.maxWidth) {
            // Zoveel bolletjes als passen naast een "+N".
            val room = constraints.maxWidth - subcompose("ruimte") { ViaMore(points.size) }.single().measure(free).width - gap
            var used = 0
            shown = 0
            while (shown < badges.size && used + badges[shown].width <= room) {
                used += badges[shown].width + gap
                shown++
            }
            more = subcompose("meer") { ViaMore(points.size - shown) }.single().measure(free)
        }
        val visible = badges.take(shown) + listOfNotNull(more)
        val height = visible.maxOfOrNull { it.height } ?: 0
        layout(constraints.maxWidth, height) {
            var x = 0
            visible.forEach {
                it.placeRelative(x, (height - it.height) / 2)
                x += it.width + gap
            }
        }
    }
}

@Composable
private fun ViaBadge(ref: String, next: Boolean) {
    val primary = MaterialTheme.colorScheme.primary
    Box(
        Modifier.height(20.dp).widthIn(min = 22.dp)
            .background(if (next) Color.White else MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(10.dp))
            .border(if (next) 2.dp else 1.5.dp, primary, RoundedCornerShape(10.dp))
            .padding(horizontal = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(ref, color = if (next) primary else MaterialTheme.colorScheme.onPrimaryContainer, fontSize = 11.sp, lineHeight = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun ViaMore(count: Int) {
    Text("+$count", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
}

/** Oranje knop: het volgende knooppunt hier tussenvoegen. */
@Composable
private fun InsertButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = OrangeContainer,
        border = BorderStroke(1.dp, Orange.copy(alpha = 0.35f)),
        modifier = modifier.height(36.dp),
    ) {
        Row(
            Modifier.padding(start = 8.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(painterResource(R.drawable.ic_insert_below), contentDescription = null, tint = OnOrangeContainer, modifier = Modifier.size(16.dp))
            Text("Tussenvoegen", style = MaterialTheme.typography.labelMedium, color = OnOrangeContainer, maxLines = 1)
        }
    }
}

/** "Je bent hier": de eerste regel tijdens het navigeren. */
@Composable
private fun HereRow(lines: Lines) {
    val ink = MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(44.dp).fillMaxHeight().timelineLines(lines), contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(18.dp).background(Color.White, CircleShape).border(1.dp, ink.copy(alpha = 0.25f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(10.dp).background(ink, CircleShape))
            }
        }
        Spacer(Modifier.width(12.dp))
        Text("Je bent hier", style = MaterialTheme.typography.labelLarge, color = ink)
    }
}

/** Tijdens het navigeren op de kaart: het volgende knooppunt en hoe ver het nog is. */
@Composable
private fun NextNodeChip(ref: String, distance: Double) {
    val primary = MaterialTheme.colorScheme.primary
    Surface(shape = RoundedCornerShape(20.dp), color = primary, shadowElevation = 3.dp) {
        Row(
            Modifier.heightIn(min = 44.dp).padding(start = 8.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.size(30.dp).background(Color.White, CircleShape), contentAlignment = Alignment.Center) {
                Text(ref, color = primary, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
            }
            Column {
                Text("Volgende knooppunt", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f))
                Text("over ${formatDistance(distance)}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimary)
            }
        }
    }
}

@Composable
private fun SlotRow(row: TimelineRow.Slot, lines: Lines, onCancel: () -> Unit) {
    val accent = if (row.inserting) Orange else TimelineLine
    val ink = if (row.inserting) OnOrangeContainer else MaterialTheme.colorScheme.primary
    val surface = MaterialTheme.colorScheme.surface
    Box(Modifier.fillMaxWidth().height(68.dp).timelineLines(lines)) {
        Row(
            Modifier
                .fillMaxSize()
                .padding(vertical = 4.dp)
                .background(if (row.inserting) OrangeContainer else surface, RoundedCornerShape(14.dp))
                .drawBehind {
                    drawRoundRect(
                        accent,
                        cornerRadius = CornerRadius(14.dp.toPx()),
                        style = Stroke(width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))),
                    )
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(44.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.size(36.dp).background(surface, CircleShape).drawBehind {
                        drawCircle(
                            if (row.inserting) Orange else TimelineLine,
                            radius = size.minDimension / 2 - 1.dp.toPx(),
                            style = Stroke(width = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))),
                        )
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(R.drawable.ic_add), contentDescription = null, tint = ink, modifier = Modifier.size(16.dp))
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(row.title, style = MaterialTheme.typography.labelLarge, color = ink)
                Text(row.sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (row.inserting) {
                TextButton(onClick = onCancel) { Text("Annuleren", color = OnOrangeContainer) }
            }
        }
    }
}
