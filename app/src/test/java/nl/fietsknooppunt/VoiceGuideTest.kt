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
import org.junit.Assert.assertTrue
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

    /** Fietst [t] in stappen van [stepM] meter en geeft alles wat gezegd wordt. */
    private fun ride(t: RouteTrack, settings: VoiceSettings, stepM: Double = 5.0, g: VoiceGuide = VoiceGuide()): List<String> {
        val spoken = ArrayList<String>()
        var along = 0.0
        while (along < t.length - 5.0) {
            spoken += g.update(on(along, t), settings)
            along += stepM
        }
        spoken += g.update(on(t.length - 1.0, t).copy(arrived = true, ridden = t.length), settings)
        return spoken
    }

    private val long get() = RouteTrack.build(network, listOf(1L, 4L))!!

    @Test
    fun defaultWarnsAtOneKilometreAndThreeHundredMetres() {
        assertEquals(setOf(300, 1000), VoiceSettings().warnAtM)
        val t = long
        val spoken = ride(t, VoiceSettings())
        assertEquals(
            listOf(
                "Fiets naar knooppunt 40, ${spokenDistance(t.length)}.",
                "Nog 10 kilometer.",
                "Nog 5 kilometer.",
                "Over 1 kilometer knooppunt 40, het eindpunt.",
                "Over 300 meter knooppunt 40, het eindpunt.",
                "Je bent er! Je hebt ${spokenDistance(t.length)} gefietst.",
            ),
            spoken,
        )
    }

    @Test
    fun warnsOnceAtEveryChosenDistance() {
        val all = VoiceSettings(warnAtM = VoiceSettings.WARN_CHOICES.toSet(), distanceEveryKm = 0)
        val warnings = ride(long, all).filter { it.startsWith("Over ") }
        assertEquals(
            listOf("1 kilometer", "900 meter", "800 meter", "700 meter", "600 meter", "500 meter", "400 meter", "300 meter", "200 meter", "100 meter")
                .map { "Over $it knooppunt 40, het eindpunt." },
            warnings,
        )
    }

    @Test
    fun warnsAtEachSingleChosenDistance() {
        for (m in VoiceSettings.WARN_CHOICES) {
            val warnings = ride(long, VoiceSettings(warnAtM = setOf(m))).filter { it.startsWith("Over ") }
            assertEquals("bij $m m", listOf("Over ${spokenDistance(m.toDouble())} knooppunt 40, het eindpunt."), warnings)
        }
    }

    @Test
    fun warnsForEveryKnooppuntOnAShortRoute() {
        // Stukken van ~1 km: de aankondiging op 1 km zou meteen na "Nu naar" komen en vervalt.
        val spoken = ride(track, VoiceSettings(warnAtM = setOf(300, 500, 1000), distanceEveryKm = 1))
        assertEquals(
            listOf(
                "Fiets naar knooppunt 20, 1 kilometer.",
                "Over 500 meter knooppunt 20, daarna naar 30.",
                "Over 300 meter knooppunt 20, daarna naar 30.",
                "Knooppunt 20. Nu naar knooppunt 30, 1 kilometer.",
                // Op hetzelfde moment als het knooppunt: komt één positie later, niet verloren.
                "Nog 1 kilometer.",
                "Over 500 meter knooppunt 30, het eindpunt.",
                "Over 300 meter knooppunt 30, het eindpunt.",
                "Je bent er! Je hebt 2 kilometer gefietst.",
            ),
            spoken,
        )
    }

    @Test
    fun gpsJumpOverSeveralWarnDistancesGivesOneWarning() {
        val g = VoiceGuide()
        val settings = VoiceSettings(warnAtM = VoiceSettings.WARN_CHOICES.toSet(), distanceEveryKm = 0)
        val t = long
        g.update(on(0.0, t), settings)
        assertEquals(listOf("Over 1 kilometer knooppunt 40, het eindpunt."), g.update(on(t.length - 990.0, t), settings))
        // Van 990 naar 450 m: één melding met de echte afstand, niet 900 t/m 500 alle vijf.
        assertEquals(listOf("Over 450 meter knooppunt 40, het eindpunt."), g.update(on(t.length - 450.0, t), settings))
        // GPS-gewiebel terug over 500 m en weer heen: niet opnieuw.
        assertEquals(emptyList<String>(), g.update(on(t.length - 510.0, t), settings))
        assertEquals(emptyList<String>(), g.update(on(t.length - 480.0, t), settings))
        assertEquals(listOf("Over 400 meter knooppunt 40, het eindpunt."), g.update(on(t.length - 395.0, t), settings))
        assertEquals(emptyList<String>(), g.update(on(t.length - 380.0, t), settings))
    }

    @Test
    fun addingAnAlreadyPassedWarnDistanceDoesNotFireLate() {
        val g = VoiceGuide()
        val t = long
        val only300 = VoiceSettings(warnAtM = setOf(300), distanceEveryKm = 0)
        g.update(on(0.0, t), only300)
        assertEquals(emptyList<String>(), g.update(on(t.length - 700.0, t), only300))
        // 1 km pas aangezet na het passeren van 1 km: niets; 500 m komt nog wel.
        val more = only300.copy(warnAtM = setOf(300, 500, 1000))
        assertEquals(emptyList<String>(), g.update(on(t.length - 690.0, t), more))
        assertEquals(listOf("Over 500 meter knooppunt 40, het eindpunt."), g.update(on(t.length - 495.0, t), more))
        assertEquals(listOf("Over 300 meter knooppunt 40, het eindpunt."), g.update(on(t.length - 295.0, t), more))
    }

    @Test
    fun remainingDistanceAtEveryChoiceFromOneToTenKilometres() {
        assertEquals((1..10).toList(), VoiceSettings.DISTANCE_CHOICES)
        val t = long
        val total = t.length
        for (km in VoiceSettings.DISTANCE_CHOICES) {
            val spoken = ride(t, VoiceSettings(distanceEveryKm = km)).filter { it.startsWith("Nog ") }
            // Elk veelvoud van km onder de totale lengte, ook "nog 1 kilometer".
            val expected = (1..(total / 1000.0).toInt()).filter { it % km == 0 && it * 1000.0 < total }
                .sortedDescending().map { "Nog $it kilometer." }
            assertEquals("elke $km km", expected, spoken)
        }
    }

    @Test
    fun everyKindOfAnnouncementIsSpoken() {
        val g = VoiceGuide()
        val s = VoiceSettings(distanceEveryKm = 1)
        val heard = ArrayList<String>()
        heard += g.update(off(0.0, 400.0, started = false), s) // begin: naar de route
        heard += g.update(on(10.0), s) // op de route, volgend knooppunt
        heard += g.update(on(720.0), s) // vooraankondiging
        heard += g.update(on(1020.0), s) // knooppunt gepasseerd
        heard += g.update(on(1010.0).copy(wrongWay = true), s) // verkeerde kant op
        heard += g.update(on(1030.0), s) // nog 1 km
        heard += g.update(off(1100.0, 80.0), s) // van de route af
        heard += g.update(on(1100.0), s) // terug op de route
        heard += g.update(on(1150.0), s)
        heard += g.update(on(track.length - 280.0), s) // vooraankondiging eindpunt
        heard += g.update(on(track.length - 5.0).copy(arrived = true, ridden = 2_100.0), s)
        assertEquals(
            listOf(
                "Fiets naar het begin van de route, 400 meter.",
                "Je bent op de route. Fiets naar knooppunt 20, 1 kilometer.",
                "Over 300 meter knooppunt 20, daarna naar 30.",
                "Knooppunt 20. Nu naar knooppunt 30, 1 kilometer.",
                "Keer om, je fietst de verkeerde kant op.",
                "Nog 1 kilometer.",
                "Je bent van de route af. Ga terug naar de route, 100 meter.",
                "Je bent op de route. Fiets naar knooppunt 30, 900 meter.",
                "Over 300 meter knooppunt 30, het eindpunt.",
                "Je bent er! Je hebt 2,1 kilometer gefietst.",
            ),
            heard,
        )
    }

    @Test
    fun remainingDistanceAfterGpsJumpBelowOneKilometre() {
        val g = VoiceGuide()
        val t = long
        val s = VoiceSettings(distanceEveryKm = 1, warnAtM = setOf(100))
        g.update(on(0.0, t), s)
        assertEquals(listOf("Nog 1 kilometer."), g.update(on(t.length - 1_300.0, t), s))
        assertEquals(listOf("Nog 700 meter."), g.update(on(t.length - 700.0, t), s))
        // Vlak voor het eind niet meer.
        val g2 = VoiceGuide()
        g2.update(on(0.0, t), s)
        g2.update(on(t.length - 1_300.0, t), s)
        assertEquals(emptyList<String>(), g2.update(on(t.length - 150.0, t), s))
    }

    @Test
    fun realRouteGetsEveryAnnouncementAtEveryDistance() {
        // Hilversum, knooppunten 55-31-30-28-26-12: 9,2 km, alle stukken langer dan 1,1 km.
        val real = java.io.File("src/main/assets/knooppunten.csv").bufferedReader().useLines { KnooppuntNetwork.parse(it) }
        val t = RouteTrack.build(real, listOf(412784799L, 45695381L, 45643133L, 45672410L, 263757279L, 357204538L))!!
        val all = VoiceSettings(warnAtM = VoiceSettings.WARN_CHOICES.toSet(), distanceEveryKm = 1)
        // Elf meter per stap: 40 km/u met elke seconde een positie.
        val spoken = ride(t, all, stepM = 11.0)
        val refs = listOf("31", "30", "28", "26", "12")
        val warnings = spoken.filter { it.startsWith("Over ") }
        assertEquals(refs.size * VoiceSettings.WARN_CHOICES.size, warnings.size)
        refs.forEachIndexed { i, ref ->
            val forRef = warnings.filter { it.contains("knooppunt $ref,") }
            assertEquals("knooppunt $ref", VoiceSettings.WARN_CHOICES.size, forRef.size)
            assertEquals(
                "knooppunt $ref",
                VoiceSettings.WARN_CHOICES.reversed().map { spokenDistance(it.toDouble()) },
                forRef.map { it.removePrefix("Over ").substringBefore(" knooppunt") },
            )
            val then = refs.getOrNull(i + 1)?.let { "daarna naar $it." } ?: "het eindpunt."
            assertTrue(forRef.all { it.endsWith(then) })
        }
        assertEquals(
            listOf("Fiets naar knooppunt 31") + refs.zipWithNext { a, b -> "Knooppunt $a. Nu naar knooppunt $b" },
            spoken.filter { it.startsWith("Fiets naar") || it.startsWith("Knooppunt") }.map { it.substringBefore(",") },
        )
        assertEquals((9 downTo 1).map { "Nog $it kilometer." }, spoken.filter { it.startsWith("Nog ") })
        assertEquals("Je bent er! Je hebt 9,2 kilometer gefietst.", spoken.last())
        assertEquals(1 + 4 + 50 + 9 + 1, spoken.size)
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
