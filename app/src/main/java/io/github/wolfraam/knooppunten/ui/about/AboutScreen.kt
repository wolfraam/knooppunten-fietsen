package io.github.wolfraam.knooppunten.ui.about

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.wolfraam.knooppunten.BuildConfig
import io.github.wolfraam.knooppunten.R

/** Webadressen van de bronnen van de gegevens en hun licenties. */
object Sources {
    const val OSM_COPYRIGHT = "https://www.openstreetmap.org/copyright"
    const val OSM_FIX = "https://www.openstreetmap.org/fixthemap"
    const val PDOK_BRT = "https://www.pdok.nl/introductie/-/article/basisregistratie-topografie-achtergrondkaarten-brt-a-"
    const val CC_BY = "https://creativecommons.org/licenses/by/4.0/deed.nl"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(onBack: () -> Unit, onLicenses: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Terug") }
                },
                title = { Text("Over de app") },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.padding(horizontal = 4.dp, vertical = 8.dp)) {
                Text(stringResource(R.string.app_title), style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Versie ${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "Fietsroutes maken en fietsen langs de Nederlandse fietsknooppunten.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }

            Section("Bronnen") {
                Paragraph(
                    "Knooppunten en plaatsnamen",
                    "© OpenStreetMap-bijdragers. De knooppunten, verbindingen en plaatsnamen in de app zijn " +
                        "afgeleid uit OpenStreetMap en beschikbaar onder de Open Database License (ODbL).",
                )
                LinkRow("Auteursrecht en licentie van OpenStreetMap", Sources.OSM_COPYRIGHT)
                LinkRow("Fout gezien? Verbeter de kaart", Sources.OSM_FIX)
                Paragraph(
                    "Achtergrondkaart",
                    "BRT-Achtergrondkaart, © Kadaster, via PDOK, onder de licentie CC BY 4.0. " +
                        "De kleuren zijn aangepast en de tegels worden bijgeknipt voor de weergave.",
                )
                LinkRow("BRT-Achtergrondkaart bij PDOK", Sources.PDOK_BRT)
                LinkRow("Licentie CC BY 4.0", Sources.CC_BY)
            }

            Section("Privacy") {
                Text(
                    PRIVACY,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }

            Section("Software") {
                ClickRow(
                    "Opensourcelicenties",
                    "De bibliotheken waarmee de app gemaakt is, met hun licenties.",
                    onClick = onLicenses,
                )
            }
        }
    }
}

/** Zelfde tekst als PRIVACY.md in de projectmap (de privacyverklaring voor de Play Store). */
private val PRIVACY = """
    Knooppunten Fietsen verzamelt geen gegevens over jou. Er is geen account, geen reclame en geen statistiek of foutrapportage naar de makers.

    • Je routes en instellingen staan alleen op je telefoon, en in de back-up van je telefoon als je die aan hebt staan.
    • Je locatie wordt alleen op de kaart en tijdens het navigeren gebruikt. Die verlaat je telefoon niet.
    • De kaart wordt opgehaald bij PDOK (Kadaster). Zoals bij elke website ziet PDOK daarbij je IP-adres en welke kaartstukken je opvraagt.
    • Een route als GPX-bestand delen gebeurt alleen als jij daarvoor kiest, met de app die jij kiest.
""".trimIndent()

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(vertical = 12.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            content()
        }
    }
}

@Composable
private fun Paragraph(title: String, text: String) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Een webadres openen; zonder browser gebeurt er niets. */
@Composable
private fun LinkRow(title: String, url: String) {
    val uriHandler = LocalUriHandler.current
    ClickRow(title, null) { runCatching { uriHandler.openUri(url) } }
}

@Composable
private fun ClickRow(title: String, description: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (description == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
            if (description != null) {
                Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Icon(
            painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
