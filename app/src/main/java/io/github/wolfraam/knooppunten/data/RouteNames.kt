package io.github.wolfraam.knooppunten.data

import kotlin.math.cos

/**
 * Automatische namen voor routes: de plaats bij de start en bij het einde ("Hilversum – Baarn"),
 * of "Rondje Hilversum" als beide in dezelfde plaats liggen. Zonder plaatsen in de buurt de
 * knooppuntnummers ("55 → 31").
 */
object RouteNames {
    const val NEW = "Nieuwe route"

    /**
     * @param start en [end] de coördinaten van het eerste en laatste knooppunt (lat, lon).
     * @param startRef en [endRef] hun nummers, voor als er geen plaats in de buurt is.
     */
    fun name(
        places: PlaceIndex,
        start: Pair<Double, Double>,
        end: Pair<Double, Double>,
        startRef: String,
        endRef: String,
    ): String {
        val from = places.nearest(start.first, start.second)
        val to = places.nearest(end.first, end.second)
        return when {
            from != null && to != null && from.name == to.name -> "Rondje ${from.name}"
            from != null && to != null -> "${from.name} – ${to.name}"
            else -> "$startRef → $endRef"
        }
    }
}

/**
 * De plaats die bij ([lat], [lon]) hoort: liefst een stad, plaats of dorp binnen [preferKm];
 * anders wat er het dichtst bij ligt binnen [maxKm] (ook een buurtschap); anders null. Wijken
 * tellen niet mee: een route vanuit Lunetten heet naar Utrecht.
 */
fun PlaceIndex.nearest(lat: Double, lon: Double, preferKm: Double = 4.0, maxKm: Double = 8.0): Place? {
    val cosLat = cos(Math.toRadians(lat))
    fun km(p: Place): Double {
        val dLat = (p.lat - lat) * 111.2
        val dLon = (p.lon - lon) * 111.2 * cosLat
        return kotlin.math.sqrt(dLat * dLat + dLon * dLon)
    }
    var bestNamed: Place? = null
    var bestNamedKm = Double.MAX_VALUE
    var bestAny: Place? = null
    var bestAnyKm = Double.MAX_VALUE
    for (p in places) {
        if (p.kind == PlaceKind.DISTRICT) continue
        val d = km(p)
        if (d < bestAnyKm) { bestAny = p; bestAnyKm = d }
        if (p.kind != PlaceKind.HAMLET && d < bestNamedKm) { bestNamed = p; bestNamedKm = d }
    }
    return when {
        bestNamed != null && bestNamedKm <= preferKm -> bestNamed
        bestAny != null && bestAnyKm <= maxKm -> bestAny
        else -> null
    }
}
