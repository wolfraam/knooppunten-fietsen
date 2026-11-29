package io.github.wolfraam.knooppunten.ui.edit

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import io.github.wolfraam.knooppunten.R
import io.github.wolfraam.knooppunten.data.Place

/**
 * Volledig zoekscherm voor plaatsnamen. Ligt als laag over het bewerkscherm (geen eigen
 * navigatiebestemming), zodat de kaart eronder blijft bestaan en na het kiezen meteen
 * naar de plaats kan schuiven. De Surface vangt alle tikken af.
 */
@Composable
fun PlaceSearchScreen(
    state: PlaceSearchState,
    onQuery: (String) -> Unit,
    onPick: (Place) -> Unit,
    onDismiss: () -> Unit,
    /** Naar de eigen locatie in plaats van een plaats zoeken. */
    onUseLocation: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onDismiss)
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            SearchBar(
                state.query,
                onQuery,
                onDismiss,
                onSubmit = { state.results.firstOrNull()?.let(onPick) },
                placeholder = if (state.intro) "Waar wil je fietsen?" else "Zoek plaats",
            )
            HorizontalDivider()
            when {
                state.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                state.query.isBlank() -> Column {
                    if (state.intro) {
                        Text(
                            "Zoek de plaats waar je wilt beginnen. Dan zie je de knooppunten in de buurt.",
                            modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                    UseLocationRow(onUseLocation)
                    Hint("Of typ de naam van een stad, dorp of buurtschap")
                }
                state.results.isEmpty() -> Hint("Geen plaats gevonden voor “${state.query.trim()}”")
                else -> Results(state.results, onPick)
            }
        }
    }
}

@Composable
private fun SearchBar(query: String, onQuery: (String) -> Unit, onBack: () -> Unit, onSubmit: () -> Unit, placeholder: String) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        focus.requestFocus()
        keyboard?.show()
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) {
            Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Terug naar de kaart")
        }
        // De vorige zoekterm staat er bij openen geselecteerd: typen vervangt hem (anders stond de cursor vooraan
        // en werd "Hilversum" + "Bussum" samen "HilversumBussum").
        var field by remember { mutableStateOf(TextFieldValue(query, TextRange(0, query.length))) }
        val value = if (field.text == query) field else TextFieldValue(query, TextRange(query.length))
        TextField(
            value = value,
            onValueChange = {
                field = it
                if (it.text != query) onQuery(it.text)
            },
            modifier = Modifier.weight(1f).focusRequester(focus),
            placeholder = { Text(placeholder) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
            trailingIcon = if (query.isEmpty()) null else {
                {
                    IconButton(onClick = { onQuery("") }) {
                        Icon(painterResource(R.drawable.ic_close), contentDescription = "Zoekterm wissen")
                    }
                }
            },
        )
    }
}

@Composable
private fun UseLocationRow(onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp).clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_my_location), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.padding(start = 16.dp)) {
            Text("Mijn locatie", style = MaterialTheme.typography.titleMedium)
            Text(
                "Begin bij waar je nu bent",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun Results(results: List<Place>, onPick: (Place) -> Unit) {
    LazyColumn(Modifier.fillMaxSize()) {
        itemsIndexed(results, key = { i, p -> "$i ${p.name} ${p.lat} ${p.lon}" }) { _, place ->
            Column(
                Modifier.fillMaxWidth()
                    .clickable(onClickLabel = "Toon op kaart") { onPick(place) }
                    .padding(horizontal = 24.dp, vertical = 12.dp),
            ) {
                Text(place.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    "${place.kindLabel} · ${place.province}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
