package nl.fietsknooppunt.ui.navigate

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import nl.fietsknooppunt.data.KnooppuntRepository
import nl.fietsknooppunt.data.RouteDao
import nl.fietsknooppunt.navigation.Fix
import nl.fietsknooppunt.navigation.NavInfo
import nl.fietsknooppunt.navigation.RouteProgress
import nl.fietsknooppunt.navigation.RouteTrack

data class NavigateUiState(
    val loading: Boolean = true,
    val routeName: String = "",
    /** null na het laden als de route geen (bekende) knooppunten heeft. */
    val track: RouteTrack? = null,
    val position: Fix? = null,
    /** Meters langs het traject; null tot de eerste positie. */
    val along: Double? = null,
    val onRoute: Boolean = false,
    /** Afstand tot het traject. */
    val offset: Double = 0.0,
    /** Rijrichting in graden vanaf noord. */
    val heading: Float? = null,
    val info: NavInfo? = null,
    val arrived: Boolean = false,
    /** Gefietste afstand langs de route sinds je er voor het eerst op was. */
    val ridden: Double = 0.0,
)

class NavigateViewModel(
    private val routeId: Long,
    private val dao: RouteDao,
    private val knooppunten: KnooppuntRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(NavigateUiState())
    val state: StateFlow<NavigateUiState> = _state.asStateFlow()

    private var progress: RouteProgress? = null
    /** Posities die binnenkomen terwijl het netwerk nog laadt; de laatste wordt daarna verwerkt. */
    private var pending: Pair<Fix, Float?>? = null

    init {
        viewModelScope.launch {
            val network = knooppunten.network()
            val route = dao.get(routeId)
            val track = route?.let { RouteTrack.build(network, it.nodeIds) }?.takeIf { it.knooppunten.size >= 2 }
            progress = track?.let(::RouteProgress)
            _state.value = NavigateUiState(loading = false, routeName = route?.name.orEmpty(), track = track)
            pending?.let { (fix, bearing) -> onLocation(fix, bearing) }
            pending = null
        }
    }

    /** Nieuwe positie; [gpsBearing] is de koers van het toestel als het beweegt. */
    fun onLocation(fix: Fix, gpsBearing: Float?) {
        val p = progress ?: run {
            if (_state.value.loading) pending = fix to gpsBearing
            return
        }
        p.update(fix)
        val along = p.along ?: return
        val track = p.track
        val approaching = p.startAlong == null && along < RouteTrack.PASSED_M
        val info = if (approaching) track.approachInfo(p.offset) else track.info(along)
        _state.update { old ->
            // Op de route de richting van het traject (rustig, ook stilstaand); ernaast die van het toestel.
            val heading = (if (p.onRoute) track.bearingAt(along) else null) ?: gpsBearing ?: old.heading
            val arrived = old.arrived || (info.next == null && p.onRoute)
            old.copy(
                position = fix,
                along = along,
                onRoute = p.onRoute,
                offset = p.offset,
                heading = heading,
                info = info,
                arrived = arrived,
                ridden = if (old.arrived) old.ridden else p.startAlong?.let { (along - it).coerceAtLeast(0.0) } ?: 0.0,
            )
        }
    }
}
