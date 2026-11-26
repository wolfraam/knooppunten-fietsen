package nl.fietsknooppunt.ui.routes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import nl.fietsknooppunt.R
import nl.fietsknooppunt.data.KnooppuntNetwork
import nl.fietsknooppunt.data.KnooppuntRepository
import nl.fietsknooppunt.data.Route
import nl.fietsknooppunt.data.RouteDao

data class RouteSummary(val id: Long, val name: String, val count: Int, val refs: String)

fun summarize(route: Route, network: KnooppuntNetwork?): RouteSummary {
    val refs = route.nodeIds.joinToString(" – ") { network?.get(it)?.ref ?: "?" }
    return RouteSummary(route.id, route.name, route.nodeIds.size, if (network == null) "" else refs)
}

class RouteListViewModel(private val dao: RouteDao, knooppunten: KnooppuntRepository) : ViewModel() {
    val routes: StateFlow<List<RouteSummary>?> =
        combine(dao.observeAll(), flow { emit(null); emit(knooppunten.network()) }) { routes, network ->
            routes.map { summarize(it, network) }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun create(onCreated: (Long) -> Unit) {
        viewModelScope.launch {
            val id = dao.insert(Route(name = "Nieuwe route"))
            onCreated(id)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RouteListScreen(viewModel: RouteListViewModel, onOpen: (Long) -> Unit, onNavigate: (Long) -> Unit) {
    val routes by viewModel.routes.collectAsStateWithLifecycle()
    Scaffold(
        topBar = { TopAppBar(title = { Text("Mijn routes") }) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { viewModel.create(onOpen) },
                icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                text = { Text("Nieuwe route") },
            )
        },
    ) { padding ->
        val list = routes
        when {
            list == null -> Unit
            list.isEmpty() -> Box(Modifier.fillMaxSize().padding(padding).padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    "Nog geen routes.\nMaak je eerste fietsroute met de knop hieronder.",
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            else -> LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(list, key = { it.id }) { route ->
                    RouteCard(route, onClick = { onOpen(route.id) }, onNavigate = { onNavigate(route.id) })
                }
            }
        }
    }
}

@Composable
private fun RouteCard(route: RouteSummary, onClick: () -> Unit, onNavigate: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(route.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (route.count == 0) "Nog geen knooppunten"
                    else "${route.count} ${if (route.count == 1) "knooppunt" else "knooppunten"}" +
                        if (route.refs.isNotEmpty()) " · ${route.refs}" else "",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (route.count >= 2) {
                FilledTonalIconButton(onClick = onNavigate) {
                    Icon(painterResource(R.drawable.ic_navigation), contentDescription = "Navigeer ${route.name}")
                }
            }
            Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
