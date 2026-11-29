package io.github.wolfraam.knooppunten.ui.route

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import io.github.wolfraam.knooppunten.R
import io.github.wolfraam.knooppunten.app
import io.github.wolfraam.knooppunten.data.KnooppuntRepository
import io.github.wolfraam.knooppunten.data.RouteDao
import io.github.wolfraam.knooppunten.navigation.RouteTrack
import io.github.wolfraam.knooppunten.navigation.formatDistance
import io.github.wolfraam.knooppunten.offline.OfflineMap
import io.github.wolfraam.knooppunten.offline.OfflineMaps
import io.github.wolfraam.knooppunten.ui.map.DarkStatusBarIcons
import io.github.wolfraam.knooppunten.ui.map.MapAttribution
import io.github.wolfraam.knooppunten.ui.routes.OfflineState
import io.github.wolfraam.knooppunten.ui.routes.formatMegabytes
import io.github.wolfraam.knooppunten.ui.routes.offlineState
import io.github.wolfraam.knooppunten.ui.routes.rememberGpxExport
import io.github.wolfraam.knooppunten.ui.routes.rememberNavigateStarter
import io.github.wolfraam.knooppunten.ui.routes.rememberOfflineMapDownload
import io.github.wolfraam.knooppunten.ui.theme.OnOrangeContainer
import io.github.wolfraam.knooppunten.ui.theme.Orange
import io.github.wolfraam.knooppunten.ui.theme.OrangeContainer
import io.github.wolfraam.knooppunten.ui.theme.TimelineLine
import java.util.Locale

/** Een knooppunt op de route; [along] in meters vanaf de start, null zolang het netwerk laadt. */
data class RouteStop(val ref: String, val along: Double?)

/**
 * [length] in meters over de weg; null zolang het netwerk laadt of zonder knooppunten.
 * [mapBytes] is de geschatte grootte van de offline kaart; [nodesKey] zie [OfflineMaps.nodesKey].
 */
data class RouteDetail(
    val id: Long,
    val name: String,
    /** De naam volgt de route (de gebruiker heeft hem niet zelf gekozen). */
    val autoName: Boolean,
    /** Verandert als de route verandert; voor het kaartje. */
    val version: String,
    val track: RouteTrack?,
    val refs: List<String>,
    /** De knooppunten zoals het traject ze passeert, met de afstand vanaf de start. */
    val stops: List<RouteStop>,
    val length: Double?,
    val mapBytes: Long?,
    val nodesKey: String,
)

class RouteDetailViewModel(
    private val routeId: Long,
    private val dao: RouteDao,
    knooppunten: KnooppuntRepository,
    private val offlineMaps: OfflineMaps,
) : ViewModel() {
    /** `null` zolang er geladen wordt of als de route niet (meer) bestaat. */
    val route: StateFlow<RouteDetail?> =
        combine(dao.observe(routeId), flow { emit(null); emit(knooppunten.network()) }) { route, network ->
            route?.let { r ->
                val track = network?.let { RouteTrack.build(it, r.nodeIds) }
                val refs = r.nodeIds.map { network?.get(it)?.ref ?: "…" }
                RouteDetail(
                    id = r.id,
                    name = r.name,
                    autoName = r.autoName,
                    version = "${r.id}-${r.updatedAt}",
                    track = track,
                    refs = refs,
                    stops = track?.let { t -> t.knooppunten.mapIndexed { i, k -> RouteStop(k.ref, t.nodeAlong[i]) } }
                        ?: refs.map { RouteStop(it, null) },
                    length = track?.length,
                    mapBytes = track?.let { offlineMaps.estimate(it) },
                    nodesKey = OfflineMaps.nodesKey(r.nodeIds),
                )
            }
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Offline kaart van deze route, als die er is (of downloadt). */
    val offline: StateFlow<OfflineMap?> = offlineMaps.maps.map { it[routeId] }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), offlineMaps.maps.value[routeId])

    fun deleteOfflineMap() = offlineMaps.delete(routeId)

    fun rename(name: String) {
        viewModelScope.launch { dao.rename(routeId, name.trim()) }
    }

    fun delete(onDone: () -> Unit) {
        offlineMaps.delete(routeId)
        viewModelScope.launch {
            dao.delete(routeId)
            onDone()
        }
    }
}

