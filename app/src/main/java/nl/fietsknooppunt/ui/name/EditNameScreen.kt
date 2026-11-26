package nl.fietsknooppunt.ui.name

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import nl.fietsknooppunt.R
import nl.fietsknooppunt.data.RouteDao

class EditNameViewModel(private val routeId: Long, private val dao: RouteDao) : ViewModel() {
    suspend fun currentName(): String = dao.get(routeId)?.name.orEmpty()

    fun save(name: String, onDone: () -> Unit) {
        viewModelScope.launch {
            dao.rename(routeId, name.trim())
            onDone()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditNameScreen(viewModel: EditNameViewModel, onBack: () -> Unit) {
    var loaded by rememberSaveable { mutableStateOf(false) }
    var text by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    val focus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        if (!loaded) {
            val name = viewModel.currentName()
            text = TextFieldValue(name, selection = TextRange(0, name.length))
            loaded = true
        }
        focus.requestFocus()
    }

    val valid = text.text.isNotBlank()
    val save = { if (valid) viewModel.save(text.text, onBack) }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Terug") }
                },
                title = { Text("Naam wijzigen") },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("Naam van de route") },
                singleLine = true,
                isError = loaded && !valid,
                supportingText = { if (loaded && !valid) Text("Vul een naam in") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { save() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
            Button(onClick = { save() }, enabled = valid, modifier = Modifier.fillMaxWidth()) {
                Text("Opslaan")
            }
        }
    }
}
