package nl.fietsknooppunt.ui.routes

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import nl.fietsknooppunt.R
import nl.fietsknooppunt.app
import nl.fietsknooppunt.data.KnooppuntNetwork
import nl.fietsknooppunt.data.KnooppuntRepository
import nl.fietsknooppunt.data.Route
import nl.fietsknooppunt.data.RouteDao
import nl.fietsknooppunt.data.RouteNames
import nl.fietsknooppunt.navigation.RouteTrack
import nl.fietsknooppunt.navigation.formatDistance
import nl.fietsknooppunt.offline.OfflineMap
import nl.fietsknooppunt.offline.OfflineMaps
import kotlin.math.roundToInt

/** Een route in de lijst; [track] is null zolang het netwerk laadt of als er geen knooppunten zijn. */
data class RouteSummary(
    val id: Long,
    val name: String,
    /** Verandert als de route verandert; voor het kaartje. */
    val version: String,
    val count: Int,
    val refs: List<String>,
    val track: RouteTrack?,
    /** Vingerafdruk van de knooppunten; zie [OfflineMaps.nodesKey]. */
    val nodesKey: String,
)

fun summarize(route: Route, network: KnooppuntNetwork?): RouteSummary = RouteSummary(
    id = route.id,
    name = route.name,
    version = "${route.id}-${route.updatedAt}",
    count = route.nodeIds.size,
    refs = if (network == null) emptyList() else route.nodeIds.map { network[it]?.ref ?: "?" },
    track = network?.let { RouteTrack.build(it, route.nodeIds) },
    nodesKey = OfflineMaps.nodesKey(route.nodeIds),
)

