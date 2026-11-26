package nl.fietsknooppunt

import nl.fietsknooppunt.data.KnooppuntNetwork
import nl.fietsknooppunt.navigation.Fix
import nl.fietsknooppunt.navigation.NavigateUiState
import nl.fietsknooppunt.navigation.Rejoin
import nl.fietsknooppunt.navigation.RouteTrack
import nl.fietsknooppunt.navigation.Announcement
import nl.fietsknooppunt.navigation.VoiceGuide
import nl.fietsknooppunt.navigation.VoiceSettings
import nl.fietsknooppunt.navigation.spokenDistance
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceGuideTest {
    // Rechte lijn naar het oosten: 10 -> 20 -> 30, elk ~1 km uit elkaar.
    private val network = KnooppuntNetwork.parse(
        sequenceOf(
            "N,1,10,52.0,5.0",
            "N,2,20,52.0,5.0146",
            "N,3,30,52.0,5.0292",
            "N,4,40,52.0,5.1752", // ~12 km van 1
            "E,1,2", "E,2,3", "E,1,4",
        )
    )
    private val track = RouteTrack.build(network, listOf(1L, 2L, 3L))!!

    private fun on(along: Double, t: RouteTrack = track) = NavigateUiState(
        routeId = 1, loading = false, track = t, position = Fix(52.0, 5.0),
        along = along, onRoute = true, started = true, info = t.info(along),
    )

    private fun off(along: Double, distance: Double, started: Boolean = true): NavigateUiState {
        val r = Rejoin(along, 52.0, 5.0, distance)
        return on(along).copy(onRoute = false, rejoin = r, started = started, info = track.rejoinInfo(r))
    }

    @Test
    fun announcesKnooppuntenAlongTheRoute() {
        val g = VoiceGuide()
        assertEquals(listOf("Fiets naar knooppunt 20, 1 kilometer."), g.update(on(0.0)))
        assertEquals(emptyList<String>(), g.update(on(600.0)))
        assertEquals(listOf("Over 300 meter knooppunt 20, daarna naar 30."), g.update(on(720.0)))
        assertEquals(emptyList<String>(), g.update(on(800.0)))
        assertEquals(listOf("Knooppunt 20. Nu naar knooppunt 30, 1 kilometer."), g.update(on(1020.0)))
        // GPS-gewiebel terug vóór het knooppunt: niets opnieuw zeggen.
        assertEquals(emptyList<String>(), g.update(on(990.0)))
        assertEquals(emptyList<String>(), g.update(on(1030.0)))
        assertEquals(listOf("Over 250 meter knooppunt 30, het eindpunt."), g.update(on(1750.0)))
        val arrived = on(1995.0).copy(arrived = true, ridden = 1995.0)
        assertEquals(listOf("Je bent er! Je hebt 2 kilometer gefietst."), g.update(arrived))
        assertEquals(emptyList<String>(), g.update(arrived))
    }

    @Test
    fun noSeparateWarningWhenAlreadyClose() {
        val g = VoiceGuide()
        assertEquals(listOf("Fiets naar knooppunt 20, 350 meter."), g.update(on(650.0)))
        assertEquals(emptyList<String>(), g.update(on(750.0)))
    }

    @Test
    fun announcesLeavingAndRejoiningTheRoute() {
        val g = VoiceGuide()
        g.update(on(100.0))
        assertEquals(
            listOf("Je bent van de route af. Ga terug naar de route, 100 meter."),
            g.update(off(300.0, 95.0)),
        )
        assertEquals(emptyList<String>(), g.update(off(300.0, 120.0)))
        assertEquals(listOf("Je bent op de route. Fiets naar knooppunt 20, 650 meter."), g.update(on(350.0)))
    }

    @Test
    fun startsOffRouteTowardsTheBeginning() {
        val g = VoiceGuide()
        assertEquals(listOf("Fiets naar het begin van de route, 800 meter."), g.update(off(0.0, 820.0, started = false)))
        assertEquals(listOf("Je bent op de route. Fiets naar knooppunt 20, 1 kilometer."), g.update(on(10.0)))
    }

    @Test
    fun announcesWrongWayOnce() {
        val g = VoiceGuide()
        g.update(on(400.0))
        assertEquals(listOf("Keer om, je fietst de verkeerde kant op."), g.update(on(380.0).copy(wrongWay = true)))
        assertEquals(emptyList<String>(), g.update(on(360.0).copy(wrongWay = true)))
        assertEquals(emptyList<String>(), g.update(on(370.0)))
    }

    @Test
    fun announcesRemainingDistanceEveryFiveKilometres() {
        val long = RouteTrack.build(network, listOf(1L, 4L))!!
        val g = VoiceGuide()
        g.update(on(0.0, long))
        assertEquals(emptyList<String>(), g.update(on(1_000.0, long)))
        val remaining10 = long.length - 9_990.0
        assertEquals(listOf("Nog 10 kilometer."), g.update(on(remaining10, long)))
        assertEquals(emptyList<String>(), g.update(on(remaining10 + 100.0, long)))
    }

    @Test
    fun announcesRemainingDistanceAtChosenInterval() {
        val long = RouteTrack.build(network, listOf(1L, 4L))!!
        val g = VoiceGuide()
        val everyTwo = VoiceSettings(distanceEveryKm = 2)
        g.update(on(0.0, long), everyTwo)
        // Bijna 12 km lang: melding bij nog 10 en nog 8 km, daartussen niets.
        assertEquals(listOf("Nog 10 kilometer."), g.update(on(long.length - 9_990.0, long), everyTwo))
        assertEquals(emptyList<String>(), g.update(on(long.length - 9_000.0, long), everyTwo))
        assertEquals(listOf("Nog 8 kilometer."), g.update(on(long.length - 7_990.0, long), everyTwo))
    }

    @Test
    fun disabledAnnouncementsStaySilentAndDoNotComeLater() {
        val g = VoiceGuide()
        val noWarning = VoiceSettings(enabled = Announcement.entries.toSet() - Announcement.WARNING)
        assertEquals(listOf("Fiets naar knooppunt 20, 1 kilometer."), g.update(on(0.0), noWarning))
        assertEquals(emptyList<String>(), g.update(on(720.0), noWarning))
        // Weer aangezet: de overgeslagen vooraankondiging komt niet alsnog.
        assertEquals(emptyList<String>(), g.update(on(750.0)))
        assertEquals(listOf("Knooppunt 20. Nu naar knooppunt 30, 1 kilometer."), g.update(on(1020.0)))
    }

    @Test
    fun rejoiningWithOffRouteDisabledStillNamesTheTarget() {
        val g = VoiceGuide()
        val quiet = VoiceSettings(enabled = Announcement.entries.toSet() - Announcement.OFF_ROUTE)
        g.update(on(100.0), quiet)
        assertEquals(emptyList<String>(), g.update(off(300.0, 95.0), quiet))
        assertEquals(listOf("Fiets naar knooppunt 20, 650 meter."), g.update(on(350.0), quiet))
    }

    @Test
    fun speaksDistancesNaturally() {
        assertEquals("50 meter", spokenDistance(12.0))
        assertEquals("300 meter", spokenDistance(280.0))
        assertEquals("1 kilometer", spokenDistance(960.0))
        assertEquals("1,2 kilometer", spokenDistance(1_240.0))
        assertEquals("3 kilometer", spokenDistance(2_990.0))
        assertEquals("12 kilometer", spokenDistance(12_300.0))
    }
}
