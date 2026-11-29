package io.github.wolfraam.knooppunten

import io.github.wolfraam.knooppunten.data.KnooppuntNetwork
import io.github.wolfraam.knooppunten.navigation.Fix
import io.github.wolfraam.knooppunten.navigation.RouteProgress
import io.github.wolfraam.knooppunten.navigation.RouteTrack
import io.github.wolfraam.knooppunten.navigation.formatDistance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteTrackTest {
    // Een rechte lijn naar het oosten: 1 -> 2 -> 3, elk ~1 km uit elkaar (0,0146° lengte op 52°).
    private val network = KnooppuntNetwork.parse(
        sequenceOf(
            "N,1,10,52.0,5.0",
            "N,2,20,52.0,5.0146",
            "N,3,30,52.0,5.0292",
            "N,4,40,52.009,5.0146", // 1 km ten noorden van 2
            "E,1,2", "E,2,3", "E,2,4",
        )
    )
    private val straight = RouteTrack.build(network, listOf(1L, 2L, 3L))!!

    private fun lonAt(meters: Double) = 5.0 + meters / (111_195.0 * Math.cos(Math.toRadians(52.0)))

    @Test
    fun buildsTrackWithNodeDistances() {
        assertEquals(3, straight.knooppunten.size)
        assertEquals(0.0, straight.nodeAlong[0], 1e-9)
        assertEquals(1000.0, straight.nodeAlong[1], 5.0)
        assertEquals(2000.0, straight.length, 10.0)
        assertNull(RouteTrack.build(network, listOf(999L)))
        // Dubbele opeenvolgende punten tellen één keer.
        assertEquals(2, RouteTrack.build(network, listOf(1L, 1L, 2L))!!.knooppunten.size)
    }

    @Test
    fun followsRoadPath() {
        // Pad van 1 naar 2 met een omweg naar het zuiden: langer dan hemelsbreed.
        val n = KnooppuntNetwork.parse(
            sequenceOf("N,1,1,52.0,5.0", "N,2,2,52.0,5.0146", "E,1,2,${encode(52.0, 5.0, 51.995, 5.0073, 52.0, 5.0146)}")
        )
        val track = RouteTrack.build(n, listOf(1L, 2L))!!
        assertEquals(3, track.vertexCount)
        assertTrue(track.length > 1100.0)
        val m = track.match(51.995, 5.0073)!!
        assertEquals(track.length / 2, m.along, 20.0)
        assertEquals(0.0, m.offset, 2.0)
    }

    @Test
    fun matchesPointBesideTrack() {
        val m = straight.match(52.0002, lonAt(500.0))!!
        assertEquals(500.0, m.along, 5.0)
        assertEquals(22.0, m.offset, 2.0)
    }

    @Test
    fun infoGivesNextAndRemaining() {
        val start = straight.info(0.0)
        assertEquals(1, start.next) // knooppunt 1 is net gepasseerd
        assertEquals(2, start.afterNext)
        assertEquals(2, start.remainingNodes)
        assertEquals(1000.0, start.distanceToNext, 5.0)

        val mid = straight.info(1500.0)
        assertEquals(2, mid.next)
        assertNull(mid.afterNext)
        assertEquals(1, mid.remainingNodes)
        assertEquals(500.0, mid.distanceToNext, 10.0)
        assertEquals(500.0, mid.remainingDistance, 10.0)

        val end = straight.info(straight.length)
        assertNull(end.next)
        assertEquals(0, end.remainingNodes)
        assertEquals(0.0, end.remainingDistance, 1e-9)
    }

    @Test
    fun progressStartsAtNearestPointAndMovesOn() {
        val p = RouteProgress(straight)
        p.update(Fix(52.0001, lonAt(1200.0)))
        assertEquals(1200.0, p.along!!, 10.0)
        assertTrue(p.onRoute)
        p.update(Fix(52.0, lonAt(1300.0)))
        assertEquals(1300.0, p.along!!, 10.0)
        assertEquals(1200.0, p.startAlong!!, 10.0)
    }

    @Test
    fun offRouteKeepsProgress() {
        val p = RouteProgress(straight)
        p.update(Fix(52.0, lonAt(600.0)))
        p.update(Fix(52.002, lonAt(650.0))) // ~220 m naar het noorden
        assertFalse(p.onRoute)
        assertEquals(222.0, p.offset, 5.0)
        assertEquals(600.0, p.along!!, 10.0)
        // Terug op de route, verderop (afgesneden): pakt de nieuwe plek op.
        p.update(Fix(52.0, lonAt(1700.0)))
        assertTrue(p.onRoute)
        assertEquals(1700.0, p.along!!, 10.0)
    }

    @Test
    fun firstFixFarAwayStillGivesProgress() {
        val p = RouteProgress(straight)
        p.update(Fix(52.02, lonAt(300.0)))
        assertNotNull(p.along)
        assertFalse(p.onRoute)
        assertNull(p.startAlong)
    }

    @Test
    fun approachingStartPointsToFirstNode() {
        val p = RouteProgress(straight)
        p.update(Fix(52.0, lonAt(-400.0))) // 400 m vóór het begin
        assertFalse(p.onRoute)
        assertEquals(0.0, p.along!!, 1.0)
        val r = p.rejoin!!
        assertEquals(0.0, r.along, 1.0)
        val info = straight.rejoinInfo(r)
        assertEquals(0, info.next)
        assertEquals(1, info.afterNext)
        assertEquals(3, info.remainingNodes)
        assertEquals(400.0, info.distanceToNext, 5.0)
        assertEquals(2400.0, info.remainingDistance, 15.0)
    }

    @Test
    fun offRouteLeadsBackToNearestPointAhead() {
        val p = RouteProgress(straight)
        p.update(Fix(52.0, lonAt(600.0)))
        assertNull(p.rejoin)
        p.update(Fix(52.002, lonAt(650.0))) // ~220 m naar het noorden
        val r = p.rejoin!!
        // Iets vóór de loodrechte voet (overslaan telt mee), niet terug naar waar je eraf ging.
        assertTrue(r.along in 580.0..650.0)
        assertEquals(52.0, r.lat, 1e-4)
        assertEquals(225.0, r.distance, 10.0)
        val info = straight.rejoinInfo(r)
        assertEquals(1, info.next)
        assertEquals(r.distance + 1000.0 - r.along, info.distanceToNext, 5.0)
        assertEquals(r.distance + 2000.0 - r.along, info.remainingDistance, 15.0)
        // Terug op de route: geen terugkeerpunt meer.
        p.update(Fix(52.0, lonAt(700.0)))
        assertTrue(p.onRoute)
        assertNull(p.rejoin)
    }

    @Test
    fun rejoinNeverGoesBehindWhereYouLeft() {
        val p = RouteProgress(straight)
        p.update(Fix(52.0, lonAt(1200.0)))
        p.update(Fix(52.002, lonAt(1000.0))) // naar linksboven, terug langs de route
        val r = p.rejoin!!
        assertEquals(1200.0, r.along, 10.0)
        // Knooppunt 2 (1000 m) is al gepasseerd: het volgende is knooppunt 3.
        assertEquals(2, straight.rejoinInfo(r).next)
    }

    @Test
    fun rejoinDoesNotSkipLongStretchForSlightlyCloserPart() {
        // U-vorm: 2 km naar het oosten, 300 m naar het noorden en 2 km terug naar het westen.
        val north = 52.0 + 300.0 / 111_195.0
        val n = KnooppuntNetwork.parse(
            sequenceOf(
                "N,1,1,52.0,5.0", "N,3,3,52.0,${lonAt(2000.0)}",
                "N,5,5,$north,${lonAt(2000.0)}", "N,6,6,$north,5.0",
                "E,1,3", "E,3,5", "E,5,6",
            )
        )
        val u = RouteTrack.build(n, listOf(1L, 3L, 5L, 6L))!!
        // 200 m ten noorden van de heenweg, 100 m van de terugweg (die pas na ~4 km komt).
        val r = u.rejoin(52.0 + 200.0 / 111_195.0, lonAt(300.0), from = 300.0)!!
        assertTrue(r.along < 400.0)
        assertEquals(52.0, r.lat, 1e-4)
        // Van de route af bij 1800 m en hierheen teruggefietst: dan is de terugweg wel het beste.
        val later = u.rejoin(52.0 + 200.0 / 111_195.0, lonAt(300.0), from = 1800.0)!!
        assertTrue(later.along > 3000.0)
    }

    @Test
    fun rejoinAtEndPointsToLastNode() {
        val r = straight.rejoin(52.002, lonAt(2100.0), from = 1900.0)!!
        assertEquals(straight.length, r.along, 1.0)
        val info = straight.rejoinInfo(r)
        assertEquals(2, info.next)
        assertEquals(1, info.remainingNodes)
    }

    @Test
    fun inaccurateFixIsNotOffRoute() {
        val p = RouteProgress(straight)
        p.update(Fix(52.0007, lonAt(400.0), accuracy = 100.0)) // ~78 m ernaast, nauwkeurigheid 100 m
        assertTrue(p.onRoute)
    }

    @Test
    fun outAndBackDoesNotSkipAhead() {
        // 1 -> 2 -> 4 -> 2 -> 3: een uitstapje naar het noorden en over dezelfde weg terug.
        val track = RouteTrack.build(network, listOf(1L, 2L, 4L, 2L, 3L))!!
        val p = RouteProgress(track)
        val latNorth = { m: Double -> 52.0 + m / 111_195.0 }
        val lon2 = 5.0146
        p.update(Fix(52.0, lonAt(900.0)))
        // Op weg naar 4: 300 m ten noorden van 2 ligt zowel op de heen- als de terugweg.
        p.update(Fix(latNorth(100.0), lon2))
        p.update(Fix(latNorth(300.0), lon2))
        assertEquals(1300.0, p.along!!, 15.0)
        assertEquals(2, track.info(p.along!!).next) // knooppunt 40
        p.update(Fix(latNorth(990.0), lon2))
        // Terug: dezelfde plekken horen nu bij de terugweg.
        p.update(Fix(latNorth(700.0), lon2))
        assertEquals(2300.0, p.along!!, 20.0)
        assertEquals(3, track.info(p.along!!).next)
    }

    @Test
    fun loopStartsAtBeginning() {
        // Rondje 1 -> 2 -> 4 -> 1, begin en eind op hetzelfde knooppunt.
        val n = KnooppuntNetwork.parse(
            sequenceOf("N,1,1,52.0,5.0", "N,2,2,52.0,5.0146", "N,4,4,52.009,5.0146", "E,1,2", "E,2,4", "E,4,1")
        )
        val track = RouteTrack.build(n, listOf(1L, 2L, 4L, 1L))!!
        val p = RouteProgress(track)
        p.update(Fix(52.0, 5.0))
        assertEquals(0.0, p.along!!, 1.0)
        assertEquals(1, track.info(p.along!!).next)
        assertEquals(3, track.info(p.along!!).remainingNodes)
    }

    @Test
    fun startingAtEndSendsYouToBeginning() {
        // Navigatie aangezet op de bestemming (of een oude positie van de vorige rit): niet 'aangekomen'.
        val p = RouteProgress(straight)
        p.update(Fix(52.0, lonAt(2000.0)))
        assertFalse(p.onRoute)
        assertNull(p.startAlong)
        val r = p.rejoin!!
        assertEquals(0.0, r.along, 1e-9)
        assertEquals(2000.0, r.distance, 10.0)
        assertEquals(0, straight.rejoinInfo(r).next)
        // Ook stilstaand bij het einde blijft het zo.
        p.update(Fix(52.0, lonAt(1990.0)))
        assertFalse(p.onRoute)
        assertEquals(0.0, p.rejoin!!.along, 1e-9)
        // Bij het begin aangekomen begint de rit daar, en aan het eind ben je echt aangekomen.
        p.update(Fix(52.0, lonAt(5.0)))
        assertTrue(p.onRoute)
        assertEquals(5.0, p.startAlong!!, 2.0)
        for (m in 100..2000 step 100) p.update(Fix(52.0, lonAt(m.toDouble())))
        assertTrue(p.onRoute)
        assertNull(straight.info(p.along!!).next)
    }

    @Test
    fun startingOffRouteNearEndSendsYouToBeginning() {
        // 200 m ten noorden van het einde: het dichtstbijzijnde punt is het einde, maar daar begin je niet.
        val p = RouteProgress(straight)
        p.update(Fix(52.0 + 200.0 / 111_195.0, lonAt(2000.0)))
        assertFalse(p.onRoute)
        assertEquals(0.0, p.rejoin!!.along, 1e-9)
        // Na een stuk gereden te hebben geldt het einde wel als terugkeerpunt.
        p.update(Fix(52.0, lonAt(1500.0)))
        assertTrue(p.onRoute)
        p.update(Fix(52.0 + 200.0 / 111_195.0, lonAt(2000.0)))
        assertTrue(p.rejoin!!.along > 1900.0)
    }

    @Test
    fun startingJustBeforeEndZoneStartsThere() {
        val p = RouteProgress(straight)
        p.update(Fix(52.0, lonAt(1850.0)))
        assertTrue(p.onRoute)
        assertEquals(1850.0, p.startAlong!!, 2.0)
    }

    @Test
    fun ridingBackwardsIsWrongWay() {
        val p = RouteProgress(straight)
        for (m in 500..600 step 5) p.update(Fix(52.0, lonAt(m.toDouble())), 90f)
        assertTrue(p.onRoute)
        assertFalse(p.wrongWay)
        // Omgedraaid: naar het westen, tegen de route in.
        for (m in 595 downTo 580 step 5) p.update(Fix(52.0, lonAt(m.toDouble())), 270f)
        assertTrue(p.wrongWay)
        assertTrue(p.onRoute)
        // Weer omgedraaid: na twee posities de goede kant op is het weer goed.
        p.update(Fix(52.0, lonAt(585.0)), 90f)
        p.update(Fix(52.0, lonAt(590.0)), 90f)
        assertFalse(p.wrongWay)
    }

    @Test
    fun ridingBackwardsWithoutBearingIsWrongWayAfterAWhile() {
        val p = RouteProgress(straight)
        for (m in 500..600 step 5) p.update(Fix(52.0, lonAt(m.toDouble())))
        for (m in 595 downTo 570 step 5) p.update(Fix(52.0, lonAt(m.toDouble())))
        assertFalse(p.wrongWay) // 30 m terug: nog binnen de marge
        for (m in 565 downTo 550 step 5) p.update(Fix(52.0, lonAt(m.toDouble())))
        assertTrue(p.wrongWay)
        // Weer een stuk vooruit vanaf het laagste punt.
        for (m in 555..570 step 5) p.update(Fix(52.0, lonAt(m.toDouble())))
        assertFalse(p.wrongWay)
    }

    @Test
    fun hairpinIsNotWrongWay() {
        // Heen en terug over dezelfde weg: 1 -> 2 -> 1. Bij het keerpunt loopt de koers even tegen het traject in.
        val track = RouteTrack.build(network, listOf(1L, 2L, 1L))!!
        val p = RouteProgress(track)
        for (m in 900..995 step 5) p.update(Fix(52.0, lonAt(m.toDouble())), 90f)
        // Nog naar het oosten bij het keerpunt, dan omgedraaid naar het westen.
        p.update(Fix(52.0, lonAt(998.0)), 90f)
        p.update(Fix(52.0, lonAt(1000.0)), 90f)
        p.update(Fix(52.0, lonAt(998.0)), 270f)
        for (m in 995 downTo 900 step 5) p.update(Fix(52.0, lonAt(m.toDouble())), 270f)
        assertFalse(p.wrongWay)
        assertTrue(p.along!! > 1050.0)
    }

    @Test
    fun angleBetweenBearings() {
        assertEquals(20f, RouteTrack.angleBetween(350f, 10f), 1e-3f)
        assertEquals(180f, RouteTrack.angleBetween(90f, 270f), 1e-3f)
        assertEquals(0f, RouteTrack.angleBetween(45f, 45f), 1e-3f)
    }

    @Test
    fun bearingAlongTrack() {
        assertEquals(90f, straight.bearingAt(500.0)!!, 1f)
        val north = RouteTrack.build(network, listOf(2L, 4L))!!
        assertEquals(0f, north.bearingAt(500.0)!!, 1f)
        assertEquals(180f, RouteTrack.bearing(52.01, 5.0, 52.0, 5.0), 0.1f)
    }

    @Test
    fun formatsDistances() {
        assertEquals("0 m", formatDistance(3.0))
        assertEquals("450 m", formatDistance(447.0))
        assertEquals("1,0 km", formatDistance(996.0))
        assertEquals("1,2 km", formatDistance(1234.0))
        assertEquals("23,4 km", formatDistance(23_420.0))
        assertEquals("124 km", formatDistance(123_600.0))
    }

    /** Google encoded polyline, precisie 1e-5. */
    private fun encode(vararg latLon: Double): String = buildString {
        var pLat = 0; var pLon = 0
        for (i in latLon.indices step 2) {
            val lat = Math.round(latLon[i] * 1e5).toInt()
            val lon = Math.round(latLon[i + 1] * 1e5).toInt()
            for (d in intArrayOf(lat - pLat, lon - pLon)) {
                var v = if (d < 0) (d shl 1).inv() else d shl 1
                while (v >= 0x20) { append(((0x20 or (v and 0x1f)) + 63).toChar()); v = v shr 5 }
                append((v + 63).toChar())
            }
            pLat = lat; pLon = lon
        }
    }
}
