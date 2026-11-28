package nl.fietsknooppunt.ui.edit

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
import nl.fietsknooppunt.R
import nl.fietsknooppunt.app
import nl.fietsknooppunt.data.AppSettings
import nl.fietsknooppunt.navigation.formatDistance
import nl.fietsknooppunt.ui.map.MapCompass
import nl.fietsknooppunt.ui.theme.Orange
import nl.fietsknooppunt.ui.theme.OrangeContainer
import nl.fietsknooppunt.ui.theme.OnOrangeContainer
import nl.fietsknooppunt.ui.theme.TimelineLine

/** Een regel in de tijdlijn onder de kaart. */
private sealed interface TimelineRow {
    val key: String

    /** Knop boven de lijst: tussenvoegen vóór het eerste knooppunt. */
    data object BeforeStart : TimelineRow { override val key = "voor-start" }

    /**
     * @param auto automatisch ingevuld tussenpunt in plaats van zelf gekozen.
     * @param canInsertAfter toon "Hierna invoegen" (zelfgekozen punt, niet het laatste, en niet al aan het tussenvoegen).
     * @param passed tijdens het navigeren al gefietst: grijs en vast.
     * @param next tijdens het navigeren het volgende knooppunt.
     */
    data class Point(
        val index: Int,
        val id: Long,
        val ref: String,
        val sub: String?,
        val highlighted: Boolean,
        val auto: Boolean,
        val canInsertAfter: Boolean,
        val passed: Boolean = false,
        val next: Boolean = false,
    ) : TimelineRow {
        override val key = "p$index"
    }

    /**
     * Tijdens het navigeren: de grens tussen wat je gefietst hebt en wat er komt.
     * @param insertAfter tussenvoegen direct na het laatste gefietste punt (null: kan nu niet).
     */
    data class Here(val insertAfter: Int?) : TimelineRow {
        override val key = "hier"
    }

    /** De plek waar het volgende knooppunt komt: achteraan (groen) of tussengevoegd (oranje). */
    data class Slot(val inserting: Boolean, val title: String, val sub: String) : TimelineRow {
        override val key = "plek"
    }
}

/** Welke helften van de tijdlijnlijn getekend worden, en of ze bij het gefietste deel horen (grijs). */
private data class Lines(val top: Boolean, val bottom: Boolean, val passedTop: Boolean = false, val passedBottom: Boolean = false)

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
                            expanded = settings.legendExpanded.collectAsStateWithLifecycle().value,
                            onExpandedChange = settings::setLegendExpanded,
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
                        val km = remember(network, ui.edit.points) { Math.round(network.routeLength(ui.edit.points) / 1000.0) }
                        val title = buildString {
                            append("Route · $n ${if (n == 1) "knooppunt" else "knooppunten"}")
                            if (n >= 2) append(" · $km km")
                        }
                        Text(title, style = MaterialTheme.typography.titleSmall)
                        val manual = ui.edit.route.count { !it.auto }
                        val hint = when {
                            ui.edit.inserting -> "Tik een knooppunt op de kaart; het komt op de oranje plek."
                            ui.edit.locked > 0 -> "Wat je al gefietst hebt ligt vast. Nieuwe knooppunten komen achteraan; " +
                                "ergens tussen? Tik op Hier invoegen of Hierna invoegen."
                            n == 0 -> "Tik op de kaart het knooppunt waar je begint."
                            manual < 2 -> "Tik nu je bestemming, of een knooppunt waar je langs wilt. " +
                                "De knooppunten ertussen vult de app zelf in."
                            else -> "Nieuwe knooppunten komen achteraan. Ergens tussen? Tik op Hierna invoegen."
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
                        onShow = { id -> network[id]?.let { focus = FocusRequest(it) } },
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
                        if (edit.points.isEmpty()) "Tik je startknooppunt" else "Tik waar je heen wilt",
                        style = MaterialTheme.typography.labelLarge,
                        color = OnOrangeContainer,
                    )
                    Text(
                        if (edit.points.isEmpty()) "Zoek een plaats met het vergrootglas, of zoom in" else "De knooppunten ertussen vult de app zelf in",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF56635B),
                    )
                }
            }
        }
    }
}

