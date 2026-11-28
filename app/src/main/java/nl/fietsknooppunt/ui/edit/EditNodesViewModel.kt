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
import nl.fietsknooppunt.data.AppSettings
import nl.fietsknooppunt.data.Knooppunt
import nl.fietsknooppunt.data.KnooppuntNetwork
import nl.fietsknooppunt.data.KnooppuntRepository
import nl.fietsknooppunt.data.Place
import nl.fietsknooppunt.data.PlaceIndex
import nl.fietsknooppunt.data.PlaceRepository
import nl.fietsknooppunt.data.MapArea
import nl.fietsknooppunt.data.RouteDao
import nl.fietsknooppunt.data.RouteNames
import nl.fietsknooppunt.data.autoMask
import nl.fietsknooppunt.data.points
import nl.fietsknooppunt.navigation.NavigateUiState
import nl.fietsknooppunt.navigation.NavigationSession

data class EditNodesUiState(
    val loading: Boolean = true,
    val routeName: String = "",
    /** Er is in dit scherm iets veranderd (en dus bewaard). */
    val saved: Boolean = false,
    val network: KnooppuntNetwork? = null,
    val edit: EditState = EditState(),
    /** Eenmalige melding (snackbar); wordt gewist met [EditNodesViewModel.messageShown]. */
    val message: String? = null,
    val search: PlaceSearchState = PlaceSearchState(),
    /** Speld op de laatst gekozen plaats; blijft tot een nieuwe zoekopdracht, een tik erop of het sluiten van het scherm. */
    val pin: PinRequest? = null,
    /** Geopend vanuit het navigeren en de navigatie loopt nog: wat er nu komt. */
    val nav: EditNavState? = null,
)

/** Waar je bent als de route tijdens het navigeren wordt aangepast. */
data class EditNavState(
    /** Het volgende knooppunt en de afstand ernaartoe; null zolang de positie nog niet bekend is. */
    val nextRef: String?,
    val distanceToNext: Double,
)

data class PlaceSearchState(
    val open: Boolean = false,
    /** Eerste keer zonder bekend kaartgebied: "Waar wil je fietsen?" in plaats van een kale zoekbalk. */
    val intro: Boolean = false,
    /** De plaatsenlijst wordt nog geladen. */
    val loading: Boolean = false,
    val query: String = "",
    val results: List<Place> = emptyList(),
)

