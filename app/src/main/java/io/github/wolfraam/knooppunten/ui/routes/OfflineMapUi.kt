package io.github.wolfraam.knooppunten.ui.routes

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.wolfraam.knooppunten.R
import io.github.wolfraam.knooppunten.app
import io.github.wolfraam.knooppunten.navigation.RouteTrack
import io.github.wolfraam.knooppunten.offline.OfflineMap
import io.github.wolfraam.knooppunten.offline.OfflineMaps
import io.github.wolfraam.knooppunten.ui.theme.Orange
import kotlin.math.roundToLong

/** Wat de gebruiker ziet van de offline kaart van een route. */
enum class OfflineState { NONE, DOWNLOADING, READY, OUTDATED }

/** Toestand van [map] voor een route waarvan de knooppunten nu vingerafdruk [nodesKey] hebben. */
fun offlineState(map: OfflineMap?, nodesKey: String): OfflineState = when {
    map == null -> OfflineState.NONE
    !map.complete -> OfflineState.DOWNLOADING
    map.nodesKey != nodesKey -> OfflineState.OUTDATED
    else -> OfflineState.READY
}

/** "12 MB"; kleine hoeveelheden als "< 1 MB". */
fun formatMegabytes(bytes: Long): String {
    val mb = bytes / 1_000_000.0
    return if (mb < 1.0) "< 1 MB" else "${mb.roundToLong()} MB"
}

/** Downloadt de kaart van een route; bij een grote download eerst een vraag. */
class OfflineMapDownload internal constructor(val start: (routeId: Long) -> Unit)

private data class Confirm(val routeId: Long, val nodeIds: List<Long>, val track: RouteTrack, val bytes: Long)

/**
 * Starten van een offline-kaartdownload vanuit een scherm. Toont zelf de vraag als de kaart groter
 * wordt dan [OfflineMaps.CONFIRM_BYTES]; roep dit daarom aan op de plek waar die dialoog mag staan.
 */
@Composable
fun rememberOfflineMapDownload(): OfflineMapDownload {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    val maps = context.app.offlineMaps

    confirm?.let { c ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Grote download") },
            text = {
                Text(
                    "De kaart langs deze route is ongeveer ${formatMegabytes(c.bytes)}. " +
                        "Via mobiele data kan dat veel van je bundel gebruiken.",
                )
            },
            confirmButton = {
                TextButton(onClick = { confirm = null; maps.download(c.routeId, c.nodeIds, c.track) }) { Text("Downloaden") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Annuleren") } },
        )
    }

    return remember(context, scope) {
        OfflineMapDownload(
            start = { id ->
                scope.launch {
                    val app = context.app
                    val route = app.database.routeDao().get(id) ?: return@launch
                    val network = app.knooppunten.network()
                    val track = withContext(Dispatchers.Default) { RouteTrack.build(network, route.nodeIds) }
                    if (track == null) {
                        Toast.makeText(context, "Deze route heeft nog geen knooppunten.", Toast.LENGTH_SHORT).show()
                        return@launch
                    }
                    val bytes = maps.estimate(track)
                    if (bytes >= OfflineMaps.CONFIRM_BYTES) confirm = Confirm(id, route.nodeIds, track, bytes)
                    else maps.download(id, route.nodeIds, track)
                }
            },
        )
    }
}

/** Klein teken bij een route: voortgang, klaar of verouderd; niets zonder offline kaart. */
@Composable
fun OfflineBadge(map: OfflineMap?, state: OfflineState, size: Dp = 16.dp) {
    when (state) {
        OfflineState.NONE -> Unit
        OfflineState.DOWNLOADING -> {
            val progress = map?.progress ?: 0f
            val label = "Kaart downloaden: ${(progress * 100).toInt()}%"
            if (progress > 0f) {
                CircularProgressIndicator(
                    progress = { progress },
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(size - 2.dp).semantics { contentDescription = label },
                )
            } else {
                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(size - 2.dp).semantics { contentDescription = label })
            }
        }
        OfflineState.READY -> Icon(
            painterResource(R.drawable.ic_offline_pin),
            contentDescription = "Kaart offline beschikbaar",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(size),
        )
        OfflineState.OUTDATED -> Icon(
            painterResource(R.drawable.ic_sync),
            contentDescription = "Offline kaart verouderd",
            tint = Orange,
            modifier = Modifier.size(size),
        )
    }
}

/** Navigeren starten vanuit een scherm; zie [rememberNavigateStarter]. */
class NavigateStarter internal constructor(val start: (routeId: Long, state: OfflineState) -> Unit)

private data class OfflinePrompt(val routeId: Long, val nodeIds: List<Long>, val track: RouteTrack, val bytes: Long, val outdated: Boolean)

/**
 * Start het navigeren met [onNavigate]. Staat de kaart van de route nog niet (of niet meer
 * actueel) op de telefoon, dan eerst de vraag of die gedownload moet worden, zodat de gebruiker
 * niet onderweg zonder kaart komt te staan. "Niet meer vragen" is terug te zetten in de instellingen.
 */
@Composable
fun rememberNavigateStarter(onNavigate: (Long) -> Unit): NavigateStarter {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var prompt by remember { mutableStateOf<OfflinePrompt?>(null) }
    var dontAsk by remember { mutableStateOf(false) }
    val app = context.app

    prompt?.let { p ->
        val close = {
            prompt = null
            if (dontAsk) app.settings.setAskOfflineMap(false)
        }
        AlertDialog(
            onDismissRequest = { prompt = null },
            title = { Text(if (p.outdated) "Kaart bijwerken?" else "Kaart voor onderweg?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        if (p.outdated) {
                            "De route is gewijzigd sinds je de kaart downloadde. Werk hem bij, dan staat de " +
                                "hele route op je telefoon (ongeveer ${formatMegabytes(p.bytes)})."
                        } else {
                            "Met de kaart op je telefoon heb je onderweg geen internet nodig. Ongeveer " +
                                "${formatMegabytes(p.bytes)}; de download loopt door terwijl je navigeert."
                        },
                    )
                    Row(
                        Modifier.fillMaxWidth().toggleable(value = dontAsk, role = Role.Checkbox, onValueChange = { dontAsk = it }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = dontAsk, onCheckedChange = null)
                        Text("Niet meer vragen", modifier = Modifier.padding(start = 8.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    close()
                    app.offlineMaps.download(p.routeId, p.nodeIds, p.track)
                    onNavigate(p.routeId)
                }) { Text(if (p.outdated) "Bijwerken" else "Downloaden") }
            },
            dismissButton = {
                TextButton(onClick = { close(); onNavigate(p.routeId) }) { Text("Zonder kaart") }
            },
        )
    }

    val currentOnNavigate by rememberUpdatedState(onNavigate)
    return remember(context, scope) {
        NavigateStarter(
            start = { id, state ->
                val ask = app.settings.askOfflineMap.value && (state == OfflineState.NONE || state == OfflineState.OUTDATED)
                if (!ask) {
                    currentOnNavigate(id)
                } else {
                    scope.launch {
                        val route = app.database.routeDao().get(id) ?: return@launch
                        val network = app.knooppunten.network()
                        val track = withContext(Dispatchers.Default) { RouteTrack.build(network, route.nodeIds) }
                        if (track == null) {
                            currentOnNavigate(id)
                            return@launch
                        }
                        dontAsk = false
                        prompt = OfflinePrompt(id, route.nodeIds, track, app.offlineMaps.estimate(track), state == OfflineState.OUTDATED)
                    }
                }
            },
        )
    }
}