/**
 * Legenda van de kaart. Uitgeklapt bij het eerste gebruik; ingeklapt blijft er een knopje over
 * (de keuze wordt onthouden). Uitgezoomd staat er altijd bij dat een tik op de kaart inzoomt.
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

private fun buildRows(state: EditState, nav: EditNavState?, refOf: (Long) -> String): List<TimelineRow> {
    val route = state.route
    val n = route.size
    val inserting = state.inserting
    val locked = state.locked.coerceAtMost(n)
    val before = state.anchorBeforeIndex
    val after = state.anchorAfterIndex
    val lastManual = route.indexOfLast { !it.auto }
    val rows = ArrayList<TimelineRow>()
    // Tussenpunten tussen de twee buren worden bij invoegen opnieuw berekend: die gaan op in de plek.
    val replaced = ArrayList<String>()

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
    val here = TimelineRow.Here(insertAfter = if (!inserting && locked < n) locked - 1 else null)
    for (i in 0 until n) {
        if (locked > 0 && i == locked) rows.add(here)
        if (inserting && i == after) rows.add(slot())
        val p = route[i]
        if (inserting && p.auto && i in (before + 1) until after) {
            replaced.add(refOf(p.id))
            continue
        }
        val ref = refOf(p.id)
        val passed = i < locked
        val next = nav != null && locked > 0 && i == locked
        val sub = when {
            passed && i == 0 -> "Start · gehad"
            passed -> "Gehad"
            next && nav != null && nav.nextRef == ref -> "Volgende · over ${formatDistance(nav.distanceToNext)}"
            next -> "Volgende"
            i == 0 -> "Start"
            i == n - 1 -> "Einde"
            p.auto -> "Tussenpunt"
            else -> null
        }
        rows.add(
            TimelineRow.Point(
                index = i,
                id = p.id,
                ref = ref,
                sub = sub,
                highlighted = state.lastAdded == i,
                auto = p.auto,
                canInsertAfter = !inserting && !p.auto && i < lastManual && !passed,
                passed = passed,
                next = next,
            ),
        )
    }
    // Alles gefietst (bij het laatste knooppunt): de grens staat onderaan.
    if (locked > 0 && locked == n) rows.add(here)
    if (!inserting || after >= n) rows.add(slot())
    return rows
}

@Composable
private fun Timeline(
    state: EditState,
    nav: EditNavState?,
    refOf: (Long) -> String,
    onInsertAfter: (Int) -> Unit,
    onInsertAtStart: () -> Unit,
    onCancelInsert: () -> Unit,
    onRemove: (Int) -> Unit,
    onShow: (Long) -> Unit,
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
            val lines = Lines(
                top = k in (first + 1)..last,
                bottom = k in first until last,
                passedTop = k <= hereRow,
                passedBottom = k < hereRow,
            )
            when (val row = rows[k]) {
                TimelineRow.BeforeStart -> BeforeStartRow(onClick = onInsertAtStart)
                is TimelineRow.Here -> HereRow(row, lines, onInsert = { row.insertAfter?.let(onInsertAfter) })
                is TimelineRow.Point -> PointRow(
                    row,
                    lines,
                    onInsertAfter = { onInsertAfter(row.index) },
                    onRemove = { onRemove(row.index) },
                    onShow = { onShow(row.id) },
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
    if (lines.top) drawLine(if (lines.passedTop) PassedLine else TimelineLine, Offset(x, 0f), Offset(x, size.height / 2), w)
    if (lines.bottom) drawLine(if (lines.passedBottom) PassedLine else TimelineLine, Offset(x, size.height / 2), Offset(x, size.height), w)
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
private fun PointRow(row: TimelineRow.Point, lines: Lines, onInsertAfter: () -> Unit, onRemove: () -> Unit, onShow: () -> Unit) {
    val bg = if (row.highlighted) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    Row(
        Modifier.fillMaxWidth().height(if (row.auto) 44.dp else 52.dp).background(bg, RoundedCornerShape(14.dp)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).fillMaxHeight().clickable(onClickLabel = "Toon op kaart", onClick = onShow),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(44.dp).fillMaxHeight().timelineLines(lines), contentAlignment = Alignment.Center) {
                val primary = MaterialTheme.colorScheme.primary
                if (row.passed || row.next) {
                    // Zoals bij het navigeren: gefietst grijs, het volgende een wit bordje met groene rand.
                    val size = if (row.auto) 28.dp else 36.dp
                    Box(
                        Modifier.size(size)
                            .background(if (row.passed) PassedGrey else Color.White, CircleShape)
                            .then(if (row.next) Modifier.border(3.dp, primary, CircleShape) else Modifier),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            row.ref,
                            color = if (row.passed) Color.White else primary,
                            fontWeight = FontWeight.Bold,
                            fontSize = if (row.auto) 12.sp else 15.sp,
                        )
                    }
                } else if (row.auto) {
                    // Automatisch tussenpunt: kleiner en licht, zodat de zelfgekozen punten opvallen.
                    Box(
                        Modifier.size(28.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
                            .border(1.5.dp, MaterialTheme.colorScheme.primary, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(row.ref, color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                } else {
                    Box(
                        Modifier.size(36.dp).background(MaterialTheme.colorScheme.primary, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(row.ref, color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "Knooppunt ${row.ref}",
                    style = if (row.auto || row.passed) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.titleMedium,
                    color = if (row.auto || row.passed) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (row.sub != null) {
                    Text(
                        row.sub,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (row.next) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (row.next) FontWeight.Medium else null,
                        maxLines = 1,
                    )
                }
            }
        }
        if (row.canInsertAfter) {
            Surface(
                onClick = onInsertAfter,
                shape = RoundedCornerShape(18.dp),
                color = OrangeContainer,
                border = BorderStroke(1.dp, Orange.copy(alpha = 0.35f)),
                modifier = Modifier.height(36.dp).semantics { contentDescription = "Hierna invoegen, na knooppunt ${row.ref}" },
            ) {
                Row(
                    Modifier.padding(start = 8.dp, end = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_insert_below), contentDescription = null, tint = OnOrangeContainer, modifier = Modifier.size(16.dp))
                    Text("Hierna invoegen", style = MaterialTheme.typography.labelMedium, color = OnOrangeContainer, maxLines = 1)
                }
            }
        }
        if (row.passed) {
            // Gefietst: daar valt niets meer aan te veranderen.
        } else if (row.auto) {
            // Een tussenpunt verwijderen betekent: eromheen fietsen. Daarom een ander knopje dan de prullenbak.
            Surface(
                onClick = onRemove,
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.padding(end = 6.dp).height(36.dp)
                    .semantics { contentDescription = "Vermijd knooppunt ${row.ref}: route loopt eromheen" },
            ) {
                Row(
                    Modifier.padding(start = 8.dp, end = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        painterResource(R.drawable.ic_avoid),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                    Text("Vermijden", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
        } else {
            IconButton(onClick = onRemove) {
                Icon(
                    painterResource(R.drawable.ic_delete),
                    contentDescription = "Verwijder knooppunt ${row.ref}, stap ${row.index + 1}",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** "Je bent hier" tussen gefietst en komend, met tussenvoegen direct na het laatste gefietste punt. */
@Composable
private fun HereRow(row: TimelineRow.Here, lines: Lines, onInsert: () -> Unit) {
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
        Text("Je bent hier", style = MaterialTheme.typography.labelLarge, color = ink, modifier = Modifier.weight(1f))
        if (row.insertAfter != null) {
            Surface(
                onClick = onInsert,
                shape = RoundedCornerShape(18.dp),
                color = OrangeContainer,
                border = BorderStroke(1.dp, Orange.copy(alpha = 0.35f)),
                modifier = Modifier.padding(end = 6.dp).height(36.dp)
                    .semantics { contentDescription = "Hier invoegen, vóór het volgende knooppunt" },
            ) {
                Row(
                    Modifier.padding(start = 8.dp, end = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_insert_below), contentDescription = null, tint = OnOrangeContainer, modifier = Modifier.size(16.dp))
                    Text("Hier invoegen", style = MaterialTheme.typography.labelMedium, color = OnOrangeContainer, maxLines = 1)
                }
            }
        }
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

/** Gefietst, zoals bij het navigeren. */
private val PassedGrey = Color(0xFF9AA59F)
/** De tijdlijnlijn langs wat je gefietst hebt. */
private val PassedLine = Color(0xFFC3CAC5)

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
