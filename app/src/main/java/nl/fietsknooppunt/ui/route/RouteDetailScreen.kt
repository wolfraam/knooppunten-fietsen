package nl.fietsknooppunt.ui.route

import androidx.compose.foundation.background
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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import nl.fietsknooppunt.R
import nl.fietsknooppunt.data.KnooppuntRepository
import nl.fietsknooppunt.data.RouteDao
import nl.fietsknooppunt.navigation.RouteTrack
import nl.fietsknooppunt.navigation.formatDistance
import nl.fietsknooppunt.ui.routes.rememberGpxExport

/** [length] in meters over de weg; null zolang het netwerk laadt of zonder knooppunten. */
data class RouteDetail(val id: Long, val name: String, val refs: List<String>, val length: Double?)

class RouteDetailViewModel(private val routeId: Long, private val dao: RouteDao, knooppunten: KnooppuntRepository) : ViewModel() {
    /** `null` zolang er geladen wordt of als de route niet (meer) bestaat. */
    val route: StateFlow<RouteDetail?> =
        combine(dao.observe(routeId), flow { emit(null); emit(knooppunten.network()) }) { route, network ->
            route?.let { r ->
                RouteDetail(
                    id = r.id,
                    name = r.name,
                    refs = r.nodeIds.map { network?.get(it)?.ref ?: "…" },
                    length = network?.let { RouteTrack.build(it, r.nodeIds)?.length },
                )
            }
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun delete(onDone: () -> Unit) {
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
    onEditName: () -> Unit,
    onEditNodes: () -> Unit,
    onNavigate: () -> Unit,
) {
    val route by viewModel.route.collectAsStateWithLifecycle()
    var confirmDelete by remember { mutableStateOf(false) }
    val gpx = rememberGpxExport()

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
            Section(title = "Naam") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(r.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    FilledTonalButton(onClick = onEditName) {
                        Icon(painterResource(R.drawable.ic_edit), contentDescription = null, modifier = Modifier.size(18.dp))
                        Text("Wijzigen", modifier = Modifier.padding(start = 8.dp))
                    }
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
            Button(
                onClick = onNavigate,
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
        }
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
