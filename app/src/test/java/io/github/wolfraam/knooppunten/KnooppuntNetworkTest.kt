package io.github.wolfraam.knooppunten

import io.github.wolfraam.knooppunten.data.Converters
import io.github.wolfraam.knooppunten.data.KnooppuntNetwork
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
    fun routeLengthUsesRoadOrStraightDistance() {
        val a = network[200]!!; val b = network[300]!!; val c = network[100]!!
        val straight23 = KnooppuntNetwork.distance(a.lat, a.lon, b.lat, b.lon)
        val straight31 = KnooppuntNetwork.distance(b.lat, b.lon, c.lat, c.lon)
        assertEquals(0.0, network.routeLength(listOf(200L)), 1e-9)
        // 200-300 is verbonden zonder pad, 300-100 niet verbonden: beide hemelsbreed.
        assertEquals(straight23 + straight31, network.routeLength(listOf(200L, 300L, 100L)), 1e-6)
        // 100-200 heeft een (veel langer) pad over de weg.
        assertTrue(network.routeLength(listOf(100L, 200L)) > 500_000.0)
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
        // Kortste route tussen twee verre verbonden knooppunten bestaat en loopt over verbindingen.
        val (a, b) = edges.first()
        val far = real.byId.values.filter { real.neighboursOf(it.id).isNotEmpty() }
            .maxBy { KnooppuntNetwork.distance(real[a]!!.lat, real[a]!!.lon, it.lat, it.lon) }
        real.shortestRoute(a, far.id)?.zipWithNext()?.forEach { (x, y) -> assertTrue(y in real.neighboursOf(x)) }
        real.shortestRoute(a, b)!!.let { assertEquals(a, it.first()); assertEquals(b, it.last()) }
        real.byId.values.forEach { k ->
            assertTrue("${k.id} ligt buiten de Benelux", k.lat in 50.0..54.0 && k.lon in 3.0..8.0)
        }
    }

    @Test
    fun shortestRoutePrefersShorterDistance() {
        // 1 -> 2 -> 4 is korter dan 1 -> 3 -> 4 (3 ligt ver naar het oosten); 5 is los.
        val n = KnooppuntNetwork.parse(
            sequenceOf(
                "N,1,1,52.00,5.00", "N,2,2,52.01,5.00", "N,3,3,52.01,5.20", "N,4,4,52.02,5.00", "N,5,5,52.03,5.00",
                "E,1,3", "E,3,4", "E,1,2", "E,2,4",
            )
        )
        assertEquals(listOf(1L, 2L, 4L), n.shortestRoute(1, 4))
        assertEquals(listOf(4L, 2L, 1L), n.shortestRoute(4, 1))
        assertEquals(listOf(1L, 3L), n.shortestRoute(1, 3))
        assertNull(n.shortestRoute(1, 5))
        assertEquals(listOf(1L, 3L, 4L), n.shortestRoute(1, 4, avoid = setOf(2L)))
        assertNull(n.shortestRoute(1, 4, avoid = setOf(2L, 3L)))
    }

    @Test
    fun converterRoundTrip() {
        val c = Converters()
        assertEquals(listOf(1L, 22L, 333L), c.toIds(c.fromIds(listOf(1, 22, 333))))
        assertEquals(emptyList<Long>(), c.toIds(c.fromIds(emptyList())))
    }
}