/** Hoogte van de kaart bovenaan, inclusief het stuk onder de statusbalk en onder het paneel. */
private val MAP_HEIGHT = 300.dp
/** Zoveel schuift het paneel over de onderkant van de kaart. */
private val SHEET_OVERLAP = 24.dp
/** Hoogte van de balk met de terugknop onder de statusbalk (knop van 48 dp met 12 dp eromheen). */
private val TOP_BAR_HEIGHT = 72.dp

/**
 * Routescherm: grote kaart bovenaan, daaroverheen een paneel met naam, Navigeren, de knooppunten
 * (ingeklapt als samenvatting, uitgeklapt als tijdlijn) en uitklapbare rijen voor de offline kaart
 * en het GPX-bestand.
 */
@Composable
fun RouteDetailScreen(
    viewModel: RouteDetailViewModel,
    onBack: () -> Unit,
    onEditNodes: () -> Unit,
    onNavigate: () -> Unit,
) {
    val route by viewModel.route.collectAsStateWithLifecycle()
    val offline by viewModel.offline.collectAsStateWithLifecycle()
    var confirmDelete by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var nodesOpen by rememberSaveable { mutableStateOf(false) }
    var offlineOpen by rememberSaveable { mutableStateOf(false) }
    var gpxOpen by rememberSaveable { mutableStateOf(false) }
    val gpx = rememberGpxExport()
    val download = rememberOfflineMapDownload()
    val navigate = rememberNavigateStarter { onNavigate() }
    val scroll = rememberScrollState()
    val background = MaterialTheme.colorScheme.background

    Box(Modifier.fillMaxSize().background(background)) {
        val r = route
        if (r != null) {
            val state = offlineState(offline, r.nodesKey)
            Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                Box {
                    RouteMap(r, onClick = onEditNodes)
                    Surface(
                        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                        color = background,
                        modifier = Modifier.fillMaxWidth().padding(top = MAP_HEIGHT - SHEET_OVERLAP),
                    ) {
                        Column(Modifier.navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    r.name,
                                    style = MaterialTheme.typography.headlineSmall,
                                    modifier = Modifier.weight(1f).semantics { heading() },
                                )
                                IconButton(onClick = { renaming = true }) {
                                    Icon(
                                        painterResource(R.drawable.ic_edit),
                                        contentDescription = "Naam wijzigen",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                            RouteStats(r, offline, state)
                            Button(
                                onClick = { navigate.start(r.id, state) },
                                enabled = r.refs.size >= 2,
                                modifier = Modifier.fillMaxWidth().padding(top = 16.dp).height(56.dp),
                            ) {
                                Icon(painterResource(R.drawable.ic_navigation), contentDescription = null, modifier = Modifier.size(20.dp))
                                Text("Navigeren", modifier = Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
                            }
                            if (r.refs.size < 2) {
                                Text(
                                    "Voeg minstens twee knooppunten toe om te kunnen navigeren.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 8.dp),
                                )
                            }
                            NodesCard(
                                stops = r.stops,
                                length = r.length,
                                expanded = nodesOpen,
                                onToggle = { nodesOpen = !nodesOpen },
                                onEdit = onEditNodes,
                                modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
                            )
                            if (r.refs.isNotEmpty()) {
                                OfflineMapRow(
                                    map = offline,
                                    state = state,
                                    estimate = r.mapBytes,
                                    expanded = offlineOpen,
                                    onToggle = { offlineOpen = !offlineOpen },
                                    onDownload = { download.start(r.id) },
                                    onDelete = viewModel::deleteOfflineMap,
                                )
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                ExpandableRow(
                                    icon = R.drawable.ic_share,
                                    title = "GPX-bestand",
                                    subtitle = "Opslaan of delen, voor Garmin of Komoot",
                                    expanded = gpxOpen,
                                    onToggle = { gpxOpen = !gpxOpen },
                                ) {
                                    Text(
                                        "Het traject en de knooppunten, voor bijvoorbeeld een fietscomputer, Garmin of Komoot.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(onClick = { gpx.save(r.id) }, modifier = Modifier.weight(1f)) {
                                            Icon(painterResource(R.drawable.ic_download), contentDescription = null, modifier = Modifier.size(18.dp))
                                            Text("Opslaan", modifier = Modifier.padding(start = 8.dp))
                                        }
                                        OutlinedButton(onClick = { gpx.share(r.id) }, modifier = Modifier.weight(1f)) {
                                            Icon(painterResource(R.drawable.ic_share), contentDescription = null, modifier = Modifier.size(18.dp))
                                            Text("Delen", modifier = Modifier.padding(start = 8.dp))
                                        }
                                    }
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            }
                            DeleteRow(onClick = { confirmDelete = true })
                        }
                    }
                }
            }
        }

        // Statusbalk en terugknop: eerst kaart; schuift het blad eronder, dan komt er achtergrond achter, zodat de
        // tekst niet onder de statusbalk of de terugknop door loopt.
        val density = LocalDensity.current
        val sheetTop = with(density) { (MAP_HEIGHT - SHEET_OVERLAP).toPx() } - scroll.value
        val barBottom = WindowInsets.statusBars.getTop(density) + with(density) { TOP_BAR_HEIGHT.toPx() }
        val fade = with(density) { 24.dp.toPx() }
        val scrim = ((barBottom - sheetTop) / fade).coerceIn(0f, 1f)
        // Zolang de kaart achter de statusbalk zit: donkere iconen, ook in de donkere modus.
        DarkStatusBarIcons(enabled = scrim < 0.5f)
        Box(
            Modifier.fillMaxWidth()
                .background(background.copy(alpha = scrim))
                .statusBarsPadding()
                .height(TOP_BAR_HEIGHT),
        )

        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 3.dp,
            modifier = Modifier.statusBarsPadding().padding(12.dp),
        ) {
            IconButton(onClick = onBack) {
                Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Terug")
            }
        }
    }

    if (renaming) {
        RenameDialog(
            current = route?.name.orEmpty(),
            autoName = route?.autoName == true,
            onSave = { renaming = false; viewModel.rename(it) },
            onDismiss = { renaming = false },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Route verwijderen?") },
            text = { Text("\"${route?.name.orEmpty()}\" wordt definitief verwijderd.") },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; viewModel.delete(onBack) }) {
                    Text("Verwijderen", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Annuleren") } },
        )
    }
}

