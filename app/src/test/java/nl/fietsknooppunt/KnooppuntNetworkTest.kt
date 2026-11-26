package nl.fietsknooppunt

import nl.fietsknooppunt.data.Converters
import nl.fietsknooppunt.data.KnooppuntNetwork
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KnooppuntNetworkTest {
    private val csv = """
        # commentaar
        N,100,23,52.000000,5.900000
        N,200,41,52.010000,5.920000
        N,300,7,52.300000,6.100000
        E,100,200,_p~iF~ps|U_ulLnnqC_mqNvxq`@
        E,200,300
        E,200,999
    """.trimIndent()

    private val network = KnooppuntNetwork.parse(csv.lineSequence())

    @Test
    fun parsesNodesAndEdges() {
        assertEquals(3, network.byId.size)
        assertEquals("41", network[200]?.ref)
        assertEquals(setOf(100L, 300L), network.neighboursOf(200))
        assertEquals(setOf(200L), network.neighboursOf(100))
    }

    @Test
    fun decodesPolyline() {
        // Voorbeeld uit de documentatie van het Google-polylineformaat.
        val pts = KnooppuntNetwork.decodePolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@")
        val expected = doubleArrayOf(38.5, -120.2, 40.7, -120.95, 43.252, -126.453)
        assertEquals(expected.size, pts.size)
        expected.indices.forEach { assertEquals(expected[it], pts[it], 1e-9) }
    }

    @Test
    fun pathFollowsDirectionAndFallsBackToNull() {
        val forward = network.path(100, 200)!!
        val backward = network.path(200, 100)!!
        assertEquals(38.5, forward[0], 1e-9)
        assertEquals(43.252, backward[0], 1e-9)
        assertEquals(38.5, backward[backward.size - 2], 1e-9)
        assertNull(network.path(200, 300))
        assertNull(network.path(100, 300))
    }

    @Test
    fun inBoxReturnsOnlyNodesInside() {
        val ids = network.inBox(north = 52.05, south = 51.95, east = 5.95, west = 5.85).map { it.id }.toSet()
        assertEquals(setOf(100L, 200L), ids)
        assertTrue(network.inBox(53.0, 52.9, 7.0, 6.9).isEmpty())
    }

    @Test
    fun bundledDataParses() {
        val file = java.io.File("src/main/assets/knooppunten.csv")
        val real = file.bufferedReader().useLines { KnooppuntNetwork.parse(it) }
        assertTrue("te weinig knooppunten: ${real.byId.size}", real.byId.size > 5000)
        val connected = real.byId.keys.count { real.neighboursOf(it).isNotEmpty() }
        assertTrue("te weinig verbonden knooppunten: $connected", connected > real.byId.size * 0.8)
        val edges = real.byId.keys.flatMap { a -> real.neighboursOf(a).filter { it > a }.map { a to it } }
        val withPath = edges.count { (a, b) -> real.path(a, b) != null }
        assertTrue("te weinig verbindingen met pad: $withPath van ${edges.size}", withPath > edges.size * 0.9)
        // Een pad begint en eindigt bij zijn knooppunten.
        edges.take(500).forEach { (a, b) ->
            val p = real.path(a, b) ?: return@forEach
            assertEquals(real[a]!!.lat, p[0], 1e-4)
            assertEquals(real[b]!!.lon, p[p.size - 1], 1e-4)
        }
        real.byId.values.forEach { k ->
            assertTrue("${k.id} ligt buiten de Benelux", k.lat in 50.0..54.0 && k.lon in 3.0..8.0)
        }
    }

    @Test
    fun converterRoundTrip() {
        val c = Converters()
        assertEquals(listOf(1L, 22L, 333L), c.toIds(c.fromIds(listOf(1, 22, 333))))
        assertEquals(emptyList<Long>(), c.toIds(c.fromIds(emptyList())))
    }
}
