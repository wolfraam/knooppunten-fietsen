package io.github.wolfraam.knooppunten.ui.routes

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import io.github.wolfraam.knooppunten.R
import io.github.wolfraam.knooppunten.app
import io.github.wolfraam.knooppunten.data.KnooppuntNetwork
import io.github.wolfraam.knooppunten.data.KnooppuntRepository
import io.github.wolfraam.knooppunten.data.Route
import io.github.wolfraam.knooppunten.data.RouteDao
import io.github.wolfraam.knooppunten.data.RouteNames
import io.github.wolfraam.knooppunten.navigation.RouteTrack
import io.github.wolfraam.knooppunten.navigation.formatDistance
import kotlin.math.roundToInt

/** Een route in de lijst; [track] is null zolang het netwerk laadt of als er geen knooppunten zijn. */
data class RouteSummary(
    val id: Long,
    val name: String,
    /** Verandert als de route verandert; voor het kaartje. */
    val version: String,
    val count: Int,
    val track: RouteTrack?,
)

fun summarize(route: Route, network: KnooppuntNetwork?): RouteSummary = RouteSummary(
    id = route.id,
    name = route.name,
    version = "${route.id}-${route.updatedAt}",
    count = route.nodeIds.size,
    track = network?.let { RouteTrack.build(it, route.nodeIds) },
)

class RouteListViewModel(
    private val dao: RouteDao,
    knooppunten: KnooppuntRepository,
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
}

/**
 * De routes als kaarten met alleen het kaartje, de naam, de afstand en het aantal knooppunten.
 * Navigeren, GPX, de offline kaart en verwijderen zitten op het routescherm.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RouteListScreen(
    viewModel: RouteListViewModel,
    onOpen: (Long) -> Unit,
    /** Nieuwe route aangemaakt: meteen knooppunten kiezen. */
    onCreated: (Long) -> Unit,
    onSettings: () -> Unit,
) {
    val routes by viewModel.routes.collectAsStateWithLifecycle()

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
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(list, key = { it.id }) { route ->
                    RouteCard(route, onClick = { onOpen(route.id) })
                }
            }
        }
    }
}

private val THUMBNAIL_HEIGHT = 136.dp

@Composable
private fun RouteCard(route: RouteSummary, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        RouteThumbnail(route)
        Column(
            Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                route.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val track = route.track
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
            )
        }
    }
}

private fun plain(text: String) = buildAnnotatedString { append(text) }

private fun nodeCount(n: Int) = "$n ${if (n == 1) "knooppunt" else "knooppunten"}"

/** Kaartje van het traject over de hele breedte van de kaart; zonder knooppunten een leeg vlak. */
@Composable
private fun RouteThumbnail(route: RouteSummary) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(THUMBNAIL_HEIGHT).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val w = (maxWidth.value * density).roundToInt()
        val h = (THUMBNAIL_HEIGHT.value * density).roundToInt()
        val track = route.track
        val image by produceState<ImageBitmap?>(null, route.version, track != null, w) {
            if (track != null && w > 0) value = context.app.thumbnails.get(route.version, track, w, h, density).asImageBitmap()
        }
        val bitmap = image
        if (bitmap != null) {
            Image(bitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else if (route.count == 0) {
            Icon(painterResource(R.drawable.ic_add), contentDescription = null, tint = MaterialTheme.colorScheme.outline)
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
                "Stel een route samen uit de knooppunten, en laat je erlangs leiden.",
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
