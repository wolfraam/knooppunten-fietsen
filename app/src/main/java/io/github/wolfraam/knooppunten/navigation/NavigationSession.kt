package io.github.wolfraam.knooppunten.navigation

import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import io.github.wolfraam.knooppunten.data.KnooppuntNetwork
import io.github.wolfraam.knooppunten.data.KnooppuntRepository
import io.github.wolfraam.knooppunten.data.RouteDao

/** Of de locatie binnenkomt; toestemming bepaalt het navigatiescherm zelf. */
enum class LocationStatus { OK, DISABLED }

data class NavigateUiState(
    /** De route die genavigeerd wordt; null als er geen navigatie loopt. */
    val routeId: Long? = null,
    val loading: Boolean = true,
    val routeName: String = "",
    /** null na het laden als de route geen (bekende) knooppunten heeft. */
    val track: RouteTrack? = null,
    /** Het hele knooppuntennetwerk, voor de knooppunten naast de route op de kaart; null tot het geladen is. */
    val network: KnooppuntNetwork? = null,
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
    /** Koers van het toestel bij de laatste positie (graden vanaf noord); null als het (bijna) stilstaat. */
    val gpsHeading: Float? = null,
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
    /**
     * Zoveel punten vooraan de opgeslagen route (knooppunt-id's, ook tussenpunten) zijn al gefietst;
     * die liggen vast bij het aanpassen van de route tijdens het navigeren.
     */
    val passedPoints: Int = 0,
    /** De knooppunt-id's van de route zoals die nu genavigeerd wordt. */
    val routeNodeIds: List<Long> = emptyList(),
) {
    /**
     * Wat je gefietst hebt, voor bij aankomst: hetzelfde getal als bij "Afgelegd" (ook de weg naar de route en
     * omwegen tellen mee). Heeft de ritmeter niets gemeten, dan de afstand langs de route.
     */
    val riddenTotal: Double get() = trip.distance.takeIf { it > 0.0 } ?: ridden
}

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
    /** De knooppunt-id's waaruit het huidige traject is gebouwd. */
    private var loadedNodeIds: List<Long>? = null
    /** De laatste positie met koers, om na het opnieuw laden van de route meteen bij te werken. */
    private var lastFix: Pair<Fix, Float?>? = null

    /** Begint met navigeren over [routeId]; loopt die al, dan gaat hij gewoon verder. */
    fun start(routeId: Long) {
        if (_state.value.routeId == routeId) return
        loadJob?.cancel()
        progress = null
        pending = null
        lastFix = null
        loadedNodeIds = null
        meter = TripMeter()
        _state.value = NavigateUiState(routeId = routeId)
        loadJob = scope.launch {
            val network = knooppunten.network()
            val route = dao.get(routeId)
            val track = route?.let { RouteTrack.build(network, it.nodeIds) }?.takeIf { it.knooppunten.size >= 2 }
            loadedNodeIds = route?.nodeIds
            progress = track?.let(::RouteProgress)
            _state.update {
                it.copy(
                    loading = false,
                    routeName = route?.name.orEmpty(),
                    track = track,
                    network = network,
                    routeNodeIds = route?.nodeIds.orEmpty(),
                )
            }
            pending?.let { (fix, bearing, speed) -> onLocation(fix, bearing, speed) }
            pending = null
        }
    }

    /**
     * Laadt de route opnieuw als die intussen is aangepast (tijdens het navigeren). De rit loopt door:
     * afgelegde afstand en snelheden blijven, en de plek op de route wordt meegenomen zolang het
     * stuk waar je bent niet veranderd is. Anders zoekt de navigatie verder vanaf het laatste
     * knooppunt dat beide routes gemeen hebben.
     */
    fun refresh(routeId: Long) {
        if (_state.value.routeId != routeId || _state.value.loading) return
        scope.launch {
            val network = _state.value.network ?: knooppunten.network()
            val route = dao.get(routeId) ?: return@launch
            if (_state.value.routeId != routeId || route.nodeIds == loadedNodeIds) return@launch
            val old = progress
            val track = RouteTrack.build(network, route.nodeIds)?.takeIf { it.knooppunten.size >= 2 }
            loadedNodeIds = route.nodeIds
            progress = track?.let { new ->
                RouteProgress(new).also { p ->
                    val along = old?.along
                    if (old != null && along != null) resumeOn(old, p, along)
                }
            }
            _state.update {
                it.copy(
                    routeName = route.name,
                    track = track,
                    info = null,
                    rejoin = null,
                    wrongWay = false,
                    arrived = false,
                    passedPoints = 0,
                    routeNodeIds = route.nodeIds,
                )
            }
            lastFix?.let { (fix, bearing) -> recompute(fix, bearing) }
        }
    }

    /** Zet de voortgang van [old] over op [new], via de knooppunten die vooraan in beide routes gelijk zijn. */
    private fun resumeOn(old: RouteProgress, new: RouteProgress, along: Double) {
        val a = old.track.knooppunten
        val b = new.track.knooppunten
        var common = 0
        while (common < a.size && common < b.size && a[common].id == b[common].id) common++
        if (common == 0) return
        // Tot en met het laatste gemeenschappelijke knooppunt is het traject hetzelfde.
        val sameUntil = old.track.nodeAlong[common - 1]
        val at = if (along <= sameUntil) along else new.track.nodeAlong[common - 1]
        new.resume(at, old.startAlong)
    }

    /** Stopt de navigatie; met [routeId] alleen als die route nog genavigeerd wordt. */
    fun stop(routeId: Long? = null) {
        if (routeId != null && _state.value.routeId != routeId) return
        loadJob?.cancel()
        progress = null
        pending = null
        lastFix = null
        loadedNodeIds = null
        meter = TripMeter()
        _state.value = NavigateUiState(loading = false)
    }

    fun onLocationStatus(status: LocationStatus) {
        if (_state.value.routeId != null) _state.update { it.copy(locationStatus = status) }
    }

    /**
     * Nieuwe positie; [gpsBearing] is de koers van het toestel als het beweegt, [speed] de
     * snelheid van het toestel in m/s als die bekend is.
     */
    fun onLocation(fix: Fix, gpsBearing: Float?, speed: Float? = null) {
        val current = _state.value
        if (current.routeId == null) return
        if (progress == null) {
            if (current.loading) pending = Triple(fix, gpsBearing, speed)
            return
        }
        meter.onFix(fix, speed, clock())
        lastFix = fix to gpsBearing
        recompute(fix, gpsBearing)
    }

    /** Werkt de voortgang en wat er getoond wordt bij voor [fix]. */
    private fun recompute(fix: Fix, gpsBearing: Float?) {
        val p = progress ?: return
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
            if (arrived) meter.finish()
            val started = p.startAlong != null
            old.copy(
                position = fix,
                along = along,
                onRoute = p.onRoute,
                offset = p.offset,
                rejoin = rejoin,
                started = started,
                heading = heading,
                gpsHeading = gpsBearing,
                wrongWay = p.wrongWay && !old.arrived,
                routeHeading = routeHeading,
                info = info,
                arrived = arrived,
                ridden = if (old.arrived) old.ridden else p.startAlong?.let { (along - it).coerceAtLeast(0.0) } ?: 0.0,
                trip = meter.stats(),
                passedPoints = passedPoints(track, info, started, arrived),
            )
        }
    }

    /** Hoeveel punten van de opgeslagen route je al gehad hebt: tot en met het knooppunt vóór het volgende. */
    private fun passedPoints(track: RouteTrack, info: NavInfo, started: Boolean, arrived: Boolean): Int {
        if (!started) return 0
        val ids = loadedNodeIds ?: return 0
        val next = info.next
        return when {
            arrived || next == null -> ids.size
            next == 0 -> 0
            else -> track.sourceIndex[next - 1] + 1
        }
    }
}
