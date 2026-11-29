package io.github.wolfraam.knooppunten.ui.about

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.mikepenz.aboutlibraries.Libs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.wolfraam.knooppunten.R

/** Een bibliotheek in de app, met de tekst van de licentie(s). */
private data class Component(
    val id: String,
    val name: String,
    val version: String?,
    val licenses: String,
    val text: () -> String,
)

/**
 * Notice van MapLibre Native Android (versie zoals in libs.versions.toml): de native kaartmotor
 * bevat onderdelen van derden (C++-bibliotheken) die niet als aparte afhankelijkheid te zien zijn.
 * Bron: platform/android/LICENSE.md in github.com/maplibre/maplibre-native.
 */
private const val MAPLIBRE_NOTICE_ASSET = "licenties/maplibre-native-android.md"

/** Lijst van gebruikte bibliotheken; gegenereerd bij het bouwen door de AboutLibraries-plugin. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicensesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val components by produceState<List<Component>?>(null) {
        value = withContext(Dispatchers.IO) { loadComponents(context.applicationContext) }
    }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Terug") }
                },
                title = { Text("Opensourcelicenties") },
            )
        },
    ) { padding ->
        val list = components
        if (list == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                items(list, key = { it.id }) { component ->
                    Column(
                        Modifier.fillMaxWidth()
                            .clickable { openId = component.id }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Text(component.name, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            listOfNotNull(component.version, component.licenses).joinToString(" · "),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    HorizontalDivider()
                }
            }
        }
        list?.firstOrNull { it.id == openId }?.let { component ->
            LicenseDialog(component, onDismiss = { openId = null })
        }
    }
}

@Composable
private fun LicenseDialog(component: Component, onDismiss: () -> Unit) {
    // Lange teksten (de notice van MapLibre is ~1500 regels) per alinea in een lazy lijst.
    val paragraphs = remember(component.id) {
        component.text().replace("\r\n", "\n").split(Regex("\n\\s*\n")).map(::unwrap).filter { it.isNotEmpty() }
    }
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.6f).dp
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Sluiten") } },
        title = { Text(component.name, style = MaterialTheme.typography.titleLarge) },
        text = {
            LazyColumn(Modifier.heightIn(max = maxHeight)) {
                items(paragraphs) { paragraph ->
                    Text(
                        paragraph,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(bottom = 12.dp),
                    )
                }
            }
        },
    )
}

/** Licentieteksten hebben harde regeleinden; binnen een alinea alleen nieuwe regels bij opsommingen houden. */
private val LIST_ITEM = Regex("""^\s*([*•-]|\d+\.|\([a-z0-9]+\))\s""")

private fun unwrap(paragraph: String): String =
    paragraph.lines().fold(StringBuilder()) { out, line ->
        when {
            out.isEmpty() -> out.append(line.trim())
            LIST_ITEM.containsMatchIn(line) -> out.append('\n').append(line.trim())
            else -> out.append(' ').append(line.trim())
        }
    }.toString().trim()

private fun loadComponents(context: Context): List<Component> {
    val json = context.resources.openRawResource(R.raw.aboutlibraries).bufferedReader().use { it.readText() }
    val libs = Libs.Builder().withJson(json).build()
    val libraries = libs.libraries
        // De BOM's zijn alleen versielijsten, geen code in de app.
        .filterNot { it.uniqueId.endsWith("-bom") }
        .map { lib ->
            Component(
                id = lib.uniqueId,
                name = lib.name,
                version = lib.artifactVersion,
                licenses = lib.licenses.joinToString(", ") { it.spdxId ?: it.name }.ifEmpty { "Licentie onbekend" },
                text = {
                    lib.licenses.joinToString("\n\n") { license ->
                        license.licenseContent?.takeIf { it.isNotBlank() } ?: listOfNotNull(license.name, license.url).joinToString("\n")
                    }.ifEmpty { lib.website ?: "" }
                },
            )
        }
    val maplibreNative = Component(
        id = "maplibre-native-notice",
        name = "MapLibre Native: meegeleverde onderdelen",
        version = null,
        licenses = "BSD-2-Clause, MIT, Apache-2.0, Boost, FreeType, ISC en andere",
        text = { context.assets.open(MAPLIBRE_NOTICE_ASSET).bufferedReader().use { it.readText() } },
    )
    return (libraries + maplibreNative).sortedBy { it.name.lowercase() }
}
