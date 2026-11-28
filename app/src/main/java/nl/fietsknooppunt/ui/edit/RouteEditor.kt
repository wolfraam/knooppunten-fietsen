package nl.fietsknooppunt.ui.edit

import nl.fietsknooppunt.data.RoutePoint

/**
 * Zoekt de kortste route over het netwerk van `from` naar `to`, inclusief beide uiteinden,
 * zonder langs de knooppunten in `avoid` te gaan; null als er geen route is.
 */
fun interface Router {
    fun route(from: Long, to: Long, avoid: Set<Long>): List<Long>?
}

/**
 * Toestand van het knooppunten-bewerkscherm (ontwerp A).
 *
 * De route bestaat uit zelfgekozen punten met daartussen automatisch ingevulde punten
 * (de kortste route over het netwerk). Automatische punten staan altijd tussen twee
 * zelfgekozen punten; bij elke wijziging wordt alleen het stuk tussen de twee
 * omliggende zelfgekozen punten opnieuw berekend.
 *
 * Een nieuw knooppunt komt standaard achteraan. Tussenvoegen is een aparte, tijdelijke keuze
 * ([RouteEditor.insertAfter], [RouteEditor.insertAtStart]); na één knooppunt gaat het weer achteraan verder.
 *
 * @param route de punten van de route, in volgorde.
 * @param insertAt waar het volgende knooppunt komt: index in [route], of `null` voor "achteraan".
 * @param history eerdere versies van [route], voor ongedaan maken.
 * @param lastAdded index van het laatst toegevoegde punt (om het even op te laten lichten).
 * @param locked zoveel punten vooraan liggen vast: tijdens het navigeren al gefietst. Die worden niet
 *   verwijderd of vervangen; het laatste ervan geldt als vast punt waar het komende stuk op aansluit,
 *   ook als het een automatisch tussenpunt is.
 */
data class EditState(
    val route: List<RoutePoint> = emptyList(),
    val insertAt: Int? = null,
    val history: List<List<RoutePoint>> = emptyList(),
    val lastAdded: Int? = null,
    val locked: Int = 0,
) {
    /** De knooppunt-id's van de route, in volgorde. */
    val points: List<Long> = route.map { it.id }

    /** Index van het laatste vaste punt (geldt als zelfgekozen), of -1. */
    val pinned: Int get() = locked.coerceAtMost(route.size) - 1

    /** De werkelijke invoegpositie, 0..points.size. */
    val position: Int get() = insertAt ?: points.size
    /** Er is een vorige versie, en daarin liep wat je intussen gefietst hebt hetzelfde. */
    val canUndo: Boolean get() = history.lastOrNull()?.let(::startsWithLocked) == true

    /** [other] begint met dezelfde vaste punten als deze route. */
    fun startsWithLocked(other: List<RoutePoint>): Boolean {
        val n = locked.coerceAtMost(route.size)
        return other.size >= n && (0 until n).all { other[it].id == route[it].id }
    }

    /** Het knooppunt direct vóór en na de invoegpositie (kan een automatisch punt zijn). */
    val before: Long? get() = points.getOrNull(position - 1)
    val after: Long? get() = points.getOrNull(position)

    /** Er wordt tussengevoegd; anders komt een nieuw knooppunt achteraan. */
    val inserting: Boolean get() = insertAt != null

    /** Index van het zelfgekozen punt vóór de invoegpositie, of -1. */
    val anchorBeforeIndex: Int get() = route.manualBefore(position, pinned)

    /**
     * Index van het eerste zelfgekozen punt vanaf de invoegpositie, of de lengte van de route.
     * De automatische punten tussen [anchorBeforeIndex] en deze index worden bij invoegen opnieuw berekend.
     */
    val anchorAfterIndex: Int get() = route.manualFrom(position, pinned)

    /** De zelfgekozen punten waar het nieuwe knooppunt tussen komt. */
    val anchorBefore: Long? get() = route.getOrNull(anchorBeforeIndex)?.id
    val anchorAfter: Long? get() = route.getOrNull(anchorAfterIndex)?.id
}

sealed interface AddResult {
    /**
     * @param filled aantal automatisch ingevulde punten in het herberekende stuk.
     * @param unreachable er was geen verbinding over het netwerk; het knooppunt is los toegevoegd.
     */
    data class Added(val state: EditState, val filled: Int = 0, val unreachable: Boolean = false) : AddResult
    /** Het knooppunt is al het zelfgekozen punt direct vóór of na de invoegpositie. */
    data object SameAsNeighbour : AddResult
}

/**
 * @param rerouted een automatisch punt is verwijderd en de route loopt nu om.
 * @param noDetour een automatisch punt is verwijderd, maar er is geen andere route; de lijn loopt daar nu recht.
 */
data class RemoveResult(val state: EditState, val rerouted: Boolean = false, val noDetour: Boolean = false)

object RouteEditor {
    private const val MAX_HISTORY = 50

