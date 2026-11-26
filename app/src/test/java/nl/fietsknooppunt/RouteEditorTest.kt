package nl.fietsknooppunt

import nl.fietsknooppunt.ui.edit.AddResult
import nl.fietsknooppunt.ui.edit.EditState
import nl.fietsknooppunt.ui.edit.RouteEditor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteEditorTest {
    private fun added(r: AddResult) = (r as AddResult.Added).state

    @Test
    fun addAppendsAtEndByDefault() {
        val s = added(RouteEditor.add(EditState(points = listOf(1, 2)), 3))
        assertEquals(listOf(1L, 2L, 3L), s.points)
        assertNull(s.insertAt)
        assertEquals(2, s.lastAdded)
    }

    @Test
    fun addInsertsAtPositionAndAdvances() {
        val start = RouteEditor.setInsertPosition(EditState(points = listOf(1, 2, 3)), 1)
        val s1 = added(RouteEditor.add(start, 10))
        assertEquals(listOf(1L, 10L, 2L, 3L), s1.points)
        assertEquals(2, s1.insertAt)
        val s2 = added(RouteEditor.add(s1, 11))
        assertEquals(listOf(1L, 10L, 11L, 2L, 3L), s2.points)
    }

    @Test
    fun addRejectsSameAsNeighbour() {
        val s = RouteEditor.setInsertPosition(EditState(points = listOf(1, 2, 3)), 1)
        assertEquals(AddResult.SameAsNeighbour, RouteEditor.add(s, 1))
        assertEquals(AddResult.SameAsNeighbour, RouteEditor.add(s, 2))
        // Een rondrit terug naar het startpunt mag wel.
        assertTrue(RouteEditor.add(EditState(points = listOf(1, 2, 3)), 1) is AddResult.Added)
    }

    @Test
    fun setInsertPositionAtEndMeansNull() {
        val s = RouteEditor.setInsertPosition(EditState(points = listOf(1, 2)), 2)
        assertNull(s.insertAt)
        assertEquals(2, s.position)
    }

    @Test
    fun removeShiftsInsertPosition() {
        val start = RouteEditor.setInsertPosition(EditState(points = listOf(1, 2, 3, 4)), 2)
        val s = RouteEditor.remove(start, 0)
        assertEquals(listOf(2L, 3L, 4L), s.points)
        assertEquals(1, s.insertAt)
        assertEquals(3L, s.after)
        val s2 = RouteEditor.remove(start, 3)
        assertEquals(2, s2.insertAt)
    }

    @Test
    fun removeLastPointBeforeEndResetsToEnd() {
        val start = RouteEditor.setInsertPosition(EditState(points = listOf(1, 2)), 1)
        val s = RouteEditor.remove(start, 1)
        assertEquals(listOf(1L), s.points)
        assertNull(s.insertAt)
    }

    @Test
    fun undoRestoresPreviousPoints() {
        val s1 = added(RouteEditor.add(EditState(points = listOf(1)), 2))
        val s2 = RouteEditor.remove(s1, 0)
        val u1 = RouteEditor.undo(s2)
        assertEquals(listOf(1L, 2L), u1.points)
        val u2 = RouteEditor.undo(u1)
        assertEquals(listOf(1L), u2.points)
        assertFalse(u2.canUndo)
        assertEquals(u2, RouteEditor.undo(u2))
    }
}
