package nl.fietsknooppunt.ui.routes

import android.widget.Toast
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.fietsknooppunt.R
import nl.fietsknooppunt.app
import nl.fietsknooppunt.navigation.RouteTrack
import nl.fietsknooppunt.offline.OfflineMap
import nl.fietsknooppunt.offline.OfflineMaps
import nl.fietsknooppunt.ui.theme.Orange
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
