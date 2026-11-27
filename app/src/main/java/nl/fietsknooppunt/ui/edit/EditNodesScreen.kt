package nl.fietsknooppunt.ui.edit

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import nl.fietsknooppunt.R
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
     */
    data class Point(
        val index: Int,
        val id: Long,
        val ref: String,
        val sub: String?,
        val highlighted: Boolean,
        val auto: Boolean,
        val canInsertAfter: Boolean,
    ) : TimelineRow {
        override val key = "p$index"
    }

    /** De plek waar het volgende knooppunt komt: achteraan (groen) of tussengevoegd (oranje). */
    data class Slot(val inserting: Boolean, val title: String, val sub: String) : TimelineRow {
        override val key = "plek"
    }
}

private data class Lines(val top: Boolean, val bottom: Boolean)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditNodesScreen(viewModel: EditNodesViewModel, onBack: () -> Unit) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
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
                        IconButton(onClick = onBack) {
                            Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Terug")
                        }
                    },
                    title = {
                        Column {
                            Text("Knooppunten", style = MaterialTheme.typography.titleLarge)
                            Text(
                                ui.routeName,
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
                        TextButton(onClick = onBack) { Text("Klaar") }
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
            Column(Modifier.fillMaxSize().padding(padding)) {
                Box(Modifier.fillMaxWidth().weight(0.55f).clipToBounds()) {
                    KnooppuntMap(
                        network = network,
                        state = ui.edit,
                        onTap = viewModel::onKnooppuntTapped,
                        onZoomChanged = { zoom = it },
                        onCenterChanged = viewModel::onMapCenter,
                        focus = focus,
                        pin = ui.pin,
                        onPinTap = viewModel::clearPin,
                        locate = locate,
                        onLocateMessage = showMessage,
                        onOrientation = { mapOrientation = it },
                        northUpRequest = northUpRequest,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Column(
                        Modifier.align(Alignment.TopStart).fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                            InstructionBanner(
                                edit = ui.edit,
                                place = viewModel.insertPlace(ui.edit),
                                onCancel = viewModel::cancelInsert,
                                modifier = Modifier.weight(1f),
                            )
                            // Alleen als de kaart gedraaid is: tikken zet noord weer boven.
                            if (mapOrientation != 0f) {
                                MapCompass(
                                    orientation = mapOrientation,
                                    label = "Kaart met noord boven",
                                    onClick = { northUpRequest++ },
                                )
                            }
                        }
                        MapLegend(zoomedOut = zoom < EditMapLayers.MIN_ZOOM_NETWORK)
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
                Column(Modifier.fillMaxWidth().weight(0.45f).background(MaterialTheme.colorScheme.surface)) {
                    // Titel en hint onder elkaar: naast elkaar passen ze niet bij lange routes ("34 knooppunten · 75 km").
                    Column(
                        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp),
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
                            n == 0 -> "Tik een knooppunt op de kaart om te beginnen."
                            manual < 2 -> "Nieuwe knooppunten komen achteraan."
                            else -> "Nieuwe knooppunten komen achteraan. Ergens tussen? Tik op Hierna invoegen."
                        }
                        Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Timeline(
                        state = ui.edit,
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
                Text(
                    if (edit.points.isEmpty()) "Tik een knooppunt om te beginnen" else "Tik een knooppunt · komt achteraan",
                    style = MaterialTheme.typography.labelLarge,
                    color = OnOrangeContainer,
                )
            }
        }
    }
}

@Composable
private fun MapLegend(zoomedOut: Boolean, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, shape = RoundedCornerShape(16.dp), color = Color.White.copy(alpha = 0.94f), shadowElevation = 2.dp) {
        if (zoomedOut) {
            Text(
                "Zoom in om knooppunten te zien",
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelMedium,
                color = Color(0xFF17211B),
            )
        } else {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LegendItem("In route") { Box(Modifier.size(12.dp).background(MaterialTheme.colorScheme.primary, CircleShape)) }
                LegendItem("Tussenpunt") {
                    Box(
                        Modifier.size(12.dp).background(EditMapLayers.AUTO_FILL_COLOR, CircleShape)
                            .border(1.5.dp, MaterialTheme.colorScheme.primary, CircleShape)
                    )
                }
            }
        }
    }
}

@Composable
private fun LegendItem(label: String, dot: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        dot()
        Text(label, style = MaterialTheme.typography.labelMedium, color = Color(0xFF17211B))
    }
}

private fun buildRows(state: EditState, refOf: (Long) -> String): List<TimelineRow> {
    val route = state.route
    val n = route.size
    val inserting = state.inserting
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
            title = if (n == 0) "Eerste knooppunt" else "Volgende knooppunt komt hier",
            sub = "Tik een knooppunt op de kaart",
        )
    }

    if (!inserting && n > 0) rows.add(TimelineRow.BeforeStart)
    for (i in 0 until n) {
        if (inserting && i == after) rows.add(slot())
        val p = route[i]
        if (inserting && p.auto && i in (before + 1) until after) {
            replaced.add(refOf(p.id))
            continue
        }
        val sub = when {
            i == 0 -> "Start"
            i == n - 1 -> "Einde"
            p.auto -> "Tussenpunt"
            else -> null
        }
        rows.add(
            TimelineRow.Point(
                index = i,
                id = p.id,
                ref = refOf(p.id),
                sub = sub,
                highlighted = state.lastAdded == i,
                auto = p.auto,
                canInsertAfter = !inserting && !p.auto && i < lastManual,
            ),
        )
    }
    if (!inserting || after >= n) rows.add(slot())
    return rows
}

@Composable
private fun Timeline(
    state: EditState,
    refOf: (Long) -> String,
    onInsertAfter: (Int) -> Unit,
    onInsertAtStart: () -> Unit,
    onCancelInsert: () -> Unit,
    onRemove: (Int) -> Unit,
    onShow: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rows = remember(state, refOf) { buildRows(state, refOf) }
    val first = rows.indexOfFirst { it !is TimelineRow.BeforeStart }
    val last = rows.indexOfLast { it !is TimelineRow.BeforeStart }
    val listState = rememberLazyListState()
    val slotIndex = rows.indexOfFirst { it is TimelineRow.Slot }

    // Houd de plek van het volgende knooppunt in beeld.
    LaunchedEffect(slotIndex, state.points.size) {
        if (slotIndex < 0) return@LaunchedEffect
        val visible = listState.layoutInfo.visibleItemsInfo
        val viewportEnd = listState.layoutInfo.viewportEndOffset
        if (visible.none { it.index == slotIndex && it.offset >= 0 && it.offset + it.size <= viewportEnd }) {
            listState.animateScrollToItem((slotIndex - 2).coerceAtLeast(0))
        }
    }

    LazyColumn(modifier = modifier, state = listState, contentPadding = PaddingValues(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 16.dp)) {
        items(rows.size, key = { rows[it].key }) { k ->
            val lines = Lines(top = k in (first + 1)..last, bottom = k in first until last)
            when (val row = rows[k]) {
                TimelineRow.BeforeStart -> BeforeStartRow(onClick = onInsertAtStart)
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
                if (row.auto) {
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
                    style = if (row.auto) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.titleMedium,
                    color = if (row.auto) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (row.sub != null) {
                    Text(row.sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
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
        IconButton(onClick = onRemove) {
            Icon(
                painterResource(R.drawable.ic_delete),
                contentDescription = if (row.auto) {
                    "Vermijd knooppunt ${row.ref}, stap ${row.index + 1}"
                } else {
                    "Verwijder knooppunt ${row.ref}, stap ${row.index + 1}"
                },
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
