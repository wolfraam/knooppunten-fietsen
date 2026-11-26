package nl.fietsknooppunt.ui.edit

/**
 * Toestand van het knooppunten-bewerkscherm (ontwerp A).
 *
 * @param points de knooppunt-id's van de route, in volgorde.
 * @param insertAt waar het volgende knooppunt komt: index in [points], of `null` voor "aan het einde".
 * @param history eerdere versies van [points], voor ongedaan maken.
 * @param lastAdded index van het laatst toegevoegde punt (om het even op te laten lichten).
 */
data class EditState(
    val points: List<Long> = emptyList(),
    val insertAt: Int? = null,
    val history: List<List<Long>> = emptyList(),
    val lastAdded: Int? = null,
) {
    /** De werkelijke invoegpositie, 0..points.size. */
    val position: Int get() = insertAt ?: points.size
    val canUndo: Boolean get() = history.isNotEmpty()

    /** Het knooppunt vóór en na de invoegpositie, voor suggesties en de gestippelde lijn op de kaart. */
    val before: Long? get() = points.getOrNull(position - 1)
    val after: Long? get() = points.getOrNull(position)
}

sealed interface AddResult {
    data class Added(val state: EditState) : AddResult
    /** Het knooppunt ligt al direct vóór of na de invoegpositie. */
    data object SameAsNeighbour : AddResult
}

object RouteEditor {
    private const val MAX_HISTORY = 50

    fun add(state: EditState, id: Long): AddResult {
        val pos = state.position
        if (state.before == id || state.after == id) return AddResult.SameAsNeighbour
        val points = state.points.toMutableList().apply { add(pos, id) }
        return AddResult.Added(
            state.copy(
                points = points,
                // Bij invoegen tussen twee punten blijft de positie achter het nieuwe punt staan,
                // zodat je meerdere punten achter elkaar kunt tussenvoegen.
                insertAt = state.insertAt?.let { pos + 1 },
                history = state.pushHistory(),
                lastAdded = pos,
            )
        )
    }

    fun remove(state: EditState, index: Int): EditState {
        if (index !in state.points.indices) return state
        val points = state.points.toMutableList().apply { removeAt(index) }
        var insertAt = state.insertAt
        if (insertAt != null && index < insertAt) insertAt -= 1
        if (insertAt != null && insertAt >= points.size) insertAt = null
        return state.copy(points = points, insertAt = insertAt, history = state.pushHistory(), lastAdded = null)
    }

    /** Zet de invoegpositie; [index] gelijk aan de lengte betekent "aan het einde". */
    fun setInsertPosition(state: EditState, index: Int): EditState {
        val clamped = index.coerceIn(0, state.points.size)
        return state.copy(insertAt = if (clamped == state.points.size) null else clamped, lastAdded = null)
    }

    fun undo(state: EditState): EditState {
        val previous = state.history.lastOrNull() ?: return state
        return state.copy(points = previous, insertAt = null, history = state.history.dropLast(1), lastAdded = null)
    }

    private fun EditState.pushHistory(): List<List<Long>> = (history + listOf(points)).takeLast(MAX_HISTORY)
}
