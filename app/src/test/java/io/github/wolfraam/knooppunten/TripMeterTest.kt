package io.github.wolfraam.knooppunten

import io.github.wolfraam.knooppunten.navigation.Fix
import io.github.wolfraam.knooppunten.navigation.TripMeter
import io.github.wolfraam.knooppunten.navigation.formatSpeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TripMeterTest {
    /** ~100 m naar het oosten per stap op 52° NB. */
    private val step = 100.0 / (111_320.0 * kotlin.math.cos(Math.toRadians(52.0)))
    private fun fix(i: Int, accuracy: Double = 5.0) = Fix(52.0, 5.0 + i * step, accuracy)

    @Test
    fun countsDistanceAndAverageOverRidingTime() {
        val m = TripMeter()
        // 100 m per 20 s = 5 m/s (18 km/u).
        for (i in 0..10) m.onFix(fix(i), 5f, i * 20_000L)
        val s = m.stats()
        assertEquals(1_000.0, s.distance, 5.0)
        assertEquals(5.0, s.averageSpeed!!, 0.05)
        assertEquals(5.0, s.speed!!, 0.0)
    }

    @Test
    fun jumpThatCannotBeCycledIsNotCounted() {
        val m = TripMeter()
        // Eerste positie nog van ver weg (emulator in Californië, of de vorige plek van gisteren).
        m.onFix(Fix(37.42, -122.08, 5.0), 0f, 0L)
        m.onFix(fix(0), 5f, 1_000L)
        assertEquals(0.0, m.stats().distance, 0.0)
        // Daarna gewoon verder meten vanaf de nieuwe plek.
        for (i in 1..5) m.onFix(fix(i), 5f, 1_000L + i * 20_000L)
        assertEquals(500.0, m.stats().distance, 3.0)
        assertEquals(5.0, m.stats().averageSpeed!!, 0.05)
        // Een stuk met de trein: 30 km in 10 minuten (180 km/u) telt niet.
        m.onFix(Fix(52.27, 5.0, 5.0), 50f, 701_000L)
        assertEquals(500.0, m.stats().distance, 3.0)
    }

    @Test
    fun fastButPossibleRidingCounts() {
        val m = TripMeter()
        // 400 m in 20 s = 72 km/u, bergaf: telt nog.
        m.onFix(fix(0), 20f, 0L)
        m.onFix(fix(4), 20f, 20_000L)
        assertEquals(400.0, m.stats().distance, 3.0)
    }

    @Test
    fun standingStillAddsNoDistanceAndNoTime() {
        val m = TripMeter()
        m.onFix(fix(0), 5f, 0L)
        m.onFix(fix(1), 5f, 20_000L)
        m.onFix(fix(2), 5f, 40_000L)
        // Tien minuten bij het stoplicht/terras: gps zwerft een paar meter, snelheid nul.
        m.onFix(Fix(52.00003, 5.0 + 2 * step), 0f, 340_000L)
        m.onFix(Fix(51.99997, 5.0 + 2 * step), 0f, 640_000L)
        val stopped = m.stats()
        assertEquals(200.0, stopped.distance, 2.0)
        assertEquals(5.0, stopped.averageSpeed!!, 0.05)
        assertEquals(0.0, stopped.speed!!, 0.0)
        // Weer verder: alleen de rijtijd telt.
        m.onFix(fix(3), 5f, 660_000L)
        m.onFix(fix(4), 5f, 680_000L)
        val after = m.stats()
        assertEquals(400.0, after.distance, 4.0)
        assertEquals(5.0, after.averageSpeed!!, 0.1)
    }

    @Test
    fun inaccurateFixesKeepTheirTimeForTheNextDistance() {
        val m = TripMeter()
        m.onFix(fix(0), 5f, 0L)
        m.onFix(fix(1, accuracy = 120.0), 5f, 20_000L)
        m.onFix(fix(2), 5f, 40_000L)
        assertEquals(5.0, m.stats().averageSpeed!!, 0.05)
    }

    @Test
    fun noAverageInTheFirstSecondsAndNothingAfterFinish() {
        val m = TripMeter()
        m.onFix(fix(0), 5f, 0L)
        m.onFix(fix(1), 5f, 10_000L)
        assertNull(m.stats().averageSpeed)
        m.onFix(fix(2), 5f, 40_000L)
        m.finish()
        m.onFix(fix(5), 5f, 100_000L)
        val s = m.stats()
        assertTrue(s.finished)
        assertEquals(200.0, s.distance, 2.0)
        assertEquals(5.0, s.averageSpeed!!, 0.05)
    }

    @Test
    fun inaccurateFixesDoNotCount() {
        val m = TripMeter()
        m.onFix(fix(0), 5f, 0L)
        m.onFix(fix(3, accuracy = 120.0), 5f, 20_000L)
        assertEquals(0.0, m.stats().distance, 0.0)
    }

    @Test
    fun formatsSpeedInKilometresPerHour() {
        assertEquals("18 km/u", formatSpeed(5.0))
        assertEquals("16,2 km/u", formatSpeed(4.5, decimals = 1))
    }
}
