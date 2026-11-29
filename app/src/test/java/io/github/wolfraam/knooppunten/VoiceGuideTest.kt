package io.github.wolfraam.knooppunten

import io.github.wolfraam.knooppunten.data.KnooppuntNetwork
import io.github.wolfraam.knooppunten.navigation.Fix
import io.github.wolfraam.knooppunten.navigation.NavigateUiState
import io.github.wolfraam.knooppunten.navigation.Rejoin
import io.github.wolfraam.knooppunten.navigation.RouteTrack
import io.github.wolfraam.knooppunten.navigation.Announcement
import io.github.wolfraam.knooppunten.navigation.VoiceGuide
import io.github.wolfraam.knooppunten.navigation.VoiceSettings
import io.github.wolfraam.knooppunten.navigation.compassDirection
import io.github.wolfraam.knooppunten.navigation.relativeDirection
import io.github.wolfraam.knooppunten.navigation.spokenDistance
import io.github.wolfraam.knooppunten.navigation.turnPhrase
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
            "N,5,50,52.009,5.0146", // ~1 km ten noorden van 2
            "N,6,60,51.991,5.0146", // ~1 km ten zuiden van 2
            "E,1,2", "E,2,3", "E,1,4", "E,2,5", "E,2,6",
        )
    )
    private val track = RouteTrack.build(network, listOf(1L, 2L, 3L))!!
    /** Naar het oosten tot 20, daar linksaf naar het noorden. */
    private val left = RouteTrack.build(network, listOf(1L, 2L, 5L))!!

    private fun on(along: Double, t: RouteTrack = track) = NavigateUiState(
        routeId = 1, loading = false, track = t, position = Fix(52.0, 5.0),
        along = along, onRoute = true, started = true, info = t.info(along),
    )

    /** Naast de route; het terugkeerpunt ligt [distance] meter ten noorden van de fietser. */
    private fun off(along: Double, distance: Double, started: Boolean = true): NavigateUiState {
        val r = Rejoin(along, 52.0 + distance / 111_195.0, 5.0, distance)
        return on(along).copy(onRoute = false, rejoin = r, started = started, info = track.rejoinInfo(r))
    }

    @Test
    fun announcesKnooppuntenAlongTheRoute() {
        val g = VoiceGuide()
        assertEquals(listOf("Fiets naar knooppunt 20, 1 kilometer."), g.update(on(0.0)))
        assertEquals(emptyList<String>(), g.update(on(600.0)))
        assertEquals(listOf("Over 300 meter knooppunt 20, daar rechtdoor naar 30."), g.update(on(720.0)))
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
    fun saysWhichWayToGoAtTheNextKnooppunt() {
        val g = VoiceGuide()
        g.update(on(0.0, left))
        assertEquals(listOf("Over 300 meter knooppunt 20, daar linksaf naar 50."), g.update(on(720.0, left)))
        assertEquals(emptyList<String>(), g.update(on(900.0, left)))
        // Vlak ervoor nog eens, kort.
        assertEquals(listOf("Bij knooppunt 20 linksaf."), g.update(on(950.0, left)))
        assertEquals(emptyList<String>(), g.update(on(960.0, left)))
        assertEquals(listOf("Knooppunt 20. Nu naar knooppunt 50, 1 kilometer."), g.update(on(1020.0, left)))
    }

    @Test
    fun turnDirections() {
        val right = RouteTrack.build(network, listOf(1L, 2L, 6L))!!
        assertEquals(-90f, left.turnAt(1)!!, 2f)
        assertEquals(90f, right.turnAt(1)!!, 2f)
        assertEquals(0f, track.turnAt(1)!!, 2f)
        assertEquals(null, track.turnAt(0))
        assertEquals(null, track.turnAt(2))
        assertEquals("rechtdoor", turnPhrase(10f))
        assertEquals("schuin linksaf", turnPhrase(-45f))
        assertEquals("rechtsaf", turnPhrase(90f))
        assertEquals("scherp linksaf", turnPhrase(-140f))
        assertEquals("omkeren", turnPhrase(178f))
        // Heen en terug: bij het keerpunt omkeren.
        val back = RouteTrack.build(network, listOf(1L, 2L, 1L))!!
        val g = VoiceGuide()
        g.update(on(0.0, back))
        assertEquals(listOf("Over 300 meter knooppunt 20, daar omkeren naar 10."), g.update(on(720.0, back)))
        assertEquals(listOf("Bij knooppunt 20 keer je om."), g.update(on(950.0, back)))
    }

    @Test
    fun noLastCueAfterACloseWarning() {
        val g = VoiceGuide()
        val s = VoiceSettings(warnAtM = setOf(100))
        g.update(on(0.0, left), s)
        assertEquals(listOf("Over 100 meter knooppunt 20, daar linksaf naar 50."), g.update(on(905.0, left), s))
        assertEquals(emptyList<String>(), g.update(on(950.0, left), s))
    }

    @Test
    fun saysOffRouteOnlyOnceWhenHoveringAtTheEdge() {
        val g = VoiceGuide()
        g.update(on(100.0))
        assertEquals(
            listOf("Je bent van de route af. De route ligt 100 meter ten noorden van je."),
            g.update(off(300.0, 95.0)),
        )
        assertEquals(listOf("Je bent terug op de route. Fiets naar knooppunt 20, 650 meter."), g.update(on(350.0)))
        // Meteen weer ernaast en weer terug: niets nieuws.
        assertEquals(emptyList<String>(), g.update(off(360.0, 60.0)))
        assertEquals(emptyList<String>(), g.update(on(370.0)))
        // Pas na een stuk over de route mag het weer.
        assertEquals(emptyList<String>(), g.update(on(520.0)))
        assertEquals(
            listOf("Je bent van de route af. De route ligt 100 meter ten noorden van je."),
            g.update(off(530.0, 95.0)),
        )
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
            listOf("Je bent van de route af. De route ligt 100 meter ten noorden van je."),
            g.update(off(300.0, 95.0)),
        )
        assertEquals(emptyList<String>(), g.update(off(300.0, 120.0)))
        assertEquals(listOf("Je bent terug op de route. Fiets naar knooppunt 20, 650 meter."), g.update(on(350.0)))
    }

    /** Terug op de route (die hier naar het oosten loopt) met koers [gps], na een stuk ernaast. */
    private fun rejoinWith(gps: Float?): List<String> {
        val g = VoiceGuide()
        g.update(on(100.0))
        g.update(off(300.0, 95.0))
        return g.update(on(350.0).copy(routeHeading = 90f, gpsHeading = gps))
    }

    @Test
    fun saysWhichWayTheRouteGoesWhenRejoining() {
        // Van het zuiden naar het noorden aan komen fietsen: de route gaat naar rechts.
        assertEquals(listOf("Je bent terug op de route. Sla hier rechtsaf, naar knooppunt 20, 650 meter."), rejoinWith(0f))
        assertEquals(listOf("Je bent terug op de route. Sla hier linksaf, naar knooppunt 20, 650 meter."), rejoinWith(180f))
        assertEquals(listOf("Je bent terug op de route. Ga hier schuin linksaf, naar knooppunt 20, 650 meter."), rejoinWith(135f))
        assertEquals(listOf("Je bent terug op de route. Ga hier schuin rechtsaf, naar knooppunt 20, 650 meter."), rejoinWith(45f))
        assertEquals(listOf("Je bent terug op de route. Fiets rechtdoor naar knooppunt 20, 650 meter."), rejoinWith(80f))
        assertEquals(listOf("Je bent terug op de route. Keer om, naar knooppunt 20, 650 meter."), rejoinWith(270f))
        // Stilstaand: windrichting.
        assertEquals(listOf("Je bent terug op de route. Fiets in oostelijke richting naar knooppunt 20, 650 meter."), rejoinWith(null))
    }

    @Test
    fun noSecondTurnAroundAfterRejoiningTheWrongWay() {
        val g = VoiceGuide()
        g.update(on(100.0))
        g.update(off(300.0, 95.0))
        assertEquals(
            listOf("Je bent terug op de route. Keer om, naar knooppunt 20, 650 meter."),
            g.update(on(350.0).copy(routeHeading = 90f, gpsHeading = 270f, wrongWay = true)),
        )
        assertEquals(emptyList<String>(), g.update(on(340.0).copy(routeHeading = 90f, gpsHeading = 270f, wrongWay = true)))
    }

    @Test
    fun directionAlsoWhenOffRouteAnnouncementsAreOff() {
        val g = VoiceGuide()
        val s = VoiceSettings(enabled = Announcement.entries.toSet() - Announcement.OFF_ROUTE)
        g.update(on(100.0), s)
        g.update(off(300.0, 95.0), s)
        assertEquals(
            listOf("Sla hier rechtsaf, naar knooppunt 20, 650 meter."),
            g.update(on(350.0).copy(routeHeading = 90f, gpsHeading = 0f), s),
        )
    }

    @Test
    fun startsOffRouteTowardsTheBeginning() {
        val g = VoiceGuide()
        assertEquals(listOf("Het begin van de route ligt 800 meter ten noorden van je."), g.update(off(0.0, 820.0, started = false)))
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
                "Over 500 meter knooppunt 20, daar rechtdoor naar 30.",
                "Over 300 meter knooppunt 20, daar rechtdoor naar 30.",
                "Bij knooppunt 20 rechtdoor.",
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
                "Het begin van de route ligt 400 meter ten noorden van je.",
                "Je bent op de route. Fiets naar knooppunt 20, 1 kilometer.",
                "Over 300 meter knooppunt 20, daar rechtdoor naar 30.",
                "Knooppunt 20. Nu naar knooppunt 30, 1 kilometer.",
                "Keer om, je fietst de verkeerde kant op.",
                "Nog 1 kilometer.",
                "Je bent van de route af. De route ligt 100 meter ten noorden van je.",
                "Je bent terug op de route. Fiets naar knooppunt 30, 900 meter.",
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
            // Met welke kant je daar op gaat: "daar rechtsaf naar 30."
            val then = refs.getOrNull(i + 1)?.let { " naar $it." } ?: "het eindpunt."
            assertTrue(forRef.all { it.endsWith(then) })
            if (i + 1 < refs.size) assertTrue(forRef.all { it.contains(", daar ") })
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
    fun remainingDistanceCountsDownToTheEnd() {
        // Bijna 12 km, elke 3 km: geteld vanaf het eind, dus nog 9, 6 en 3 km (niet 3, 6, 9 gefietst).
        val spoken = ride(long, VoiceSettings(distanceEveryKm = 3)).filter { it.startsWith("Nog ") }
        assertEquals(listOf("Nog 9 kilometer.", "Nog 6 kilometer.", "Nog 3 kilometer."), spoken)
    }

    /** Klok voor de tests, in milliseconden. */
    private var now = 0L
    private fun clockedGuide() = VoiceGuide { now }

    /** Naast de route, [north] meter ten zuiden van de route (die dus ten noorden ligt), op [east] meter oostelijk. */
    private fun offAt(east: Double, north: Double, heading: Float?): NavigateUiState {
        val lon = 5.0 + east / (111_195.0 * Math.cos(Math.toRadians(52.0)))
        val r = Rejoin(300.0, 52.0 + north / 111_195.0, lon, north)
        return on(300.0).copy(
            position = Fix(52.0, lon), onRoute = false, rejoin = r, gpsHeading = heading, info = track.rejoinInfo(r),
        )
    }

    @Test
    fun tellsWhereTheRouteIsEveryFewSecondsWhileOffRoute() {
        now = 0L
        val g = clockedGuide()
        val s = VoiceSettings(offRouteRepeatS = 30)
        g.update(on(100.0), s)
        // Naar het oosten fietsend, de route ligt ten noorden: links.
        assertEquals(
            listOf("Je bent van de route af. De route ligt 100 meter links van je."),
            g.update(offAt(0.0, 90.0, heading = 90f), s),
        )
        now = 20_000L
        assertEquals(emptyList<String>(), g.update(offAt(60.0, 200.0, heading = 0f), s))
        now = 30_000L
        // Inmiddels naar het noorden afgebogen maar verder weg: recht voor je.
        assertEquals(listOf("De route ligt 300 meter recht voor je."), g.update(offAt(120.0, 300.0, heading = 10f), s))
        now = 45_000L
        assertEquals(emptyList<String>(), g.update(offAt(180.0, 300.0, heading = 200f), s))
        now = 61_000L
        assertEquals(listOf("De route ligt 300 meter achter je."), g.update(offAt(240.0, 300.0, heading = 200f), s))
        // Terug op de route: één keer gemeld, daarna niets meer over de route.
        now = 200_000L
        assertEquals(listOf("Je bent terug op de route. Fiets naar knooppunt 20, 650 meter."), g.update(on(350.0), s))
        assertEquals(emptyList<String>(), g.update(on(360.0), s))
    }

    @Test
    fun noRepeatWhileStandingStillOrWhenSwitchedOff() {
        now = 0L
        val g = clockedGuide()
        val s = VoiceSettings(offRouteRepeatS = 15)
        g.update(on(100.0), s)
        g.update(offAt(0.0, 200.0, heading = null), s)
        // Stilstaand (alleen GPS-gewiebel): niet om de 15 seconden opnieuw.
        now = 16_000L
        assertEquals(emptyList<String>(), g.update(offAt(5.0, 200.0, heading = null), s))
        now = 60_000L
        assertEquals(emptyList<String>(), g.update(offAt(10.0, 200.0, heading = null), s))
        // Weer gaan fietsen: meteen, zonder koers met windrichting.
        assertEquals(listOf("De route ligt 200 meter ten noorden van je."), g.update(offAt(40.0, 200.0, heading = null), s))

        now = 0L
        val quiet = clockedGuide()
        val never = VoiceSettings(offRouteRepeatS = 0)
        quiet.update(on(100.0), never)
        quiet.update(offAt(0.0, 200.0, heading = 90f), never)
        now = 600_000L
        assertEquals(emptyList<String>(), quiet.update(offAt(500.0, 250.0, heading = 90f), never))
    }

    @Test
    fun directionsAroundTheClock() {
        assertEquals("recht voor je", relativeDirection(0f))
        assertEquals("recht voor je", relativeDirection(-20f))
        assertEquals("rechtsvoor je", relativeDirection(45f))
        assertEquals("rechts van je", relativeDirection(100f))
        assertEquals("rechtsachter je", relativeDirection(130f))
        assertEquals("achter je", relativeDirection(180f))
        assertEquals("linksachter je", relativeDirection(-140f))
        assertEquals("links van je", relativeDirection(270f))
        assertEquals("linksvoor je", relativeDirection(-45f))
        assertEquals("ten noorden van je", compassDirection(355f))
        assertEquals("ten zuidoosten van je", compassDirection(140f))
        assertEquals("ten westen van je", compassDirection(268f))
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
