package nl.fietsknooppunt.ui.edit

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import nl.fietsknooppunt.data.Knooppunt
import nl.fietsknooppunt.data.KnooppuntNetwork
import nl.fietsknooppunt.data.KnooppuntRepository
import nl.fietsknooppunt.data.RouteDao

data class EditNodesUiState(
    val loading: Boolean = true,
    val routeName: String = "",
    val network: KnooppuntNetwork? = null,
    val edit: EditState = EditState(),
    /** Eenmalige melding (snackbar); wordt gewist met [EditNodesViewModel.messageShown]. */
    val message: String? = null,
)

class EditNodesViewModel(
    private val routeId: Long,
    private val dao: RouteDao,
    private val knooppunten: KnooppuntRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(EditNodesUiState())
    val state: StateFlow<EditNodesUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val network = knooppunten.network()
            val route = dao.get(routeId)
            _state.value = EditNodesUiState(
                loading = false,
                routeName = route?.name.orEmpty(),
                network = network,
                edit = EditState(points = route?.nodeIds.orEmpty()),
            )
        }
    }

    fun refOf(id: Long): String = _state.value.network?.get(id)?.ref ?: "?"

    fun onKnooppuntTapped(k: Knooppunt) {
        when (val result = RouteEditor.add(_state.value.edit, k.id)) {
            is AddResult.Added -> apply(result.state)
            AddResult.SameAsNeighbour -> _state.update { it.copy(message = "Knooppunt ${k.ref} ligt er al direct naast") }
        }
    }

    fun remove(index: Int) = apply(RouteEditor.remove(_state.value.edit, index))

    fun setInsertPosition(index: Int) = _state.update { it.copy(edit = RouteEditor.setInsertPosition(it.edit, index)) }

    fun undo() = apply(RouteEditor.undo(_state.value.edit))

    fun messageShown() = _state.update { it.copy(message = null) }

    private fun apply(edit: EditState) {
        val changed = edit.points != _state.value.edit.points
        _state.update { it.copy(edit = edit) }
        if (changed) {
            // Niet annuleerbaar: de wijziging moet ook bewaard worden als het scherm direct sluit.
            // De mutex houdt de schrijfacties in volgorde.
            viewModelScope.launch {
                withContext(NonCancellable) { writeLock.withLock { dao.updateNodes(routeId, edit.points) } }
            }
        }
    }

    private val writeLock = Mutex()
}
