package nl.fietsknooppunt.navigation

import nl.fietsknooppunt.data.KnooppuntNetwork

/** Ritgegevens voor het navigatiescherm. */
data class TripStats(
    /** Gefietste afstand in meters, ook naast de route. */
    val distance: Double = 0.0,
    /** Huidige snelheid in m/s; null zonder (recente) positie. */
    val speed: Double? = null,
    /** Gemiddelde snelheid in m/s over de tijd dat de rit liep (pauzes niet meegeteld); null in het begin. */
    val averageSpeed: Double? = null,
    val paused: Boolean = false,
    /** De rit is afgelopen (aangekomen): de cijfers staan vast. */
    val finished: Boolean = false,
)

/**
 * Houdt de afgelegde afstand en de rijtijd bij. De tijd loopt vanaf de eerste positie, ook bij
 * stilstand (stoplicht), behalve tijdens een pauze die de gebruiker zelf aanzet. Tijden in
 * milliseconden van een monotone klok.
 */
class TripMeter {
    private var distance = 0.0
    /** Rijtijd van afgeronde stukken (tussen pauzes). */
    private var activeMs = 0L
    /** Begin van het lopende stuk; null vóór de eerste positie, tijdens een pauze en na afloop. */
    private var activeSince: Long? = null
    private var started = false
    private var paused = false
    private var finished = false
    /** Laatste positie die meetelde; daarvandaan wordt de volgende afstand gemeten. */
    private var anchor: Fix? = null
    private var speed: Double? = null

    /** Nieuwe positie met de snelheid van het toestel (m/s) als die bekend is. */
    fun onFix(fix: Fix, deviceSpeed: Float?, now: Long) {
        if (finished) return
        if (!started) {
            started = true
            if (!paused) activeSince = now
        }
        if (paused) {
            speed = deviceSpeed?.toDouble()
            return
        }
        val last = anchor
        if (last == null) {
            anchor = fix
            speed = deviceSpeed?.toDouble()
            return
        }
        val d = KnooppuntNetwork.distance(last.lat, last.lon, fix.lat, fix.lon)
        // Stilstaand zwerft de gps-positie wat; dat is geen gefietste afstand. Het ankerpunt blijft dan
        // staan, zodat langzaam lopen met de fiets later alsnog in één keer meetelt.
        val moving = if (deviceSpeed != null) deviceSpeed >= MIN_MOVING_SPEED else d > maxOf(fix.accuracy, MIN_STEP_M)
        val accurate = fix.accuracy <= 0.0 || fix.accuracy <= MAX_ACCURACY_M
        if (moving && accurate) {
            distance += d
            anchor = fix
        }
        speed = deviceSpeed?.toDouble() ?: if (moving) null else 0.0
    }

    fun pause(now: Long) {
        if (paused || finished) return
        paused = true
        activeSince?.let { activeMs += now - it }
        activeSince = null
        speed = null
    }

    fun resume(now: Long) {
        if (!paused || finished) return
        paused = false
        if (started) activeSince = now
        // Wat er tijdens de pauze verplaatst is (lopen, auto) telt niet mee.
        anchor = null
    }

    /** Aangekomen: de rijtijd en afstand staan vanaf nu vast. */
    fun finish(now: Long) {
        if (finished) return
        activeSince?.let { activeMs += now - it }
        activeSince = null
        finished = true
        paused = false
        speed = null
    }

    fun stats(now: Long): TripStats {
        val ms = activeMs + (activeSince?.let { now - it } ?: 0L)
        val average = if (ms >= MIN_AVERAGE_MS && distance > 0.0) distance / (ms / 1000.0) else null
        return TripStats(
            distance = distance,
            speed = speed,
            averageSpeed = average,
            paused = paused,
            finished = finished,
        )
    }

    companion object {
        /** Vanaf deze snelheid (m/s, ± 2,5 km/u) beweeg je echt. */
        const val MIN_MOVING_SPEED = 0.7f
        /** Zonder snelheid van het toestel: zo ver (m) moet je minstens verplaatst zijn. */
        const val MIN_STEP_M = 5.0
        /** Onnauwkeurigere posities tellen niet mee voor de afstand. */
        const val MAX_ACCURACY_M = 40.0
        /** Pas een gemiddelde tonen na zoveel rijtijd; daarvoor zegt het weinig. */
        const val MIN_AVERAGE_MS = 30_000L
    }
}

/** Snelheid in km/u voor op het scherm: "18 km/u", met [decimals] cijfers achter de komma. */
fun formatSpeed(metersPerSecond: Double, decimals: Int = 0): String =
    String.format(java.util.Locale.forLanguageTag("nl-NL"), "%.${decimals}f km/u", metersPerSecond * 3.6)
