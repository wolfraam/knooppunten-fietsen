package nl.fietsknooppunt.ui.navigate

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.StateFlow
import nl.fietsknooppunt.navigation.NavigateUiState
import nl.fietsknooppunt.navigation.NavigationSession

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

    fun pause() = session.pause()

    fun resume() = session.resume()

    override fun onCleared() = session.stop(routeId)
}