class RouteListViewModel(
    private val dao: RouteDao,
    knooppunten: KnooppuntRepository,
    private val offlineMaps: OfflineMaps,
) : ViewModel() {
    val routes: StateFlow<List<RouteSummary>?> =
        combine(dao.observeAll(), flow { emit(null); emit(knooppunten.network()) }) { routes, network ->
            routes.map { summarize(it, network) }
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun create(onCreated: (Long) -> Unit) {
        viewModelScope.launch {
            val id = dao.insert(Route(name = RouteNames.NEW, autoName = true))
            onCreated(id)
        }
    }

    /** Offline kaarten per route-id. */
    val offline: StateFlow<Map<Long, OfflineMap>> = offlineMaps.maps

    fun delete(id: Long) {
        offlineMaps.delete(id)
        viewModelScope.launch { dao.delete(id) }
    }

    fun deleteOfflineMap(id: Long) = offlineMaps.delete(id)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RouteListScreen(
    viewModel: RouteListViewModel,
    onOpen: (Long) -> Unit,
    /** Nieuwe route aangemaakt: meteen knooppunten kiezen. */
    onCreated: (Long) -> Unit,
    onNavigate: (Long) -> Unit,
    onSettings: () -> Unit,
) {
    val routes by viewModel.routes.collectAsStateWithLifecycle()
    val offline by viewModel.offline.collectAsStateWithLifecycle()
    val gpx = rememberGpxExport()
    val download = rememberOfflineMapDownload()
    val navigate = rememberNavigateStarter(onNavigate)
    var confirmDelete by remember { mutableStateOf<RouteSummary?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Mijn routes") },
                actions = {
                    IconButton(onClick = onSettings) {
                        Icon(painterResource(R.drawable.ic_settings), contentDescription = "Instellingen")
                    }
                },
            )
        },
        floatingActionButton = {
            // Bij een lege lijst staat de knop in de uitleg zelf.
            if (!routes.isNullOrEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = { viewModel.create(onCreated) },
                    icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                    text = { Text("Nieuwe route") },
                )
            }
        },
    ) { padding ->
        val list = routes
        when {
            list == null -> Unit
            list.isEmpty() -> Welcome(onCreate = { viewModel.create(onCreated) }, modifier = Modifier.padding(padding))
            else -> LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(list, key = { it.id }) { route ->
                    RouteCard(
                        route,
                        offline = offline[route.id],
                        onClick = { onOpen(route.id) },
                        onNavigate = { navigate.start(route.id, offlineState(offline[route.id], route.nodesKey)) },
                        onSaveGpx = { gpx.save(route.id) },
                        onShareGpx = { gpx.share(route.id) },
                        onDownloadMap = { download.start(route.id) },
                        onDeleteMap = { viewModel.deleteOfflineMap(route.id) },
                        onDelete = { confirmDelete = route },
                    )
                }
            }
        }
    }

    confirmDelete?.let { route ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Route verwijderen?") },
            text = { Text("\"${route.name}\" wordt definitief verwijderd.") },
            confirmButton = {
                TextButton(onClick = { confirmDelete = null; viewModel.delete(route.id) }) {
                    Text("Verwijderen", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Annuleren") } },
        )
    }
}

private val THUMBNAIL_SIZE = 96.dp

@Composable
private fun RouteCard(
    route: RouteSummary,
    offline: OfflineMap?,
    onClick: () -> Unit,
    onNavigate: () -> Unit,
    onSaveGpx: () -> Unit,
    onShareGpx: () -> Unit,
    onDownloadMap: () -> Unit,
    onDeleteMap: () -> Unit,
    onDelete: () -> Unit,
) {
    val offlineState = offlineState(offline, route.nodesKey)
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(Modifier.padding(10.dp)) {
            RouteThumbnail(route)
            Column(Modifier.weight(1f).padding(start = 12.dp).height(THUMBNAIL_SIZE)) {
                Row(verticalAlignment = Alignment.Top) {
                    Text(
                        route.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(top = 2.dp),
                    )
                    RouteMenu(
                        hasNodes = route.count > 0,
                        offlineState = offlineState,
                        onEdit = onClick,
                        onSaveGpx = onSaveGpx,
                        onShareGpx = onShareGpx,
                        onDownloadMap = onDownloadMap,
                        onDeleteMap = onDeleteMap,
                        onDelete = onDelete,
                        routeName = route.name,
                    )
                }
                val track = route.track
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        when {
                            route.count == 0 -> plain("Nog geen knooppunten")
                            track == null -> plain(nodeCount(route.count))
                            else -> buildAnnotatedString {
                                withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)) {
                                    append(formatDistance(track.length))
                                }
                                append("  ·  ")
                                append(nodeCount(route.count))
                            }
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false).padding(end = 6.dp),
                    )
                    OfflineBadge(offline, offlineState)
                }
                Row(Modifier.weight(1f), verticalAlignment = Alignment.Bottom) {
                    NodeChain(route.refs, Modifier.weight(1f).padding(bottom = 6.dp))
                    if (route.count >= 2) {
                        FilledTonalButton(
                            onClick = onNavigate,
                            contentPadding = PaddingValues(start = 10.dp, end = 14.dp),
                            modifier = Modifier.height(36.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            ),
                        ) {
                            Icon(painterResource(R.drawable.ic_navigation), contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(
                                "Navigeren",
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.padding(start = 6.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun plain(text: String) = buildAnnotatedString { append(text) }

private fun nodeCount(n: Int) = "$n ${if (n == 1) "knooppunt" else "knooppunten"}"

@Composable
private fun RouteMenu(
    hasNodes: Boolean,
    offlineState: OfflineState,
    routeName: String,
    onEdit: () -> Unit,
    onSaveGpx: () -> Unit,
    onShareGpx: () -> Unit,
    onDownloadMap: () -> Unit,
    onDeleteMap: () -> Unit,
    onDelete: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.size(36.dp)) {
            Icon(
                painterResource(R.drawable.ic_more_vert),
                contentDescription = "Meer acties voor $routeName",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Bewerken") },
                leadingIcon = { Icon(painterResource(R.drawable.ic_edit), contentDescription = null) },
                onClick = { open = false; onEdit() },
            )
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("Opslaan als GPX") },
                leadingIcon = { Icon(painterResource(R.drawable.ic_download), contentDescription = null) },
                enabled = hasNodes,
                onClick = { open = false; onSaveGpx() },
            )
            DropdownMenuItem(
                text = { Text("Delen als GPX") },
                leadingIcon = { Icon(painterResource(R.drawable.ic_share), contentDescription = null) },
                enabled = hasNodes,
                onClick = { open = false; onShareGpx() },
            )
            HorizontalDivider()
            when (offlineState) {
                OfflineState.NONE -> DropdownMenuItem(
                    text = { Text("Kaart downloaden") },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_map), contentDescription = null) },
                    enabled = hasNodes,
                    onClick = { open = false; onDownloadMap() },
                )
                OfflineState.DOWNLOADING -> DropdownMenuItem(
                    text = { Text("Kaartdownload stoppen") },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_close), contentDescription = null) },
                    onClick = { open = false; onDeleteMap() },
                )
                OfflineState.READY, OfflineState.OUTDATED -> {
                    if (offlineState == OfflineState.OUTDATED) {
                        DropdownMenuItem(
                            text = { Text("Kaart bijwerken") },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_sync), contentDescription = null) },
                            enabled = hasNodes,
                            onClick = { open = false; onDownloadMap() },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Offline kaart verwijderen") },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_map), contentDescription = null) },
                        onClick = { open = false; onDeleteMap() },
                    )
                }
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("Verwijderen", color = MaterialTheme.colorScheme.error) },
                leadingIcon = {
                    Icon(painterResource(R.drawable.ic_delete), contentDescription = null, tint = MaterialTheme.colorScheme.error)
                },
                onClick = { open = false; onDelete() },
            )
        }
    }
}