/** "42,6 km · 14 knooppunten", met rechts de toestand van de offline kaart. */
@Composable
private fun RouteStats(route: RouteDetail, map: OfflineMap?, state: OfflineState) {
    val count = route.stops.size
    val nodes = when (count) {
        0 -> "Nog geen knooppunten"
        1 -> "1 knooppunt"
        else -> "$count knooppunten"
    }
    Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            listOfNotNull(route.length?.let(::formatDistance), nodes).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (route.refs.isNotEmpty()) OfflineChip(map, state)
    }
}

@Composable
private fun OfflineChip(map: OfflineMap?, state: OfflineState) {
    val scheme = MaterialTheme.colorScheme
    val (label, container, content) = when (state) {
        OfflineState.NONE -> Triple("Niet offline", Color.Transparent, scheme.onSurfaceVariant)
        OfflineState.DOWNLOADING -> Triple(
            if (map?.waiting == true) "Wacht op internet" else "Downloaden ${((map?.progress ?: 0f) * 100).toInt()}%",
            scheme.primaryContainer,
            scheme.onPrimaryContainer,
        )
        OfflineState.READY -> Triple("Offline", scheme.primaryContainer, scheme.onPrimaryContainer)
        OfflineState.OUTDATED -> Triple("Kaart verouderd", OrangeContainer, OnOrangeContainer)
    }
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = container,
        contentColor = content,
        border = if (state == OfflineState.NONE) BorderStroke(1.dp, scheme.outlineVariant) else null,
    ) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            if (state == OfflineState.READY) {
                Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.padding(end = 4.dp).size(14.dp))
            }
            Text(label, style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** De knooppunten: ingeklapt een samenvatting op één regel, uitgeklapt een tijdlijn met afstanden. */
@Composable
private fun NodesCard(
    stops: List<RouteStop>,
    length: Double?,
    expanded: Boolean,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.animateContentSize()) {
            if (stops.isEmpty()) {
                Text(
                    "Knooppunten",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp),
                )
                Text(
                    "Deze route heeft nog geen knooppunten.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
                )
            } else {
                val toggleLabel = if (expanded) "Knooppunten inklappen" else "Alle knooppunten tonen"
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(onClickLabel = toggleLabel, onClick = onToggle)
                        .padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Knooppunten", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Text(
                        listOfNotNull("${stops.size}", length?.let(::formatDistance)).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Chevron(expanded, Modifier.padding(start = 4.dp))
                }
                if (expanded) {
                    NodeTimeline(stops)
                } else {
                    NodeSummary(stops, Modifier.clickable(onClickLabel = toggleLabel, onClick = onToggle))
                }
            }
            FilledTonalButton(
                onClick = onEdit,
                colors = greenTonal(),
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            ) {
                Text("Knooppunten bewerken")
            }
        }
    }
}

