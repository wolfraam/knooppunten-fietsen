package io.github.wolfraam.knooppunten.navigation

import io.github.wolfraam.knooppunten.data.KnooppuntNetwork

/** Ritgegevens voor het navigatiescherm. */
data class TripStats(
    /** Gefietste afstand in meters, ook naast de route. */
    val distance: Double = 0.0,
    /** Huidige snelheid in m/s; null zonder (recente) positie. */
    val speed: Double? = null,
    /** Gemiddelde snelheid in m/s over de tijd dat je reed (stilstand niet meegeteld); null in het begin. */
    val averageSpeed: Double? = null,
    /** De rit is afgelopen (aangekomen): de cijfers staan vast. */
    val finished: Boolean = false,
)

/**
 * Houdt de afgelegde afstand en de rijtijd bij. Alleen de tijd waarin je beweegt telt mee: bij
 * stilstand (stoplicht, koffie) loopt de rijtijd niet door, zodat het gemiddelde niet daalt.
 * Een sprong die niet te fietsen is (sneller dan [MAX_SPEED]: een eerste positie die nog van ver
 * weg kwam, de trein, de auto) telt niet mee; vanaf de nieuwe plek wordt verder gemeten.
 * Tijden in milliseconden van een monotone klok.
 */
class TripMeter {
    private var distance = 0.0
    /** Rijtijd die bij een getelde afstand hoort. */
    private var movingMs = 0L
    /** Rijtijd sinds het ankerpunt die nog bij een afstand moet horen (bijv. na onnauwkeurige posities). */
    private var pendingMs = 0L
    /** Tijd van de vorige positie; null vóór de eerste en na afloop. */
    private var lastFixAt: Long? = null
    private var finished = false
    /** Laatste positie die meetelde; daarvandaan wordt de volgende afstand gemeten. */
    private var anchor: Fix? = null
    /** Wanneer [anchor] gemeten is. */
    private var anchorAt = 0L
    private var speed: Double? = null

    /** Nieuwe positie met de snelheid van het toestel (m/s) als die bekend is. */
    fun onFix(fix: Fix, deviceSpeed: Float?, now: Long) {
        if (finished) return
        val previousAt = lastFixAt
        lastFixAt = now
        val last = anchor
        if (last == null || previousAt == null) {
            anchor = fix
            anchorAt = now
            speed = deviceSpeed?.toDouble()
            return
        }
        val d = KnooppuntNetwork.distance(last.lat, last.lon, fix.lat, fix.lon)
        if (d > MIN_JUMP_M && d > MAX_SPEED * (now - anchorAt) / 1000.0) {
            // Niet te fietsen: opnieuw beginnen vanaf hier, zonder afstand of rijtijd.
            anchor = fix
            anchorAt = now
            pendingMs = 0L
            speed = deviceSpeed?.toDouble()
            return
        }
        // Stilstaand zwerft de gps-positie wat; dat is geen gefietste afstand. Het ankerpunt blijft dan
        // staan, zodat langzaam lopen met de fiets later alsnog in één keer meetelt.
        val moving = if (deviceSpeed != null) deviceSpeed >= MIN_MOVING_SPEED else d > maxOf(fix.accuracy, MIN_STEP_M)
        val accurate = fix.accuracy <= 0.0 || fix.accuracy <= MAX_ACCURACY_M
        // Alleen tijd waarin je beweegt telt mee voor het gemiddelde.
        if (moving) pendingMs += now - previousAt
        if (moving && accurate) {
            distance += d
            movingMs += pendingMs
            pendingMs = 0L
            anchor = fix
            anchorAt = now
        }
        speed = deviceSpeed?.toDouble() ?: if (moving) null else 0.0
    }

    /** Aangekomen: de rijtijd en afstand staan vanaf nu vast. */
    fun finish() {
        if (finished) return
        finished = true
        lastFixAt = null
        speed = null
    }

    fun stats(): TripStats {
        val average = if (movingMs >= MIN_AVERAGE_MS && distance > 0.0) distance / (movingMs / 1000.0) else null
        return TripStats(
            distance = distance,
            speed = speed,
            averageSpeed = average,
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
        /** Pas een gemiddelde tonen na zoveel rijtijd (bewegend); daarvoor zegt het weinig. */
        const val MIN_AVERAGE_MS = 30_000L
        /** Sneller dan dit (m/s, 90 km/u) fietst niemand: zo'n verplaatsing is een sprong. */
        const val MAX_SPEED = 25.0
        /** Kortere verplaatsingen zijn nooit een sprong (gps-gewiebel bij snel achter elkaar meten). */
        const val MIN_JUMP_M = 200.0
    }
}

/** Snelheid in km/u voor op het scherm: "18 km/u", met [decimals] cijfers achter de komma. */
fun formatSpeed(metersPerSecond: Double, decimals: Int = 0): String =
    String.format(java.util.Locale.forLanguageTag("nl-NL"), "%.${decimals}f km/u", metersPerSecond * 3.6)
