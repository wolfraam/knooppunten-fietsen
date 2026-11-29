package io.github.wolfraam.knooppunten.ui.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.wolfraam.knooppunten.R
import io.github.wolfraam.knooppunten.data.AppSettings
import io.github.wolfraam.knooppunten.data.NavigationMode
import io.github.wolfraam.knooppunten.navigation.Announcement
import io.github.wolfraam.knooppunten.navigation.Speaker
import io.github.wolfraam.knooppunten.navigation.VoiceSettings
import io.github.wolfraam.knooppunten.navigation.VoiceStatus

private data class ModeOption(val mode: NavigationMode, val title: String, val description: String)

private val MODES = listOf(
    ModeOption(
        NavigationMode.SCREEN,
        "Op het scherm",
        "Kaart en aanwijzingen op het scherm. Het scherm blijft aan.",
    ),
    ModeOption(
        NavigationMode.SCREEN_AND_VOICE,
        "Scherm en spraak",
        "Zoals hierboven, en een stem leest de aanwijzingen voor.",
    ),
    ModeOption(
        NavigationMode.VOICE_ONLY,
        "Alleen spraak",
        "Het scherm mag uit; een stem leest de aanwijzingen voor. Zuiniger met de batterij.",
    ),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(settings: AppSettings, onBack: () -> Unit, onAbout: () -> Unit) {
    val mode by settings.navigationMode.collectAsStateWithLifecycle()
    val voice by settings.voice.collectAsStateWithLifecycle()
    val askOffline by settings.askOfflineMap.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Terug") }
                },
                title = { Text("Instellingen") },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            ) {
                Column(Modifier.padding(vertical = 12.dp)) {
                    Text(
                        "Navigeren",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                    Column(Modifier.selectableGroup()) {
                        MODES.forEach { option ->
                            ModeRow(option, selected = option.mode == mode, onSelect = { settings.setNavigationMode(option.mode) })
                        }
                    }
                    if (mode.voice) VoiceCheck(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))
                }
            }
            if (mode.voice) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                ) {
                    Column(Modifier.padding(vertical = 12.dp)) {
                        Text(
                            "Gesproken meldingen",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                        ANNOUNCEMENTS.forEach { option ->
                            val on = option.announcement in voice.enabled
                            val description = if (option.announcement == Announcement.DISTANCE) {
                                distanceDescription(voice.distanceEveryKm)
                            } else option.description
                            SwitchRow(option.title, description, on) { settings.setAnnouncement(option.announcement, it) }
                            if (option.announcement == Announcement.WARNING && on) {
                                WarnChoice(voice.warnAtM, onToggle = settings::setWarnAt)
                            }
                            if (option.announcement == Announcement.OFF_ROUTE && on) {
                                OffRouteRepeatChoice(voice.offRouteRepeatS, onSelect = settings::setOffRouteRepeatS)
                            }
                            if (option.announcement == Announcement.DISTANCE && on) {
                                DistanceChoice(voice.distanceEveryKm, onSelect = settings::setDistanceEveryKm)
                            }
                        }
                    }
                }
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            ) {
                Column(Modifier.padding(vertical = 12.dp)) {
                    Text(
                        "Offline kaart",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                    SwitchRow(
                        "Vragen voor het navigeren",
                        "Als de kaart van de route nog niet op je telefoon staat: vragen of hij gedownload moet worden.",
                        askOffline,
                        settings::setAskOfflineMap,
                    )
                }
            }
            Text(
                "Tijdens het navigeren staat er een melding met het volgende knooppunt. Zo loopt de navigatie " +
                    "door als het scherm uitgaat of als je even een andere app gebruikt. Stoppen kan in de app " +
                    "of met de knop in de melding.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            ) {
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(onClick = onAbout)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Over de app", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Versie, bronnen, privacy en licenties",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(
                        painterResource(R.drawable.ic_chevron_right),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private data class AnnouncementOption(val announcement: Announcement, val title: String, val description: String)

private val ANNOUNCEMENTS = listOf(
    AnnouncementOption(Announcement.NEXT_NODE, "Volgend knooppunt", "Bij het begin en na elk knooppunt: waar je nu heen fietst."),
    AnnouncementOption(
        Announcement.WARNING,
        "Vooraankondiging",
        "Voor een knooppunt: welk knooppunt, welke kant je daar op gaat (linksaf, rechtsaf, rechtdoor) en waar je daarna heen gaat.",
    ),
    AnnouncementOption(
        Announcement.OFF_ROUTE,
        "Van de route af",
        "Als je van de route raakt (één keer): waar de route ligt, bijvoorbeeld \"300 meter rechtsvoor je\". En als je er weer op bent.",
    ),
    AnnouncementOption(Announcement.WRONG_WAY, "Verkeerde kant op", "Als je de route in de verkeerde richting fietst."),
    AnnouncementOption(Announcement.DISTANCE, "Resterende afstand", "Om de zoveel kilometer hoe ver het nog is."),
    AnnouncementOption(Announcement.ARRIVAL, "Aankomst", "Aan het eind, met de gefietste afstand."),
)

@Composable
private fun SwitchRow(title: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .toggleable(value = checked, onValueChange = onChange, role = Role.Switch)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** Om de hoeveel kilometer de resterende afstand gezegd wordt: één keuze. */
@Composable
private fun DistanceChoice(selected: Int, onSelect: (Int) -> Unit) {
    ChoiceChips("Om de hoeveel kilometer", Modifier.selectableGroup()) {
        VoiceSettings.DISTANCE_CHOICES.forEach { km ->
            FilterChip(
                selected = km == selected,
                onClick = { onSelect(km) },
                label = { Text("$km km") },
                modifier = Modifier.semantics { role = Role.RadioButton },
            )
        }
    }
}

/** Uitleg bij de resterende afstand, met een voorbeeld voor de gekozen [km]: geteld tot het eind. */
private fun distanceDescription(km: Int): String {
    val examples = (3 downTo 1).map { "\"nog ${it * km} km\"" }
    return "Hoe ver het nog is tot het eind: ${examples.joinToString(", ")}."
}

/** Om de hoeveel seconden naast de route herhaald wordt waar de route ligt: één keuze. */
@Composable
private fun OffRouteRepeatChoice(selected: Int, onSelect: (Int) -> Unit) {
    ChoiceChips("Herhalen zolang je ernaast bent", Modifier.selectableGroup()) {
        VoiceSettings.OFF_ROUTE_REPEAT_CHOICES.forEach { s ->
            FilterChip(
                selected = s == selected,
                onClick = { onSelect(s) },
                label = {
                    Text(
                        when {
                            s == 0 -> "Niet"
                            s % 60 == 0 -> "${s / 60} min"
                            else -> "$s s"
                        }
                    )
                },
                modifier = Modifier.semantics { role = Role.RadioButton },
            )
        }
    }
}

/** Op hoeveel meter voor een knooppunt de vooraankondiging komt: één of meer keuzes. */
@Composable
private fun WarnChoice(selected: Set<Int>, onToggle: (Int, Boolean) -> Unit) {
    ChoiceChips("Hoe ver voor het knooppunt (meerdere mogelijk)") {
        VoiceSettings.WARN_CHOICES.forEach { m ->
            val on = m in selected
            FilterChip(
                selected = on,
                // De laatste afstand blijft aan; helemaal uit kan met de schakelaar.
                onClick = { onToggle(m, !on) },
                label = { Text(if (m == 1000) "1 km" else "$m m") },
                modifier = Modifier.semantics { role = Role.Checkbox },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChoiceChips(caption: String, modifier: Modifier = Modifier, chips: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) {
        Text(caption, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(
            modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) { chips() }
    }
}

@Composable
private fun ModeRow(option: ModeOption, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(12.dp))
        Column(Modifier.weight(1f).padding(top = 10.dp, end = 12.dp)) {
            Text(option.title, style = MaterialTheme.typography.bodyLarge)
            Text(option.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Stem uitproberen, en een waarschuwing als er geen Nederlandse stem is. */
@Composable
private fun VoiceCheck(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val speaker = remember { Speaker(context) }
    DisposableEffect(speaker) { onDispose { speaker.shutdown() } }
    val status by speaker.status.collectAsStateWithLifecycle()
    var installFailed by remember { mutableStateOf(false) }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (status) {
            VoiceStatus.NO_DUTCH -> {
                Text(
                    "Er is geen Nederlandse stem geïnstalleerd. Installeer die in de spraakinstellingen van je telefoon.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                FilledTonalButton(onClick = {
                    try {
                        context.startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA))
                    } catch (_: ActivityNotFoundException) {
                        installFailed = true
                    }
                }) { Text("Nederlandse stem installeren") }
                if (installFailed) {
                    Text(
                        "Kon de spraakinstellingen niet openen. Kijk bij Instellingen › Systeem › Talen › Tekst-naar-spraak.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            VoiceStatus.UNAVAILABLE -> Text(
                "Deze telefoon heeft geen spraakfunctie (tekst-naar-spraak). Installeer bijvoorbeeld " +
                    "Spraakservices van Google.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
            else -> OutlinedButton(
                onClick = { speaker.speak("Over 300 meter knooppunt 42, daar rechtsaf naar 17.", interrupt = true) },
                enabled = status == VoiceStatus.READY,
            ) {
                Icon(painterResource(R.drawable.ic_volume), contentDescription = null, modifier = Modifier.size(18.dp))
                Text("Stem testen", modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
}
