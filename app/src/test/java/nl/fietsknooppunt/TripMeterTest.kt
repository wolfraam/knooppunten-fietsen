package nl.fietsknooppunt

import nl.fietsknooppunt.navigation.Fix
import nl.fietsknooppunt.navigation.TripMeter
import nl.fietsknooppunt.navigation.formatSpeed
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
        val s = m.stats(200_000L)
        assertEquals(1_000.0, s.distance, 5.0)
        assertEquals(5.0, s.averageSpeed!!, 0.05)
        assertEquals(5.0, s.speed!!, 0.0)
    }

    @Test
    fun standingStillAddsNoDistanceButCountsTime() {
        val m = TripMeter()
        m.onFix(fix(0), 5f, 0L)
        m.onFix(fix(1), 5f, 20_000L)
        // Bij het stoplicht: gps zwerft een paar meter, snelheid nul.
        m.onFix(Fix(52.00003, 5.0 + step), 0f, 40_000L)
        m.onFix(Fix(51.99997, 5.0 + step), 0f, 60_000L)
        val s = m.stats(60_000L)
        assertEquals(100.0, s.distance, 1.0)
        assertEquals(100.0 / 60.0, s.averageSpeed!!, 0.01)
    }

    @Test
    fun pauseKeepsAverageAndIgnoresMovementMeanwhile() {
        val m = TripMeter()
        for (i in 0..5) m.onFix(fix(i), 5f, i * 20_000L)
        val before = m.stats(100_000L)
        m.pause(100_000L)
        // Tien minuten pauze, en intussen 1 km verplaatst (lopend, auto): telt niet mee.
        m.onFix(fix(15), 5f, 400_000L)
        val paused = m.stats(700_000L)
        assertTrue(paused.paused)
        assertEquals(before.distance, paused.distance, 0.0)
        assertEquals(before.averageSpeed!!, paused.averageSpeed!!, 1e-9)
        m.resume(700_000L)
        m.onFix(fix(15), 5f, 700_000L)
        m.onFix(fix(16), 5f, 720_000L)
        val after = m.stats(720_000L)
        assertEquals(600.0, after.distance, 5.0)
        assertEquals(5.0, after.averageSpeed!!, 0.05)
    }

    @Test
    fun noAverageInTheFirstSecondsAndNothingAfterFinish() {
        val m = TripMeter()
        m.onFix(fix(0), 5f, 0L)
        m.onFix(fix(1), 5f, 10_000L)
        assertNull(m.stats(10_000L).averageSpeed)
        m.onFix(fix(2), 5f, 40_000L)
        m.finish(40_000L)
        m.onFix(fix(5), 5f, 100_000L)
        val s = m.stats(500_000L)
        assertTrue(s.finished)
        assertEquals(200.0, s.distance, 2.0)
        assertEquals(5.0, s.averageSpeed!!, 0.05)
    }

    @Test
    fun inaccurateFixesDoNotCount() {
        val m = TripMeter()
        m.onFix(fix(0), 5f, 0L)
        m.onFix(fix(3, accuracy = 120.0), 5f, 20_000L)
        assertEquals(0.0, m.stats(20_000L).distance, 0.0)
    }

    @Test
    fun formatsSpeedInKilometresPerHour() {
        assertEquals("18 km/u", formatSpeed(5.0))
        assertEquals("16,2 km/u", formatSpeed(4.5, decimals = 1))
    }
}
