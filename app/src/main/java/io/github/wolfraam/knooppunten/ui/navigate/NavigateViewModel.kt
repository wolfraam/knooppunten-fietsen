package io.github.wolfraam.knooppunten.ui.navigate

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.StateFlow
import io.github.wolfraam.knooppunten.navigation.NavigateUiState
import io.github.wolfraam.knooppunten.navigation.NavigationSession

/**
 * Koppelt het navigatiescherm aan de [NavigationSession]. Het scherm verlaten (terug, Stoppen)
 * stopt de navigatie; de app op de achtergrond zetten niet.
 */
class NavigateViewModel(private val routeId: Long, private val session: NavigationSession) : ViewModel() {
    val state: StateFlow<NavigateUiState> = session.state

    init {
        session.start(routeId)
    }

    /** De navigatie van dit scherm is van buitenaf gestopt (knop in de melding). */
    fun isStopped(ui: NavigateUiState): Boolean = ui.routeId != routeId

    fun stop() = session.stop(routeId)

    override fun onCleared() = session.stop(routeId)
}