/** Begin en eind van de route op één regel, met daartussen "+n" voor de rest. */
@Composable
private fun NodeSummary(stops: List<RouteStop>, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
        // Op een smal scherm passen er aan het begin twee in plaats van drie.
        val head = if (maxWidth >= 310.dp) 3 else 2
        val tail = 2
        val hidden = stops.size - head - tail
        val items: List<String?> = if (hidden <= 1) {
            stops.map { it.ref }
        } else {
            stops.take(head).map { it.ref } + null + stops.takeLast(tail).map { it.ref }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.clearAndSetSemantics {
                contentDescription = "Knooppunten " + stops.joinToString(", ") { it.ref }
            },
        ) {
            items.forEachIndexed { i, ref ->
                if (i > 0) {
                    Text("›", color = MaterialTheme.colorScheme.outline, textAlign = TextAlign.Center, modifier = Modifier.width(10.dp))
                }
                if (ref != null) {
                    NodeDot(ref, MaterialTheme.colorScheme.primary)
                } else {
                    Box(
                        Modifier.height(34.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(17.dp))
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "+$hidden",
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        }
    }
}

/** Alle knooppunten onder elkaar, verbonden door een lijn, met de afstand vanaf de start. */
@Composable
private fun NodeTimeline(stops: List<RouteStop>) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 8.dp)) {
        stops.forEachIndexed { i, stop ->
            val last = i == stops.lastIndex
            Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(34.dp).fillMaxHeight()) {
                    if (i > 0) Box(Modifier.align(Alignment.TopCenter).width(2.dp).height(22.dp).background(TimelineLine))
                    if (!last) Box(Modifier.align(Alignment.BottomCenter).width(2.dp).height(22.dp).background(TimelineLine))
                    NodeDot(
                        stop.ref,
                        if (last && i > 0) Orange else MaterialTheme.colorScheme.primary,
                        Modifier.align(Alignment.Center),
                    )
                }
                Text(
                    when {
                        i == 0 -> "Start"
                        last -> "Einde"
                        else -> ""
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f).padding(start = 12.dp),
                )
                stop.along?.let {
                    Text(formatKm(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

private val DUTCH: Locale = Locale.forLanguageTag("nl-NL")

/** Afstand vanaf de start, altijd in km met één decimaal ("0,0 km", "12,3 km"), zodat de kolom recht blijft. */
private fun formatKm(meters: Double): String = String.format(DUTCH, "%.1f km", meters / 1000.0)

/** Tonale knop in het groen van de app (het thema heeft geen eigen secondaryContainer). */
@Composable
private fun greenTonal() = ButtonDefaults.filledTonalButtonColors(
    containerColor = MaterialTheme.colorScheme.primaryContainer,
    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
)

@Composable
private fun NodeDot(ref: String, color: Color, modifier: Modifier = Modifier, size: Dp = 34.dp) {
    Box(modifier.size(size).background(color, CircleShape), contentAlignment = Alignment.Center) {
        Text(ref, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
    }
}

@Composable
private fun Chevron(expanded: Boolean, modifier: Modifier = Modifier) {
    val angle by animateFloatAsState(if (expanded) -90f else 90f, label = "chevron")
    Icon(
        painterResource(R.drawable.ic_chevron_right),
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.size(24.dp).rotate(angle),
    )
}

/** Rij met icoon, titel en samenvatting; tikken klapt [content] uit. */
@Composable
private fun ExpandableRow(
    icon: Int,
    title: String,
    subtitle: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    subtitleColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth().animateContentSize()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 68.dp)
                .clickable(onClickLabel = if (expanded) "Inklappen" else "Uitklappen", onClick = onToggle)
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(40.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(icon),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(Modifier.weight(1f).padding(start = 14.dp, end = 8.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = subtitleColor)
            }
            Chevron(expanded)
        }
        if (expanded) {
            Column(Modifier.padding(start = 54.dp, bottom = 16.dp), content = content)
        }
    }
}

/** Kaart van de route vooraf downloaden, zodat er onderweg geen internet nodig is. */
@Composable
private fun OfflineMapRow(
    map: OfflineMap?,
    state: OfflineState,
    estimate: Long?,
    expanded: Boolean,
    onToggle: () -> Unit,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val progress = map?.progress ?: 0f
    val subtitle = when (state) {
        OfflineState.NONE -> "Nog niet gedownload" + (estimate?.let { " · ongeveer ${formatMegabytes(it)}" } ?: "")
        OfflineState.DOWNLOADING -> when {
            map?.waiting == true -> "Wacht op internet… ${(progress * 100).toInt()}%"
            (map?.requiredResources ?: 0) <= 0 -> "Voorbereiden…"
            else -> "Downloaden… ${(progress * 100).toInt()}%"
        }
        OfflineState.READY -> "Op je telefoon · ${formatMegabytes(map?.completedBytes ?: 0)}"
        OfflineState.OUTDATED -> "Route gewijzigd, bijwerken aanbevolen"
    }
    ExpandableRow(
        icon = R.drawable.ic_map,
        title = "Offline kaart",
        subtitle = subtitle,
        subtitleColor = if (state == OfflineState.OUTDATED) Orange else muted,
        expanded = expanded,
        onToggle = onToggle,
    ) {
        when (state) {
            OfflineState.NONE -> {
                Text(
                    "Download de kaart langs de route (1 km aan weerszijden), dan heb je onderweg geen internet nodig." +
                        (estimate?.let { " Ongeveer ${formatMegabytes(it)}." } ?: ""),
                    style = MaterialTheme.typography.bodyMedium,
                    color = muted,
                )
                FilledTonalButton(onClick = onDownload, colors = greenTonal(), modifier = Modifier.padding(top = 12.dp)) {
                    Icon(painterResource(R.drawable.ic_download), contentDescription = null, modifier = Modifier.size(18.dp))
                    Text("Kaart downloaden", modifier = Modifier.padding(start = 8.dp))
                }
            }
            OfflineState.DOWNLOADING -> {
                if ((map?.requiredResources ?: 0) > 0) {
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                }
                map?.takeIf { it.requiredResources > 0 && !it.waiting }?.let {
                    Text(
                        "${formatMegabytes(it.completedBytes)} binnen",
                        style = MaterialTheme.typography.bodyMedium,
                        color = muted,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                OutlinedButton(onClick = onDelete, modifier = Modifier.padding(top = 12.dp)) {
                    Text("Stoppen")
                }
            }
            OfflineState.READY, OfflineState.OUTDATED -> {
                Text(
                    if (state == OfflineState.READY) {
                        "De kaart langs de route (1 km aan weerszijden) staat op je telefoon; onderweg is geen internet nodig."
                    } else {
                        "De route is gewijzigd; de kaart dekt de nieuwe route misschien niet helemaal."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = muted,
                )
                Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state == OfflineState.OUTDATED) {
                        FilledTonalButton(onClick = onDownload, colors = greenTonal()) {
                            Icon(painterResource(R.drawable.ic_sync), contentDescription = null, modifier = Modifier.size(18.dp))
                            Text("Bijwerken", modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                    OutlinedButton(onClick = onDelete) {
                        Text("Verwijderen")
                    }
                }
            }
        }
    }
}

@Composable
private fun DeleteRow(onClick: () -> Unit) {
    val error = MaterialTheme.colorScheme.error
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(40.dp), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_delete), contentDescription = null, tint = error, modifier = Modifier.size(20.dp))
        }
        Text(
            "Route verwijderen",
            style = MaterialTheme.typography.titleSmall,
            color = error,
            modifier = Modifier.padding(start = 14.dp),
        )
    }
}

/** De naam wijzigen, direct op het routescherm. */
@Composable
private fun RenameDialog(current: String, autoName: Boolean, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(TextFieldValue(current, selection = TextRange(0, current.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val valid = text.text.isNotBlank()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Naam van de route") },
        text = {
            Column {
                if (autoName) {
                    Text(
                        "Nu gekozen op basis van start en einde; die naam past zich aan als je de route wijzigt. " +
                            "Een eigen naam blijft staan.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 12.dp),
                    )
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    isError = !valid,
                    supportingText = { if (!valid) Text("Vul een naam in") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (valid) onSave(text.text) }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(text.text) }, enabled = valid) { Text("Opslaan") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuleren") } },
    )
}

/**
 * Kaart van de route over de hele breedte, ook onder de statusbalk en onder de bovenrand van het
 * paneel; het traject past in het zichtbare stuk daartussen. Tikken opent het bewerken.
 */
@Composable
private fun RouteMap(route: RouteDetail, onClick: () -> Unit) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val statusBar = WindowInsets.statusBars.getTop(density)
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(MAP_HEIGHT)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClickLabel = "Knooppunten bewerken", onClick = onClick),
    ) {
        val w = with(density) { maxWidth.roundToPx() }
        val h = with(density) { MAP_HEIGHT.roundToPx() }
        // Ruimte voor de terugknop bovenin telt mee als bedekt, zodat het traject er niet onder valt.
        val coverTop = statusBar + with(density) { 40.dp.roundToPx() }
        val coverBottom = with(density) { (SHEET_OVERLAP + 36.dp).roundToPx() }
        val track = route.track
        val image by produceState<ImageBitmap?>(null, route.version, track != null, w, coverTop) {
            if (track != null && w > 0) {
                value = context.app.thumbnails.get(route.version, track, w, h, density.density, coverTop, coverBottom).asImageBitmap()
            }
        }
        image?.let {
            Image(it, contentDescription = "Kaart van de route", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            MapAttribution(Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = SHEET_OVERLAP + 12.dp))
        }
        if (track == null && route.refs.size < 2) {
            Text(
                "Nog geen route. Tik om knooppunten te kiezen.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.Center).padding(16.dp),
            )
        }
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 3.dp,
            // Rechtsboven, naast de terugknop: onderaan staat de bronvermelding.
            modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 16.dp, end = 12.dp),
        ) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painterResource(R.drawable.ic_edit),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text("Route bewerken", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 6.dp))
            }
        }
    }
}
