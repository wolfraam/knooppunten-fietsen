package nl.fietsknooppunt.navigation

import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import nl.fietsknooppunt.data.KnooppuntRepository
import nl.fietsknooppunt.data.RouteDao

/** Of de locatie binnenkomt; toestemming bepaalt het navigatiescherm zelf. */
enum class LocationStatus { OK, DISABLED }

data class NavigateUiState(
    /** De route die genavigeerd wordt; null als er geen navigatie loopt. */
    val routeId: Long? = null,
    val loading: Boolean = true,
    val routeName: String = "",
    /** null na het laden als de route geen (bekende) knooppunten heeft. */
    val track: RouteTrack? = null,
    val locationStatus: LocationStatus = LocationStatus.OK,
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
    /** Afgelegde afstand en snelheden van deze rit. */
    val trip: TripStats = TripStats(),
)

/**
 * De lopende navigatie, los van het scherm: posities komen van de voorgrondservice, zodat de
 * navigatie ook doorloopt met het scherm uit of in een andere app. Er loopt hooguit één navigatie.
 */
class NavigationSession(
    private val scope: CoroutineScope,
    private val dao: RouteDao,
    private val knooppunten: KnooppuntRepository,
    /** Monotone klok in milliseconden, voor de rijtijd. */
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
) {
    private val _state = MutableStateFlow(NavigateUiState(loading = false))
    val state: StateFlow<NavigateUiState> = _state.asStateFlow()

    private var progress: RouteProgress? = null
    /** Posities die binnenkomen terwijl het netwerk nog laadt; de laatste wordt daarna verwerkt. */
    private var pending: Triple<Fix, Float?, Float?>? = null
    private var loadJob: Job? = null
    private var meter = TripMeter()

    /** Begint met navigeren over [routeId]; loopt die al, dan gaat hij gewoon verder. */
    fun start(routeId: Long) {
        if (_state.value.routeId == routeId) return
        loadJob?.cancel()
        progress = null
        pending = null
        meter = TripMeter()
        _state.value = NavigateUiState(routeId = routeId)
        loadJob = scope.launch {
            val network = knooppunten.network()
            val route = dao.get(routeId)
            val track = route?.let { RouteTrack.build(network, it.nodeIds) }?.takeIf { it.knooppunten.size >= 2 }
            progress = track?.let(::RouteProgress)
            _state.update { it.copy(loading = false, routeName = route?.name.orEmpty(), track = track) }
            pending?.let { (fix, bearing, speed) -> onLocation(fix, bearing, speed) }
            pending = null
        }
    }

    /** Stopt de navigatie; met [routeId] alleen als die route nog genavigeerd wordt. */
    fun stop(routeId: Long? = null) {
        if (routeId != null && _state.value.routeId != routeId) return
        loadJob?.cancel()
        progress = null
        pending = null
        meter = TripMeter()
        _state.value = NavigateUiState(loading = false)
    }

    fun onLocationStatus(status: LocationStatus) {
        if (_state.value.routeId != null) _state.update { it.copy(locationStatus = status) }
    }

    /** Rit pauzeren: de tijd en afstand tellen niet mee, zodat het gemiddelde niet daalt. */
    fun pause() {
        if (_state.value.routeId == null) return
        meter.pause(clock())
        _state.update { it.copy(trip = meter.stats(clock())) }
    }

    fun resume() {
        if (_state.value.routeId == null) return
        meter.resume(clock())
        _state.update { it.copy(trip = meter.stats(clock())) }
    }

    /**
     * Nieuwe positie; [gpsBearing] is de koers van het toestel als het beweegt, [speed] de
     * snelheid van het toestel in m/s als die bekend is.
     */
    fun onLocation(fix: Fix, gpsBearing: Float?, speed: Float? = null) {
        val current = _state.value
        if (current.routeId == null) return
        val p = progress ?: run {
            if (current.loading) pending = Triple(fix, gpsBearing, speed)
            return
        }
        val now = clock()
        meter.onFix(fix, speed, now)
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
            if (arrived) meter.finish(now)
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
                trip = meter.stats(now),
            )
        }
    }
}
