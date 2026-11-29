package io.github.wolfraam.knooppunten

import io.github.wolfraam.knooppunten.data.KnooppuntNetwork
import io.github.wolfraam.knooppunten.navigation.RouteTrack
import io.github.wolfraam.knooppunten.navigation.buildGpx
import io.github.wolfraam.knooppunten.navigation.gpxFileName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.xml.parsers.DocumentBuilderFactory

class GpxTest {
    private val network = KnooppuntNetwork.parse(
        sequenceOf("N,1,10,52.0,5.0", "N,2,20,52.0,5.0146", "N,3,30,52.0,5.0292", "E,1,2", "E,2,3")
    )
    private val track = RouteTrack.build(network, listOf(1L, 2L, 3L))!!

    @Test
    fun containsWaypointsAndTrack() {
        val gpx = buildGpx("Rondje & <terug>", track)
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(gpx.byteInputStream())
        val wpts = doc.getElementsByTagName("wpt")
        assertEquals(3, wpts.length)
        assertEquals("52.000000", wpts.item(1).attributes.getNamedItem("lat").nodeValue)
        assertEquals("5.014600", wpts.item(1).attributes.getNamedItem("lon").nodeValue)
        assertEquals(listOf("10", "20", "30"), (0 until 3).map {
            (wpts.item(it) as org.w3c.dom.Element).getElementsByTagName("name").item(0).textContent
        })
        assertEquals(track.vertexCount, doc.getElementsByTagName("trkpt").length)
        assertEquals("Rondje & <terug>", doc.getElementsByTagName("name").item(0).textContent)
        assertTrue(gpx.contains("""xmlns="http://www.topografix.com/GPX/1/1""""))
    }

    @Test
    fun makesSafeFileNames() {
        assertEquals("Rondje_ Veluwe_Noord.gpx", gpxFileName("Rondje: Veluwe/Noord"))
        assertEquals("route.gpx", gpxFileName("  "))
    }
}
