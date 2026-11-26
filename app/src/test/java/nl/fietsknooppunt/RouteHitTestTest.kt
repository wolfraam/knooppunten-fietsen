package nl.fietsknooppunt

import nl.fietsknooppunt.ui.edit.RouteHitTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RouteHitTestTest {
    private val segments = listOf(
        floatArrayOf(0f, 0f, 100f, 0f),            // stuk 0: horizontaal
        floatArrayOf(100f, 0f, 100f, 50f, 200f, 50f), // stuk 1: met een knik
        null,                                       // stuk 2: onbekend knooppunt
        floatArrayOf(200f, 50f, 300f, 50f),         // stuk 3
    )

    @Test
    fun `tik vlak naast een stuk raakt dat stuk`() {
        assertEquals(0, RouteHitTest.nearestSegment(50f, 10f, segments, 16f))
        assertEquals(3, RouteHitTest.nearestSegment(250f, 40f, segments, 16f))
    }

    @Test
    fun `tik bij de knik raakt het geknikte stuk`() {
        assertEquals(1, RouteHitTest.nearestSegment(150f, 58f, segments, 16f))
    }

    @Test
    fun `tik te ver weg raakt niets`() {
        assertNull(RouteHitTest.nearestSegment(50f, 40f, segments, 16f))
    }

    @Test
    fun `dichtstbijzijnde stuk wint`() {
        // 4 px van stuk 1 (x=100), 10 px van stuk 0 (y=0).
        assertEquals(1, RouteHitTest.nearestSegment(104f, 10f, segments, 16f))
    }

    @Test
    fun `afstand tot lijnstuk loopt niet door voorbij de uiteinden`() {
        assertEquals(5f, RouteHitTest.distanceToSegment(-3f, 4f, 0f, 0f, 10f, 0f), 1e-4f)
        assertEquals(3f, RouteHitTest.distanceToSegment(5f, 3f, 0f, 0f, 10f, 0f), 1e-4f)
        assertEquals(5f, RouteHitTest.distanceToSegment(3f, 4f, 0f, 0f, 0f, 0f), 1e-4f)
    }
}