    /**
     * Voegt [id] als zelfgekozen punt in op de invoegpositie. Het stuk tussen het vorige en
     * volgende zelfgekozen punt wordt opnieuw ingevuld via [id].
     */
    fun add(state: EditState, id: Long, router: Router? = null): AddResult {
        val route = state.route
        val pos = state.position
        val p = route.manualBefore(pos, state.pinned)
        val q = route.manualFrom(pos, state.pinned)
        val prev = route.getOrNull(p)?.id
        val next = route.getOrNull(q)?.id
        if (prev == id || next == id) return AddResult.SameAsNeighbour

        var unreachable = false
        fun via(a: Long?, b: Long?): List<RoutePoint> {
            if (a == null || b == null) return emptyList()
            return fill(router, a, b) ?: emptyList<RoutePoint>().also { unreachable = true }
        }
        val viaBefore = via(prev, id)
        val viaAfter = via(id, next)
        val newRoute = route.subList(0, p + 1) + viaBefore + RoutePoint(id) + viaAfter + route.subList(q, route.size)
        val index = p + 1 + viaBefore.size
        return AddResult.Added(
            state.copy(
                route = newRoute,
                // Na tussenvoegen gaat de positie terug naar het einde: daar bouw je meestal verder.
                insertAt = null,
                history = state.pushHistory(),
                lastAdded = index,
            ),
            filled = viaBefore.size + viaAfter.size,
            unreachable = unreachable,
        )
    }

    /**
     * Verwijdert het punt op [index]. Een zelfgekozen punt verdwijnt samen met de automatische
     * punten eromheen, en het gat wordt opnieuw ingevuld. Een automatisch punt wordt vermeden:
     * de route tussen de omliggende zelfgekozen punten wordt opnieuw berekend zonder dat knooppunt.
     */
    fun remove(state: EditState, index: Int, router: Router? = null): RemoveResult {
        val route = state.route
        // Al gefietst: ligt vast.
        if (index !in route.indices || index < state.locked) return RemoveResult(state)
        val point = route[index]
        val p = route.manualBefore(index, state.pinned)
        val q = route.manualFrom(index + 1, state.pinned)
        val prev = route.getOrNull(p)?.id
        val next = route.getOrNull(q)?.id
        var rerouted = false
        var noDetour = false
        val segment: List<RoutePoint> = when {
            prev == null || next == null -> emptyList()
            !point.auto -> fill(router, prev, next).orEmpty()
            else -> {
                val detour = if (router == null) null else fill(router, prev, next, avoid = setOf(point.id))
                if (detour != null) rerouted = true else noDetour = true
                detour ?: route.subList(p + 1, q).filterIndexed { i, _ -> p + 1 + i != index }
            }
        }
        val newRoute = route.subList(0, p + 1) + segment + route.subList(q, route.size)

        // De invoegpositie schuift mee; lag hij in het vervangen stuk, dan komt hij direct na het vorige punt.
        val start = p + 1
        var insertAt = state.insertAt?.let { at ->
            when {
                at <= start -> at
                at >= q -> at + segment.size - (q - start)
                else -> start
            }
        }
        if (insertAt != null && insertAt >= newRoute.size) insertAt = null
        return RemoveResult(
            state.copy(route = newRoute, insertAt = insertAt, history = state.pushHistory(), lastAdded = null),
            rerouted = rerouted,
            noDetour = noDetour,
        )
    }

    /** Tussenvoegen direct na het zelfgekozen punt op [index] (en de automatische punten erna). */
    fun insertAfter(state: EditState, index: Int): EditState =
        setInsertPosition(state, state.route.manualFrom(index + 1, state.pinned))

    /** Tussenvoegen vóór het begin van de route. */
    fun insertAtStart(state: EditState): EditState = setInsertPosition(state, 0)

    /** Stopt met tussenvoegen: het volgende knooppunt komt weer achteraan. */
    fun appendAtEnd(state: EditState): EditState = setInsertPosition(state, state.points.size)

    /** Zet de invoegpositie; [index] gelijk aan de lengte betekent "achteraan". Nooit tussen de vaste punten. */
    fun setInsertPosition(state: EditState, index: Int): EditState {
        val clamped = index.coerceIn(state.locked.coerceAtMost(state.points.size), state.points.size)
        return state.copy(insertAt = if (clamped == state.points.size) null else clamped, lastAdded = null)
    }

    fun undo(state: EditState): EditState {
        val previous = state.history.lastOrNull() ?: return state
        // Niet terug naar een versie waarin wat je intussen gefietst hebt anders liep.
        if (!state.startsWithLocked(previous)) return state
        return state.copy(route = previous, insertAt = null, history = state.history.dropLast(1), lastAdded = null)
    }

    /** De automatische punten tussen [a] en [b]; leeg zonder [router], null als er geen route is. */
    private fun fill(router: Router?, a: Long, b: Long, avoid: Set<Long> = emptySet()): List<RoutePoint>? {
        if (router == null) return emptyList()
        val r = router.route(a, b, avoid) ?: return null
        return if (r.size <= 2) emptyList() else r.subList(1, r.size - 1).map { RoutePoint(it, auto = true) }
    }

    private fun EditState.pushHistory(): List<List<RoutePoint>> = (history + listOf(route)).takeLast(MAX_HISTORY)
}

/** Index van het laatste zelfgekozen punt vóór [index], of -1. Het punt op [pinned] telt als zelfgekozen. */
internal fun List<RoutePoint>.manualBefore(index: Int, pinned: Int = -1): Int {
    var i = index - 1
    while (i >= 0 && this[i].auto && i != pinned) i--
    return i
}

/** Index van het eerste zelfgekozen punt vanaf [index], of de lengte van de lijst. Het punt op [pinned] telt als zelfgekozen. */
internal fun List<RoutePoint>.manualFrom(index: Int, pinned: Int = -1): Int {
    var i = index
    while (i < size && this[i].auto && i != pinned) i++
    return i
}
