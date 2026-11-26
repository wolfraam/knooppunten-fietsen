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
import nl.fietsknooppunt.navigation.Rejoin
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
    /** Naast de route: het punt om naar terug te gaan. */
    val rejoin: Rejoin? = null,
    /** Al eens op de route geweest (anders nog op weg naar de route). */
    val started: Boolean = false,
    /** Rijrichting in graden vanaf noord. */
    val heading: Float? = null,
    /** Op de route maar de verkeerde kant op. */
    val wrongWay: Boolean = false,
    /** Richting van het traject ter plekke in graden vanaf noord (op de route). */
    val routeHeading: Float? = null,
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
        p.update(fix, gpsBearing)
        val along = p.along ?: return
        val track = p.track
        // Naast de route: knooppunten en afstanden via het terugkeerpunt.
        val rejoin = p.rejoin
        val info = if (rejoin != null) track.rejoinInfo(rejoin) else track.info(along)
        _state.update { old ->
            // Op de route de richting van het traject (rustig, ook stilstaand); ernaast die van het toestel.
            // Gaat het toestel duidelijk tegen het traject in, dan wijst de pijl de echte kant op.
            val routeHeading = if (p.onRoute) track.bearingAt(along) else null
            val against = gpsBearing != null && routeHeading != null &&
                RouteTrack.angleBetween(gpsBearing, routeHeading) > 90f
            val heading = when {
                p.wrongWay -> gpsBearing ?: routeHeading?.let { (it + 180f) % 360f }
                against -> gpsBearing
                else -> routeHeading ?: gpsBearing
            } ?: old.heading
            val arrived = old.arrived || (info.next == null && p.onRoute)
            old.copy(
                position = fix,
                along = along,
                onRoute = p.onRoute,
                offset = p.offset,
                rejoin = rejoin,
                started = p.startAlong != null,
                heading = heading,
                wrongWay = p.wrongWay && !old.arrived,
                routeHeading = routeHeading,
                info = info,
                arrived = arrived,
                ridden = if (old.arrived) old.ridden else p.startAlong?.let { (along - it).coerceAtLeast(0.0) } ?: 0.0,
            )
        }
    }
}
