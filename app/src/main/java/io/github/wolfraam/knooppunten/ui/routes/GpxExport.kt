package io.github.wolfraam.knooppunten.ui.routes

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.wolfraam.knooppunten.app
import io.github.wolfraam.knooppunten.navigation.RouteTrack
import io.github.wolfraam.knooppunten.navigation.buildGpx
import io.github.wolfraam.knooppunten.navigation.gpxFileName
import java.io.File

private const val GPX_MIME = "application/gpx+xml"

/** Een route als GPX opslaan (bestandskiezer) of delen (deelmenu). */
class GpxExport internal constructor(val save: (Long) -> Unit, val share: (Long) -> Unit)

@Composable
fun rememberGpxExport(): GpxExport {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Bewaard over het opnieuw opbouwen van het scherm heen terwijl de bestandskiezer open is.
    var pendingSave by rememberSaveable { mutableStateOf<Long?>(null) }

    val createDocument = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(GPX_MIME)) { uri ->
        val id = pendingSave
        pendingSave = null
        if (uri != null && id != null) scope.launch { writeTo(context, id, uri) }
    }

    return remember(context, scope, createDocument) {
        GpxExport(
            save = { id ->
                scope.launch {
                    val name = context.app.database.routeDao().get(id)?.name ?: return@launch
                    pendingSave = id
                    createDocument.launch(gpxFileName(name))
                }
            },
            share = { id -> scope.share(context, id) },
        )
    }
}

/** Naam en GPX-tekst van de route, of null als hij niet (meer) bestaat of geen bekende knooppunten heeft. */
private suspend fun gpxFor(context: Context, id: Long): Pair<String, String>? {
    val app = context.app
    val route = app.database.routeDao().get(id) ?: return null
    val network = app.knooppunten.network()
    return withContext(Dispatchers.Default) {
        val track = RouteTrack.build(network, route.nodeIds) ?: return@withContext null
        route.name to buildGpx(route.name, track)
    }
}

private suspend fun writeTo(context: Context, id: Long, uri: Uri) {
    val gpx = gpxFor(context, id)
    if (gpx == null) {
        toast(context, "Deze route heeft nog geen knooppunten.")
        return
    }
    val ok = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(gpx.second.toByteArray()) }
        }.isSuccess
    }
    toast(context, if (ok) "GPX-bestand opgeslagen" else "Opslaan is mislukt")
}

private fun CoroutineScope.share(context: Context, id: Long) = launch {
    val gpx = gpxFor(context, id)
    if (gpx == null) {
        toast(context, "Deze route heeft nog geen knooppunten.")
        return@launch
    }
    val (name, text) = gpx
    val file = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "gpx").apply { mkdirs() }
        // Oude deelbestanden opruimen; het laatste blijft staan zolang de ontvangende app het leest.
        dir.listFiles()?.forEach { it.delete() }
        File(dir, gpxFileName(name)).apply { writeText(text) }
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.bestanden", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = GPX_MIME
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, name)
        putExtra(Intent.EXTRA_TITLE, name)
        clipData = ClipData.newRawUri(name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Route delen als GPX"))
}

private fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
