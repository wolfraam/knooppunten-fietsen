package nl.fietsknooppunt

import nl.fietsknooppunt.data.KnooppuntNetwork
import nl.fietsknooppunt.data.Route
import nl.fietsknooppunt.data.RoutePoint
import nl.fietsknooppunt.data.autoMask
import nl.fietsknooppunt.data.points
import nl.fietsknooppunt.ui.edit.AddResult
import nl.fietsknooppunt.ui.edit.EditState
import nl.fietsknooppunt.ui.edit.RouteEditor
import nl.fietsknooppunt.ui.edit.Router
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteEditorTest {
    private fun added(r: AddResult) = (r as AddResult.Added).state
    private fun manual(vararg ids: Long) = EditState(route = ids.map { RoutePoint(it) })
    private val EditState.autoIds get() = route.filter { it.auto }.map { it.id }

    /**
     * ```
     *                35 ──── 45
     *               /          \
     *   10 ── 20 ── 30 ── 40 ── 50        99 (los)
     * ```
     */
    private val network = KnooppuntNetwork.parse(
        sequenceOf(
            "N,10,10,52.000,5.000", "N,20,20,52.000,5.010", "N,30,30,52.000,5.020", "N,40,40,52.000,5.030",
            "N,50,50,52.000,5.040", "N,35,35,52.005,5.025", "N,45,45,52.005,5.035", "N,99,99,52.100,5.100",
            "E,10,20", "E,20,30", "E,30,40", "E,40,50", "E,30,35", "E,35,45", "E,45,50",
        )
    )
    private val router = Router { a, b, avoid -> network.shortestRoute(a, b, avoid) }

    private fun tenToFifty(): EditState {
        val s = added(RouteEditor.add(added(RouteEditor.add(EditState(), 10, router)), 50, router))
        assertEquals(listOf(10L, 20L, 30L, 40L, 50L), s.points)
        assertEquals(listOf(20L, 30L, 40L), s.autoIds)
        return s
    }

    @Test
    fun addAppendsAtEndByDefault() {
        val s = added(RouteEditor.add(manual(1, 2), 3))
        assertEquals(listOf(1L, 2L, 3L), s.points)
        assertNull(s.insertAt)
        assertEquals(2, s.lastAdded)
    }

    @Test
    fun addInsertsAtPositionThenReturnsToEnd() {
        val start = RouteEditor.setInsertPosition(manual(1, 2, 3), 1)
        val s1 = added(RouteEditor.add(start, 10))
        assertEquals(listOf(1L, 10L, 2L, 3L), s1.points)
        assertNull(s1.insertAt)
        assertEquals(3L, s1.before)
        val s2 = added(RouteEditor.add(s1, 11))
        assertEquals(listOf(1L, 10L, 2L, 3L, 11L), s2.points)
    }

    @Test
    fun addRejectsSameAsNeighbour() {
        val s = RouteEditor.setInsertPosition(manual(1, 2, 3), 1)
        assertEquals(AddResult.SameAsNeighbour, RouteEditor.add(s, 1))
        assertEquals(AddResult.SameAsNeighbour, RouteEditor.add(s, 2))
        // Een rondrit terug naar het startpunt mag wel.
        assertTrue(RouteEditor.add(manual(1, 2, 3), 1) is AddResult.Added)
        // Ook met automatische punten ertussen telt het vorige zelfgekozen punt.
        val t = RouteEditor.setInsertPosition(tenToFifty(), 2)
        assertEquals(AddResult.SameAsNeighbour, RouteEditor.add(t, 10, router))
        assertEquals(AddResult.SameAsNeighbour, RouteEditor.add(t, 50, router))
    }

    @Test
    fun addFillsGapWithShortestRoute() {
        val r = RouteEditor.add(manual(10), 40, router) as AddResult.Added
        assertEquals(listOf(10L, 20L, 30L, 40L), r.state.points)
        assertEquals(2, r.filled)
        assertEquals(3, r.state.lastAdded)
        assertEquals(listOf(20L, 30L), r.state.autoIds)
        // Direct verbonden: niets in te vullen.
        assertEquals(0, (RouteEditor.add(r.state, 50, router) as AddResult.Added).filled)
    }

    @Test
    fun insertingInAutomaticStretchReplacesIt() {
        // Het voorbeeld: 10 → 50 gaat onderlangs; tussen 30 en 40 kiezen we 35 en daarna 45.
        val start = RouteEditor.setInsertPosition(tenToFifty(), 3)
        val s1 = added(RouteEditor.add(start, 35, router))
        assertEquals(listOf(10L, 20L, 30L, 35L, 45L, 50L), s1.points)
        assertEquals(listOf(20L, 30L, 45L), s1.autoIds)
        assertEquals(3, s1.lastAdded)
        assertNull(s1.insertAt)
        // Weer achter 35 invoegen en 45 tikken maakt het automatische punt zelfgekozen, zonder omweg.
        val s2 = added(RouteEditor.add(RouteEditor.setInsertPosition(s1, 4), 45, router))
        assertEquals(listOf(10L, 20L, 30L, 35L, 45L, 50L), s2.points)
        assertEquals(listOf(20L, 30L), s2.autoIds)
        // Eén keer ongedaan maken haalt één tik weg.
        assertEquals(s1.route, RouteEditor.undo(s2).route)
    }

    @Test
    fun removingChosenPointRecomputesStretch() {
        val s = added(RouteEditor.add(RouteEditor.setInsertPosition(tenToFifty(), 3), 35, router))
        val r = RouteEditor.remove(s, 3, router)
        assertEquals(listOf(10L, 20L, 30L, 40L, 50L), r.state.points)
        assertEquals(listOf(20L, 30L, 40L), r.state.autoIds)
        // Eerste of laatste punt weg: de automatische punten ernaast gaan mee.
        assertEquals(listOf(50L), RouteEditor.remove(tenToFifty(), 0, router).state.points)
        assertEquals(listOf(10L), RouteEditor.remove(tenToFifty(), 4, router).state.points)
    }

    @Test
    fun removingAutomaticPointAvoidsIt() {
        val r = RouteEditor.remove(tenToFifty(), 3, router)
        assertTrue(r.rerouted)
        assertEquals(listOf(10L, 20L, 30L, 35L, 45L, 50L), r.state.points)
        assertEquals(listOf(20L, 30L, 35L, 45L), r.state.autoIds)
        // 20 is onmisbaar: dan alleen dat punt weg.
        val r2 = RouteEditor.remove(tenToFifty(), 1, router)
        assertTrue(r2.noDetour)
        assertEquals(listOf(10L, 30L, 40L, 50L), r2.state.points)
    }

    @Test
    fun unreachableAddsPointAlone() {
        val r = RouteEditor.add(manual(10), 99, router) as AddResult.Added
        assertEquals(listOf(10L, 99L), r.state.points)
        assertTrue(r.unreachable)
    }

    @Test
    fun setInsertPositionAtEndMeansNull() {
        val s = RouteEditor.setInsertPosition(manual(1, 2), 2)
        assertNull(s.insertAt)
        assertEquals(2, s.position)
    }

    @Test
    fun removeShiftsInsertPosition() {
        val start = RouteEditor.setInsertPosition(manual(1, 2, 3, 4), 2)
        val s = RouteEditor.remove(start, 0).state
        assertEquals(listOf(2L, 3L, 4L), s.points)
        assertEquals(1, s.insertAt)
        assertEquals(3L, s.after)
        val s2 = RouteEditor.remove(start, 3).state
        assertEquals(2, s2.insertAt)
    }

    @Test
    fun removeLastPointBeforeEndResetsToEnd() {
        val start = RouteEditor.setInsertPosition(manual(1, 2), 1)
        val s = RouteEditor.remove(start, 1).state
        assertEquals(listOf(1L), s.points)
        assertNull(s.insertAt)
    }

    @Test
    fun undoRestoresPreviousPoints() {
        val s1 = added(RouteEditor.add(manual(1), 2))
        val s2 = RouteEditor.remove(s1, 0).state
        val u1 = RouteEditor.undo(s2)
        assertEquals(listOf(1L, 2L), u1.points)
        val u2 = RouteEditor.undo(u1)
        assertEquals(listOf(1L), u2.points)
        assertFalse(u2.canUndo)
        assertEquals(u2, RouteEditor.undo(u2))
    }

    @Test
    fun autoMaskRoundTrip() {
        val points = listOf(RoutePoint(1), RoutePoint(2, auto = true), RoutePoint(3))
        assertEquals("010", points.autoMask())
        assertEquals(points, Route(name = "x", nodeIds = listOf(1, 2, 3), autoMask = "010").points())
        // Routes van vóór de migratie: alles zelfgekozen.
        assertEquals(listOf(RoutePoint(1), RoutePoint(2)), Route(name = "x", nodeIds = listOf(1, 2)).points())
    }

    @Test
    fun insertAfterSkipsAutomaticPoints() {
        // 10 [20 30 40] 50 60: tussenvoegen na 10 zet de plek vóór 50, met 10 en 50 als buren.
        val start = added(RouteEditor.add(tenToFifty(), 60))
        val s = RouteEditor.insertAfter(start, 0)
        assertTrue(s.inserting)
        assertEquals(4, s.insertAt)
        assertEquals(10L, s.anchorBefore)
        assertEquals(50L, s.anchorAfter)
        assertEquals(0, s.anchorBeforeIndex)
        assertEquals(4, s.anchorAfterIndex)
    }

    @Test
    fun insertAfterLastPointMeansAppend() {
        val s = RouteEditor.insertAfter(tenToFifty(), 4)
        assertFalse(s.inserting)
        assertEquals(50L, s.anchorBefore)
        assertNull(s.anchorAfter)
    }

    @Test
    fun insertAtStartAndBackToEnd() {
        val s = RouteEditor.insertAtStart(tenToFifty())
        assertTrue(s.inserting)
        assertNull(s.anchorBefore)
        assertEquals(10L, s.anchorAfter)
        val t = RouteEditor.appendAtEnd(s)
        assertFalse(t.inserting)
        assertEquals(50L, t.anchorBefore)
    }

    @Test
    fun insertAfterThenAddReplacesStretchAndReturnsToEnd() {
        val s = added(RouteEditor.add(RouteEditor.insertAfter(tenToFifty(), 0), 35, router))
        assertEquals(listOf(10L, 20L, 30L, 35L, 45L, 50L), s.points)
        assertFalse(s.inserting)
    }

    // Tijdens het navigeren: wat gefietst is ligt vast.

    @Test
    fun lockedPointsCannotBeRemoved() {
        val s = tenToFifty().copy(locked = 3)
        assertEquals(s.route, RouteEditor.remove(s, 0, router).state.route)
        assertEquals(s.route, RouteEditor.remove(s, 2, router).state.route)
    }

    @Test
    fun insertPositionStaysAfterLockedPoints() {
        val s = tenToFifty().copy(locked = 3)
        assertEquals(3, RouteEditor.insertAtStart(s).position)
        assertEquals(3, RouteEditor.setInsertPosition(s, 1).position)
    }

    @Test
    fun lastLockedAutoPointActsAsAnchor() {
        // 10 gekozen, 20 en 30 tussenpunten, gefietst tot en met 30.
        val s = tenToFifty().copy(locked = 3)
        val inserting = RouteEditor.insertAfter(s, 2)
        assertEquals(30L, inserting.anchorBefore)
        assertEquals(50L, inserting.anchorAfter)
        val result = added(RouteEditor.add(inserting, 45, router))
        assertEquals(listOf(10L, 20L, 30L, 35L, 45L, 50L), result.points)
        // Het gefietste deel is onveranderd, ook of het tussenpunten waren.
        assertEquals(s.route.take(3), result.route.take(3))
    }

    @Test
    fun avoidingAheadReroutesFromLastLockedPoint() {
        val s = tenToFifty().copy(locked = 3)
        val result = RouteEditor.remove(s, 3, router)
        assertTrue(result.rerouted)
        assertEquals(listOf(10L, 20L, 30L, 35L, 45L, 50L), result.state.points)
        assertEquals(s.route.take(3), result.state.route.take(3))
    }

    @Test
    fun undoKeepsWhatWasRidden() {
        // De vorige versie (alleen 10) loopt anders dan wat al gefietst is: niet terug.
        val s = tenToFifty().copy(locked = 3)
        assertFalse(s.canUndo)
        assertEquals(s.route, RouteEditor.undo(s).route)
        // Een wijziging na het gefietste deel kan wel terug.
        val changed = RouteEditor.remove(s, 3, router).state
        assertTrue(changed.canUndo)
        assertEquals(s.route, RouteEditor.undo(changed).route)
    }
}