class EditNodesViewModel(
    private val routeId: Long,
    /** Net aangemaakt vanuit de lijst: zonder knooppunten verlaten gooit de route weer weg. */
    private val isNew: Boolean,
    private val dao: RouteDao,
    private val knooppunten: KnooppuntRepository,
    private val plaatsen: PlaceRepository,
    private val settings: AppSettings,
    /** Geopend vanuit het navigeren: de lopende navigatie, die na het aanpassen de nieuwe route overneemt. */
    private val navigation: NavigationSession? = null,
) : ViewModel() {

    /** Waar de kaart begint als de route nog leeg is: het laatst bekeken gebied, als dat er is. */
    val lastArea: MapArea? = settings.lastEditArea

    /** De naam volgt de route zolang de gebruiker zelf geen naam heeft gekozen. */
    private var autoName = false

    private val _state = MutableStateFlow(EditNodesUiState())
    val state: StateFlow<EditNodesUiState> = _state.asStateFlow()

    /** Kortste route over het netwerk; beschikbaar zodra het netwerk geladen is. */
    private var router: Router? = null

    init {
        viewModelScope.launch {
            val network = knooppunten.network()
            val route = dao.get(routeId)
            router = Router { a, b, avoid -> network.shortestRoute(a, b, avoid) }
            autoName = route?.autoName == true
            _state.value = EditNodesUiState(
                loading = false,
                routeName = route?.name.orEmpty(),
                network = network,
                edit = EditState(route = route?.points().orEmpty()),
            )
            navigation?.state?.collect(::onNavigation)
        }
    }

    /** Navigatie geopend: wat je gefietst hebt ligt vast, en het volgende knooppunt staat op de kaart. */
    private fun onNavigation(nav: NavigateUiState) {
        if (nav.routeId != routeId || nav.track == null) {
            _state.update { it.copy(nav = null, edit = it.edit.copy(locked = 0)) }
            return
        }
        val info = nav.info
        val next = info?.next?.let { nav.track.knooppunten[it].ref }
        _state.update { ui ->
            val edit = ui.edit
            val passed = nav.passedPoints.coerceAtMost(edit.route.size)
            // De navigatie kent nog de route van vóór het aanpassen: alleen vastzetten wat in beide hetzelfde is.
            val same = nav.routeNodeIds.size >= passed && (0 until passed).all { nav.routeNodeIds[it] == edit.points[it] }
            val locked = if (same) passed else edit.locked
            var newEdit = edit.copy(locked = locked)
            val at = newEdit.insertAt
            if (at != null && at < locked) newEdit = RouteEditor.setInsertPosition(newEdit, at)
            ui.copy(
                nav = EditNavState(nextRef = next, distanceToNext = info?.distanceToNext ?: 0.0),
                edit = newEdit,
            )
        }
    }

    fun refOf(id: Long): String = _state.value.network?.get(id)?.ref ?: "?"

    fun onKnooppuntTapped(k: Knooppunt) {
        val edit = _state.value.edit
        val place = if (edit.inserting) insertPlace(edit) else null
        when (val result = RouteEditor.add(edit, k.id, router)) {
            is AddResult.Added -> {
                apply(result.state)
                val message = when {
                    result.unreachable -> "Geen verbinding over het netwerk naar ${k.ref}"
                    place != null -> "${k.ref} ingevoegd $place"
                    result.filled == 1 -> "1 tussenliggend knooppunt ingevuld"
                    result.filled > 1 -> "${result.filled} tussenliggende knooppunten ingevuld"
                    else -> null
                }
                if (message != null) _state.update { it.copy(message = message) }
            }
            AddResult.SameAsNeighbour -> _state.update { it.copy(message = "Knooppunt ${k.ref} staat al direct voor of na deze plek") }
        }
    }

    /** Waar tussengevoegd wordt, als tekst: "tussen 12 en 45" of "vóór 12". */
    fun insertPlace(edit: EditState): String {
        val before = edit.anchorBefore
        val after = edit.anchorAfter
        return when {
            before != null && after != null -> "tussen ${refOf(before)} en ${refOf(after)}"
            after != null -> "vóór ${refOf(after)}"
            before != null -> "na ${refOf(before)}"
            else -> "als eerste"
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

    /** Tussenvoegen na het zelfgekozen punt op [index]. */
    fun insertAfter(index: Int) = _state.update { it.copy(edit = RouteEditor.insertAfter(it.edit, index)) }

    fun insertAtStart() = _state.update { it.copy(edit = RouteEditor.insertAtStart(it.edit)) }

    fun cancelInsert() = _state.update { it.copy(edit = RouteEditor.appendAtEnd(it.edit)) }

    fun undo() = apply(RouteEditor.undo(_state.value.edit))

    fun messageShown() = _state.update { it.copy(message = null) }

    private var placeIndex: PlaceIndex? = null
    private var centerLat: Double? = null
    private var centerLon: Double? = null

    fun onMapCenter(lat: Double, lon: Double, zoom: Double) {
        centerLat = lat
        centerLon = lon
        // Alleen als er knooppunten te zien waren: een uitgezoomd beeld van heel Nederland is geen beginpunt.
        if (zoom >= EditMapLayers.MIN_ZOOM_NETWORK) settings.lastEditArea = MapArea(lat, lon, zoom)
    }

    /**
     * Opent het zoekscherm; de vorige zoekterm blijft staan, met verse volgorde voor het huidige kaartbeeld.
     * @param intro als welkom: de kaart weet nog niet waar de gebruiker wil fietsen.
     */
    fun openSearch(intro: Boolean = false) {
        _state.update { it.copy(search = it.search.copy(open = true, intro = intro, loading = placeIndex == null)) }
        if (placeIndex != null) {
            onSearchQuery(_state.value.search.query)
            return
        }
        viewModelScope.launch {
            placeIndex = plaatsen.index()
            _state.update { it.copy(search = it.search.copy(loading = false)) }
            onSearchQuery(_state.value.search.query)
        }
    }

    fun onSearchQuery(query: String) {
        // Doorzoeken van een paar duizend namen duurt minder dan een milliseconde of wat: gewoon direct.
        val results = placeIndex?.search(query, centerLat, centerLon).orEmpty()
        _state.update { it.copy(search = it.search.copy(query = query, results = results)) }
    }

    fun closeSearch() = _state.update { it.copy(search = it.search.copy(open = false, intro = false)) }

    fun onPlacePicked(place: Place) = _state.update {
        it.copy(search = it.search.copy(open = false, intro = false), pin = PinRequest(place))
    }

    fun clearPin() = _state.update { it.copy(pin = null) }

    private fun apply(edit: EditState) {
        val changed = edit.route != _state.value.edit.route
        _state.update { it.copy(edit = edit, saved = it.saved || changed) }
        if (changed) {
            // Niet annuleerbaar: de wijziging moet ook bewaard worden als het scherm direct sluit.
            // De mutex houdt de schrijfacties in volgorde.
            viewModelScope.launch {
                withContext(NonCancellable) {
                    writeLock.withLock {
                        dao.updateNodes(routeId, edit.points, edit.route.autoMask())
                        if (autoName) {
                            val name = autoNameFor(edit.points)
                            dao.setAutoName(routeId, name)
                            _state.update { it.copy(routeName = name) }
                        }
                    }
                }
            }
        }
    }

    /** "Hilversum – Baarn" voor de route [points]; "Nieuwe route" zolang er geen twee punten zijn. */
    private suspend fun autoNameFor(points: List<Long>): String {
        val network = _state.value.network ?: return RouteNames.NEW
        val first = points.firstOrNull()?.let { network[it] }
        val last = points.lastOrNull()?.let { network[it] }
        if (points.size < 2 || first == null || last == null) return RouteNames.NEW
        return RouteNames.name(plaatsen.index(), first.lat to first.lon, last.lat to last.lon, first.ref, last.ref)
    }

    /**
     * Scherm verlaten. Een nieuwe route waar niets in is gezet wordt weer weggegooid;
     * [onDone] krijgt dan `true`.
     */
    fun leave(onDone: (discarded: Boolean) -> Unit) {
        val discard = isNew && _state.value.edit.points.isEmpty() && !_state.value.loading
        if (discard) {
            viewModelScope.launch {
                withContext(NonCancellable) { writeLock.withLock { dao.delete(routeId) } }
            }
        }
        if (navigation != null) {
            // Na de laatste schrijfactie de navigatie de aangepaste route laten oppakken.
            viewModelScope.launch {
                withContext(NonCancellable) {
                    writeLock.withLock { }
                    navigation.refresh(routeId)
                }
            }
        }
        onDone(discard)
    }

    private val writeLock = Mutex()
}
