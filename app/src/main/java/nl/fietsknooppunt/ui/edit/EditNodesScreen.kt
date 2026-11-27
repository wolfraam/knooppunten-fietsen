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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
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
    data class Gap(val index: Int, val label: String) : TimelineRow { override val key = "gap$index" }
    /** [auto]: automatisch ingevuld tussenpunt in plaats van zelf gekozen. */
    data class Point(
        val index: Int,
        val id: Long,
        val ref: String,
        val sub: String,
        val highlighted: Boolean,
        val auto: Boolean,
    ) : TimelineRow {
        override val key = "p$index"
    }
    data class Marker(val text: String, val atEnd: Boolean) : TimelineRow { override val key = "marker" }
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
                        onRouteTap = viewModel::setInsertPosition,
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
                    // Alleen als de kaart gedraaid is: tikken zet noord weer boven.
                    if (mapOrientation != 0f) {
                        MapCompass(
                            orientation = mapOrientation,
                            label = "Kaart met noord boven",
                            onClick = { northUpRequest++ },
                            modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
                        )
                    }
                    MapLegend(
                        zoomedOut = zoom < EditMapLayers.MIN_ZOOM_NETWORK,
                        modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
                    )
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
                        Text(
                            "Tik op + of op de routelijn",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Timeline(
                        state = ui.edit,
                        refOf = viewModel::refOf,
                        onPick = viewModel::setInsertPosition,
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
    val points = state.points
    val n = points.size
    val pos = state.position
    val rows = ArrayList<TimelineRow>()
    for (i in 0..n) {
        if (i == pos) {
            val text = when {
                n == 0 -> "Eerste knooppunt van de route"
                pos == n -> "Komt aan het einde, na ${refOf(points[n - 1])}"
                pos == 0 -> "Komt aan het begin, vóór ${refOf(points[0])}"
                else -> "Komt tussen ${refOf(points[pos - 1])} en ${refOf(points[pos])}"
            }
            rows.add(TimelineRow.Marker(text, atEnd = pos == n))
        } else {
            val label = when (i) {
                0 -> "Invoegen vóór ${refOf(points[0])}"
                n -> "Toevoegen aan het einde"
                else -> "Invoegen tussen ${refOf(points[i - 1])} en ${refOf(points[i])}"
            }
            rows.add(TimelineRow.Gap(i, label))
        }
        if (i < n) {
            val auto = state.route[i].auto
            val sub = when {
                i == 0 -> "Start"
                i == n - 1 -> "Einde"
                auto -> "Automatisch"
                else -> "Stap ${i + 1}"
            }
            rows.add(TimelineRow.Point(i, points[i], refOf(points[i]), sub, highlighted = state.lastAdded == i, auto = auto))
        }
    }
    return rows
}

@Composable
private fun Timeline(
    state: EditState,
    refOf: (Long) -> String,
    onPick: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    onShow: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rows = remember(state, refOf) { buildRows(state, refOf) }
    val first = rows.indexOfFirst { it !is TimelineRow.Gap }
    val last = rows.indexOfLast { it !is TimelineRow.Gap }
    val listState = rememberLazyListState()
    val markerIndex = rows.indexOfFirst { it is TimelineRow.Marker }

    // Houd de invoegpositie in beeld.
    LaunchedEffect(markerIndex, state.points.size) {
        if (markerIndex < 0) return@LaunchedEffect
        val visible = listState.layoutInfo.visibleItemsInfo
        if (visible.none { it.index == markerIndex && it.offset >= 0 }) {
            listState.animateScrollToItem((markerIndex - 2).coerceAtLeast(0))
        }
    }

    LazyColumn(modifier = modifier, state = listState, contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp)) {
        items(rows.size, key = { rows[it].key }) { k ->
            val lines = Lines(top = k in (first + 1)..last, bottom = k in first until last)
            when (val row = rows[k]) {
                is TimelineRow.Gap -> GapRow(row, lines, onClick = { onPick(row.index) })
                is TimelineRow.Point -> PointRow(row, lines, onRemove = { onRemove(row.index) }, onShow = { onShow(row.id) })
                is TimelineRow.Marker -> MarkerRow(row, lines, onToEnd = { onPick(state.points.size) })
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
private fun GapRow(row: TimelineRow.Gap, lines: Lines, onClick: () -> Unit) {
    Box(
        Modifier
            .width(44.dp)
            .height(36.dp)
            .timelineLines(lines)
            .clickable(onClickLabel = row.label, onClick = onClick)
            .semantics { contentDescription = row.label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(24.dp).background(MaterialTheme.colorScheme.surface, CircleShape)
                .border(1.5.dp, MaterialTheme.colorScheme.primary, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_add), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
        }
    }
}

@Composable
private fun PointRow(row: TimelineRow.Point, lines: Lines, onRemove: () -> Unit, onShow: () -> Unit) {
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
            Text(
                "Knooppunt ${row.ref}",
                style = if (row.auto) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.titleMedium,
                color = if (row.auto) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
            )
            Spacer(Modifier.width(8.dp))
            Text(row.sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
private fun MarkerRow(row: TimelineRow.Marker, lines: Lines, onToEnd: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(44.dp).fillMaxHeight().timelineLines(lines), contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(36.dp).background(MaterialTheme.colorScheme.surface, CircleShape)
                    .drawBehind {
                        drawCircle(
                            Orange,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(
                                width = 2.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())),
                            ),
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_add), contentDescription = null, tint = Orange, modifier = Modifier.size(16.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Surface(
            modifier = Modifier.weight(1f).padding(vertical = 6.dp),
            shape = RoundedCornerShape(14.dp),
            color = OrangeContainer,
            border = BorderStroke(1.5.dp, Orange),
        ) {
            Row(Modifier.padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                    Text("Tik een knooppunt op de kaart", style = MaterialTheme.typography.labelLarge, color = OnOrangeContainer)
                    Text(row.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!row.atEnd) {
                    TextButton(onClick = onToEnd) { Text("Naar einde", color = OnOrangeContainer) }
                }
            }
        }
    }
}
