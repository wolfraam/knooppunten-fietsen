package nl.fietsknooppunt.ui.route

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import nl.fietsknooppunt.app
import nl.fietsknooppunt.ui.routes.rememberNavigateStarter
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import nl.fietsknooppunt.R
import nl.fietsknooppunt.ui.map.MapAttribution
import nl.fietsknooppunt.data.KnooppuntRepository
import nl.fietsknooppunt.data.RouteDao
import nl.fietsknooppunt.navigation.RouteTrack
import nl.fietsknooppunt.navigation.formatDistance
import nl.fietsknooppunt.offline.OfflineMap
import nl.fietsknooppunt.offline.OfflineMaps
import nl.fietsknooppunt.ui.routes.OfflineBadge
import nl.fietsknooppunt.ui.routes.OfflineState
import nl.fietsknooppunt.ui.routes.formatMegabytes
import nl.fietsknooppunt.ui.routes.offlineState
import nl.fietsknooppunt.ui.routes.rememberGpxExport
import nl.fietsknooppunt.ui.routes.rememberOfflineMapDownload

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
                RouteDetail(
                    id = r.id,
                    name = r.name,
                    autoName = r.autoName,
                    version = "${r.id}-${r.updatedAt}",
                    track = track,
                    refs = r.nodeIds.map { network?.get(it)?.ref ?: "…" },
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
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
    val gpx = rememberGpxExport()
    val download = rememberOfflineMapDownload()
    val navigate = rememberNavigateStarter { onNavigate() }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Terug") }
                },
                title = { Text(route?.name.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                actions = {
                    IconButton(onClick = { confirmDelete = true }) {
                        Icon(painterResource(R.drawable.ic_delete), contentDescription = "Route verwijderen")
                    }
                },
            )
        },
    ) { padding ->
        val r = route ?: return@Scaffold
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RouteMap(r, onClick = onEditNodes)
            Button(
                onClick = { navigate.start(r.id, offlineState(offline, r.nodesKey)) },
                enabled = r.refs.size >= 2,
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) {
                Icon(painterResource(R.drawable.ic_navigation), contentDescription = null, modifier = Modifier.size(20.dp))
                Text("Navigeren", modifier = Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
            }
            if (r.refs.size < 2) {
                Text(
                    "Voeg minstens twee knooppunten toe om te kunnen navigeren.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Section(title = "Naam") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(r.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    FilledTonalButton(onClick = { renaming = true }) {
                        Icon(painterResource(R.drawable.ic_edit), contentDescription = null, modifier = Modifier.size(18.dp))
                        Text("Wijzigen", modifier = Modifier.padding(start = 8.dp))
                    }
                }
                if (r.autoName) {
                    Text(
                        "Gekozen op basis van start en einde; past zich aan als je de route wijzigt.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
            Section(title = r.length?.let { "Knooppunten · ${formatDistance(it)}" } ?: "Knooppunten") {
                if (r.refs.isEmpty()) {
                    Text("Deze route heeft nog geen knooppunten.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        r.refs.forEachIndexed { i, ref ->
                            if (i > 0) Text("›", color = MaterialTheme.colorScheme.outline)
                            Box(
                                Modifier.size(36.dp).background(MaterialTheme.colorScheme.primary, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(ref, color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            }
                        }
                    }
                }
                FilledTonalButton(onClick = onEditNodes, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    Text("Knooppunten bewerken")
                }
            }
            if (r.refs.isNotEmpty()) {
                Section(title = "GPX-bestand") {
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
            }
            if (r.refs.isNotEmpty()) {
                OfflineMapSection(
                    map = offline,
                    state = offlineState(offline, r.nodesKey),
                    estimate = r.mapBytes,
                    onDownload = { download.start(r.id) },
                    onDelete = viewModel::deleteOfflineMap,
                )
            }
        }
    }

    if (renaming) {
        RenameDialog(
            current = route?.name.orEmpty(),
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

/** Kaart van de route vooraf downloaden, zodat er onderweg geen internet nodig is. */
@Composable
private fun OfflineMapSection(
    map: OfflineMap?,
    state: OfflineState,
    estimate: Long?,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
) {
    Section(title = "Offline kaart") {
        val muted = MaterialTheme.colorScheme.onSurfaceVariant
        when (state) {
            OfflineState.NONE -> {
                Text(
                    "Download de kaart langs de route (1 km aan weerszijden), dan heb je onderweg geen internet nodig." +
                        (estimate?.let { " Ongeveer ${formatMegabytes(it)}." } ?: ""),
                    style = MaterialTheme.typography.bodyMedium,
                    color = muted,
                )
                OutlinedButton(onClick = onDownload, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    Icon(painterResource(R.drawable.ic_map), contentDescription = null, modifier = Modifier.size(18.dp))
                    Text("Kaart downloaden", modifier = Modifier.padding(start = 8.dp))
                }
            }
            OfflineState.DOWNLOADING -> {
                val m = map ?: return@Section
                val progress = m.progress
                if (m.requiredResources > 0) {
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                Text(
                    when {
                        m.waiting -> "Wacht op internet… ${(progress * 100).toInt()}%"
                        m.requiredResources <= 0 -> "Voorbereiden…"
                        else -> "Downloaden… ${(progress * 100).toInt()}% · ${formatMegabytes(m.completedBytes)}"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = muted,
                    modifier = Modifier.padding(top = 8.dp),
                )
                OutlinedButton(onClick = onDelete, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    Text("Stoppen")
                }
            }
            OfflineState.READY, OfflineState.OUTDATED -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OfflineBadge(map, state, size = 20.dp)
                    Text(
                        if (state == OfflineState.READY) {
                            "Kaart staat op je telefoon · ${formatMegabytes(map?.completedBytes ?: 0)}"
                        } else {
                            "De route is gewijzigd; de kaart dekt de nieuwe route misschien niet helemaal."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = muted,
                        modifier = Modifier.padding(start = 10.dp),
                    )
                }
                Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state == OfflineState.OUTDATED) {
                        OutlinedButton(onClick = onDownload, modifier = Modifier.weight(1f)) {
                            Icon(painterResource(R.drawable.ic_sync), contentDescription = null, modifier = Modifier.size(18.dp))
                            Text("Bijwerken", modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                    OutlinedButton(onClick = onDelete, modifier = Modifier.weight(1f)) {
                        Text("Verwijderen")
                    }
                }
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Box(Modifier.padding(top = 8.dp)) { Column { content() } }
        }
    }
}

/** De naam wijzigen, direct op het routescherm. */
@Composable
private fun RenameDialog(current: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(TextFieldValue(current, selection = TextRange(0, current.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val valid = text.text.isNotBlank()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Naam van de route") },
        text = {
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
        },
        confirmButton = { TextButton(onClick = { onSave(text.text) }, enabled = valid) { Text("Opslaan") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuleren") } },
    )
}

private val MAP_HEIGHT = 180.dp

/** Kaartje van de route; tikken opent het bewerken van de knooppunten. */
@Composable
private fun RouteMap(route: RouteDetail, onClick: () -> Unit) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(MAP_HEIGHT).clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClickLabel = "Knooppunten bewerken", onClick = onClick),
    ) {
        val w = (maxWidth.value * density).roundToInt()
        val h = (MAP_HEIGHT.value * density).roundToInt()
        val track = route.track
        val image by produceState<ImageBitmap?>(null, route.version, track != null, w) {
            if (track != null && w > 0) value = context.app.thumbnails.get(route.version, track, w, h, density).asImageBitmap()
        }
        image?.let {
            Image(it, contentDescription = "Kaart van de route", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            // Bovenaan: onderaan staat de knop Bewerken.
            MapAttribution(Modifier.align(Alignment.TopStart).padding(start = 10.dp, top = 8.dp))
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
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
            shadowElevation = 2.dp,
            modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp),
        ) {
            Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_edit), contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                Text("Bewerken", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 6.dp))
            }
        }
    }
}
