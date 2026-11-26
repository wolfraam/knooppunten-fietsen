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
import nl.fietsknooppunt.data.autoMask
import nl.fietsknooppunt.data.points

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

    /** Kortste route over het netwerk; beschikbaar zodra het netwerk geladen is. */
    private var router: Router? = null

    init {
        viewModelScope.launch {
            val network = knooppunten.network()
            val route = dao.get(routeId)
            router = Router { a, b, avoid -> network.shortestRoute(a, b, avoid) }
            _state.value = EditNodesUiState(
                loading = false,
                routeName = route?.name.orEmpty(),
                network = network,
                edit = EditState(route = route?.points().orEmpty()),
            )
        }
    }

    fun refOf(id: Long): String = _state.value.network?.get(id)?.ref ?: "?"

    fun onKnooppuntTapped(k: Knooppunt) {
        when (val result = RouteEditor.add(_state.value.edit, k.id, router)) {
            is AddResult.Added -> {
                apply(result.state)
                val message = when {
                    result.unreachable -> "Geen verbinding over het netwerk naar ${k.ref}"
                    result.filled == 1 -> "1 tussenliggend knooppunt ingevuld"
                    result.filled > 1 -> "${result.filled} tussenliggende knooppunten ingevuld"
                    else -> null
                }
                if (message != null) _state.update { it.copy(message = message) }
            }
            AddResult.SameAsNeighbour -> _state.update { it.copy(message = "Knooppunt ${k.ref} staat al direct voor of na deze plek") }
        }
    }

    fun remove(index: Int) {
        val edit = _state.value.edit
        val ref = edit.points.getOrNull(index)?.let(::refOf) ?: return
        val result = RouteEditor.remove(edit, index, router)
        apply(result.state)
        val message = when {
            result.rerouted -> "Route loopt nu om, niet via $ref"
            result.noDetour -> "Geen andere route zonder $ref; daar loopt de lijn nu recht"
            else -> null
        }
        if (message != null) _state.update { it.copy(message = message) }
    }

    fun setInsertPosition(index: Int) = _state.update { it.copy(edit = RouteEditor.setInsertPosition(it.edit, index)) }

    fun undo() = apply(RouteEditor.undo(_state.value.edit))

    fun messageShown() = _state.update { it.copy(message = null) }

    private fun apply(edit: EditState) {
        val changed = edit.route != _state.value.edit.route
        _state.update { it.copy(edit = edit) }
        if (changed) {
            // Niet annuleerbaar: de wijziging moet ook bewaard worden als het scherm direct sluit.
            // De mutex houdt de schrijfacties in volgorde.
            viewModelScope.launch {
                withContext(NonCancellable) { writeLock.withLock { dao.updateNodes(routeId, edit.points, edit.route.autoMask()) } }
            }
        }
    }

    private val writeLock = Mutex()
}