/** Kaartje van het traject op de achtergrondkaart; zonder knooppunten een leeg vlak. */
@Composable
private fun RouteThumbnail(route: RouteSummary) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val px = (THUMBNAIL_SIZE.value * density).roundToInt()
    val track = route.track
    val image by produceState<ImageBitmap?>(null, route.version, track != null) {
        if (track != null) value = context.app.thumbnails.get(route.version, track, px, px, density).asImageBitmap()
    }
    Box(
        Modifier.size(THUMBNAIL_SIZE).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = image
        if (bitmap != null) {
            Image(bitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else if (route.count == 0) {
            Icon(painterResource(R.drawable.ic_add), contentDescription = null, tint = MaterialTheme.colorScheme.outline)
        }
    }
}

/** Knooppuntnummers als bolletjes op één regel; wat niet past wordt "+N". */
@Composable
private fun NodeChain(refs: List<String>, modifier: Modifier = Modifier) {
    if (refs.isEmpty()) {
        Box(modifier)
        return
    }
    BoxWithConstraints(modifier) {
        val item = 26.dp
        val gap = 4.dp
        val more = 30.dp
        val fits = ((maxWidth + gap) / (item + gap)).toInt()
        val shown = if (refs.size <= fits) refs.size else (((maxWidth - more) + gap) / (item + gap)).toInt().coerceAtLeast(0)
        Row(horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
            refs.take(shown).forEach { ref ->
                Box(
                    Modifier.size(item).background(MaterialTheme.colorScheme.primary, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        ref,
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = if (ref.length >= 3) 9.sp else 11.sp,
                        maxLines = 1,
                    )
                }
            }
            if (shown < refs.size) {
                Text(
                    "+${refs.size - shown}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Uitleg bij een lege routelijst: in drie stappen hoe de app werkt, met de knop om te beginnen.
 * De stappen staan in bolletjes zoals de knooppunten zelf.
 */
@Composable
private fun Welcome(onCreate: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Fietsen van knooppunt naar knooppunt", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Stel een route samen uit de genummerde knooppunten op de fietsbordjes, en laat je erlangs leiden.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        WelcomeStep(
            "1",
            "Kies je start en je bestemming",
            "Tik ze aan op de kaart. De knooppunten ertussen vult de app zelf in.",
        )
        WelcomeStep(
            "2",
            "Start de navigatie",
            "Je ziet steeds naar welk knooppunt je fietst en hoe ver het nog is. Als je wilt, zegt een stem het hardop.",
        )
        WelcomeStep(
            "3",
            "Volg de bordjes",
            "Onderweg wijzen de groene bordjes de weg naar het volgende nummer. Raak je van de route, dan zie je hoe je terugkomt.",
        )
        Button(onClick = onCreate, modifier = Modifier.fillMaxWidth().height(56.dp)) {
            Icon(painterResource(R.drawable.ic_add), contentDescription = null, modifier = Modifier.size(20.dp))
            Text("Maak je eerste route", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun WelcomeStep(number: String, title: String, text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Box(
            Modifier.size(36.dp).background(MaterialTheme.colorScheme.primary, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(number, color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
        Column(Modifier.padding(start = 14.dp).widthIn(max = 480.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
