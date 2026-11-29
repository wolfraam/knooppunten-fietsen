package io.github.wolfraam.knooppunten.navigation

import io.github.wolfraam.knooppunten.data.Knooppunt
import io.github.wolfraam.knooppunten.data.KnooppuntNetwork
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Een plek op het traject: [along] meter vanaf het begin, [offset] meter ernaast. */
data class TrackMatch(val along: Double, val offset: Double)

/**
 * Punt om terug op de route te komen: [along] meter langs het traject, op ([lat], [lon]),
 * [distance] meter hemelsbreed van de fietser.
 */
data class Rejoin(val along: Double, val lat: Double, val lon: Double, val distance: Double)

/** Een gemeten positie; [accuracy] in meters. */
data class Fix(val lat: Double, val lon: Double, val accuracy: Double = 0.0)

/**
 * Het traject van een route als één doorlopende lijn over de weg, met per hoekpunt de
 * afstand vanaf het begin. Verbindingen zonder bekend pad lopen recht.
 */
class RouteTrack private constructor(
    /** Hoekpunten als `[lat0, lon0, lat1, lon1, …]`. */
    private val points: DoubleArray,
    /** Afstand langs het traject tot elk hoekpunt, in meters. */
    private val along: DoubleArray,
    val knooppunten: List<Knooppunt>,
    /** Afstand langs het traject tot elk knooppunt van [knooppunten]. */
    val nodeAlong: DoubleArray,
    /** Per knooppunt van [knooppunten] de plek in de lijst waaruit het traject is gebouwd. */
    val sourceIndex: IntArray,
) {
    val length: Double get() = along.last()
    val vertexCount: Int get() = along.size

    fun lat(i: Int): Double = points[2 * i]
    fun lon(i: Int): Double = points[2 * i + 1]
    fun alongAt(i: Int): Double = along[i]

    /** Index van het laatste hoekpunt op of vóór [distance] meter. */
    fun vertexBefore(distance: Double): Int {
        val i = along.binarySearch(distance.coerceIn(0.0, length))
        return (if (i >= 0) i else -i - 2).coerceIn(0, vertexCount - 1)
    }

    /** Het punt [distance] meter langs het traject, als `lat to lon`. */
    fun pointAt(distance: Double): Pair<Double, Double> {
        val i = vertexBefore(distance)
        if (i >= vertexCount - 1) return lat(i) to lon(i)
        val span = along[i + 1] - along[i]
        val t = if (span <= 0.0) 0.0 else ((distance - along[i]) / span).coerceIn(0.0, 1.0)
        return (lat(i) + t * (lat(i + 1) - lat(i))) to (lon(i) + t * (lon(i + 1) - lon(i)))
    }

    /** Rijrichting (graden vanaf noord, met de klok mee) rond [distance], of null op een traject zonder lengte. */
    fun bearingAt(distance: Double): Float? {
        if (length <= 0.0) return null
        val from = (distance - 10.0).coerceIn(0.0, max(0.0, length - 1.0))
        val to = (distance + 25.0).coerceIn(from + 1.0, length)
        val (lat1, lon1) = pointAt(from)
        val (lat2, lon2) = pointAt(to)
        if (lat1 == lat2 && lon1 == lon2) return null
        return bearing(lat1, lon1, lat2, lon2)
    }

    /**
     * De bocht bij knooppunt [index] van [knooppunten]: hoeveel graden de route daar afbuigt,
     * -180..180 met positief naar rechts. Vergelijkt de richting van de laatste [TURN_SPAN_M] meter
     * ervoor met die van de eerste [TURN_SPAN_M] meter erna. Null bij het begin en het eind, of als
     * er geen richting te bepalen is.
     */
    fun turnAt(index: Int): Float? {
        if (index <= 0 || index >= knooppunten.size - 1) return null
        val at = nodeAlong[index]
        val (lat0, lon0) = pointAt(at - TURN_SPAN_M)
        val (lat1, lon1) = pointAt(at)
        val (lat2, lon2) = pointAt(at + TURN_SPAN_M)
        if ((lat0 == lat1 && lon0 == lon1) || (lat1 == lat2 && lon1 == lon2)) return null
        val incoming = bearing(lat0, lon0, lat1, lon1)
        val outgoing = bearing(lat1, lon1, lat2, lon2)
        return ((outgoing - incoming) % 360f + 540f) % 360f - 180f
    }

    /**
     * De plek op het traject die het best bij ([lat], [lon]) past, gezocht tussen [from] en [to]
     * meter. Liggen meerdere stukken ongeveer even dichtbij (heen en terug over dezelfde weg, een
     * rondje), dan wint het eerste stuk vanaf [preferFrom]; zo springt de voortgang niet vooruit.
     * Met [heading] (koers van het toestel) wint daarbij eerst een stuk dat dezelfde kant op loopt:
     * zo kom je na het keerpunt van heen-en-terug op de terugweg in plaats van achteruit op de heenweg.
     */
    fun match(
        lat: Double,
        lon: Double,
        from: Double = Double.NEGATIVE_INFINITY,
        to: Double = Double.POSITIVE_INFINITY,
        preferFrom: Double = 0.0,
        heading: Float? = null,
    ): TrackMatch? {
        if (vertexCount == 1) {
            return TrackMatch(0.0, KnooppuntNetwork.distance(lat, lon, lat(0), lon(0)))
        }
        // Lokale vlakke benadering in meters rond het gezochte punt; ruim nauwkeurig genoeg.
        val kx = cos(Math.toRadians(lat)) * METERS_PER_DEGREE
        val candidates = ArrayList<TrackMatch>()
        /** Koers van het stuk van elke kandidaat (graden vanaf noord). */
        val directions = ArrayList<Float>()
        for (j in 0 until vertexCount - 1) {
            if (along[j + 1] < from || along[j] > to) continue
            val ax = (lon(j) - lon) * kx
            val ay = (lat(j) - lat) * METERS_PER_DEGREE
            val dx = (lon(j + 1) - lon) * kx - ax
            val dy = (lat(j + 1) - lat) * METERS_PER_DEGREE - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
            val offset = hypot(ax + t * dx, ay + t * dy)
            candidates.add(TrackMatch(along[j] + t * (along[j + 1] - along[j]), offset))
            directions.add(((Math.toDegrees(atan2(dx, dy)) + 360.0) % 360.0).toFloat())
        }
        if (candidates.isEmpty()) return null
        val best = candidates.minOf { it.offset }
        val close = candidates.indices.filter { candidates[it].offset <= best + AMBIGUITY_M }
        val ahead = close.filter { candidates[it].along >= preferFrom }
        val sameWay = if (heading == null) emptyList() else ahead.filter { angleBetween(directions[it], heading) < 90f }
        val pick = sameWay.minByOrNull { candidates[it].along }
            ?: ahead.minByOrNull { candidates[it].along }
            ?: close.minBy { candidates[it].offset }
        return candidates[pick]
    }

    /** Wat er vanaf [distance] meter langs het traject nog komt. */
    fun info(distance: Double): NavInfo {
        val next = nodeAlong.indices.firstOrNull { nodeAlong[it] > distance + PASSED_M }
        return NavInfo(
            next = next,
            distanceToNext = next?.let { (nodeAlong[it] - distance).coerceAtLeast(0.0) } ?: 0.0,
            afterNext = next?.let { it + 1 }?.takeIf { it < knooppunten.size },
            remainingNodes = next?.let { knooppunten.size - it } ?: 0,
            remainingDistance = (length - distance).coerceAtLeast(0.0),
        )
    }

    /**
     * Waar de fietser die naast de route zit het best terug kan komen, vanaf [from] meter langs het
     * traject (wat daarvoor ligt is al gefietst). Gekozen wordt het punt met de laagste
     * `afstand hemelsbreed + SKIP_WEIGHT × overgeslagen meters`: meestal het dichtstbijzijnde punt,
     * maar een stuk route verderop dat iets dichterbij ligt is het niet waard om ervoor over te slaan.
     */
    fun rejoin(lat: Double, lon: Double, from: Double): Rejoin? {
        val start = from.coerceIn(0.0, length)
        if (vertexCount == 1 || start >= length) {
            val (pLat, pLon) = pointAt(start)
            return Rejoin(start, pLat, pLon, KnooppuntNetwork.distance(lat, lon, pLat, pLon))
        }
        val kx = cos(Math.toRadians(lat)) * METERS_PER_DEGREE
        // Bij een stuk met hellingsgewicht w ligt het minimum w·h/√(1−w²) vóór de loodrechte voet.
        val lead = SKIP_WEIGHT / sqrt(1 - SKIP_WEIGHT * SKIP_WEIGHT)
        var best: Rejoin? = null
        var bestCost = Double.POSITIVE_INFINITY
        for (j in 0 until vertexCount - 1) {
            if (along[j + 1] <= start) continue
            val span = along[j + 1] - along[j]
            if (span <= 0.0) continue
            // Alleen het deel van het stuk vanaf [start].
            val t0 = ((start - along[j]) / span).coerceIn(0.0, 1.0)
            val ax = (lon(j) - lon) * kx
            val ay = (lat(j) - lat) * METERS_PER_DEGREE
            val dx = (lon(j + 1) - lon) * kx - ax
            val dy = (lat(j + 1) - lat) * METERS_PER_DEGREE - ay
            val len = hypot(dx, dy)
            val t = if (len == 0.0) t0 else {
                val foot = -(ax * dx + ay * dy) / (len * len)
                val h = abs(ax * dy - ay * dx) / len
                (foot - lead * h / len).coerceIn(t0, 1.0)
            }
            val distance = hypot(ax + t * dx, ay + t * dy)
            val at = along[j] + t * span
            val cost = distance + SKIP_WEIGHT * (at - start)
            if (cost < bestCost) {
                bestCost = cost
                best = Rejoin(at, lat(j) + t * (lat(j + 1) - lat(j)), lon(j) + t * (lon(j + 1) - lon(j)), distance)
            }
        }
        return best
    }

    /**
     * Wat er nog komt als je via [r] terug op de route gaat. Een knooppunt vlak vóór het
     * terugkeerpunt telt nog mee: daar ga je in de praktijk langs.
     */
    fun rejoinInfo(r: Rejoin): NavInfo {
        val next = nodeAlong.indices.firstOrNull { nodeAlong[it] >= r.along - PASSED_M }
        return NavInfo(
            next = next,
            distanceToNext = next?.let { r.distance + (nodeAlong[it] - r.along).coerceAtLeast(0.0) } ?: r.distance,
            afterNext = next?.let { it + 1 }?.takeIf { it < knooppunten.size },
            remainingNodes = next?.let { knooppunten.size - it } ?: 0,
            remainingDistance = r.distance + (length - r.along).coerceAtLeast(0.0),
        )
    }

    companion object {
        private const val METERS_PER_DEGREE = 111_195.0
        /** Stukken die tot zoveel meter verder liggen dan het dichtstbijzijnde tellen als even dichtbij. */
        private const val AMBIGUITY_M = 15.0
        /** Zo dicht bij een knooppunt geldt het als gepasseerd en wordt het knooppunt erna 'volgende'. */
        const val PASSED_M = 15.0
        /** Over zoveel meter voor en na een knooppunt wordt de richting voor [turnAt] bepaald. */
        private const val TURN_SPAN_M = 40.0
        /** Hoe zwaar overgeslagen route telt bij het kiezen van het terugkeerpunt (per meter). */
        private const val SKIP_WEIGHT = 0.25

        /** Het traject langs [nodeIds]; null als geen enkel knooppunt bekend is. */
        fun build(network: KnooppuntNetwork, nodeIds: List<Long>): RouteTrack? {
            val nodes = ArrayList<Knooppunt>()
            val source = ArrayList<Int>()
            for ((index, id) in nodeIds.withIndex()) {
                val k = network[id] ?: continue
                if (nodes.lastOrNull()?.id != k.id) {
                    nodes.add(k)
                    source.add(index)
                }
            }
            if (nodes.isEmpty()) return null

            val pts = ArrayList<Double>()
            val dist = ArrayList<Double>()
            val nodeAlong = DoubleArray(nodes.size)
            fun add(lat: Double, lon: Double) {
                val d = if (dist.isEmpty()) 0.0 else {
                    dist.last() + KnooppuntNetwork.distance(pts[pts.size - 2], pts[pts.size - 1], lat, lon)
                }
                pts.add(lat); pts.add(lon); dist.add(d)
            }
            add(nodes[0].lat, nodes[0].lon)
            for (i in 1 until nodes.size) {
                val a = nodes[i - 1]
                val b = nodes[i]
                // Begin en eind van een pad liggen niet precies op het knooppunt: gebruik het knooppunt zelf.
                network.path(a.id, b.id)?.let { p ->
                    for (k in 1 until p.size / 2 - 1) add(p[2 * k], p[2 * k + 1])
                }
                add(b.lat, b.lon)
                nodeAlong[i] = dist.last()
            }
            return RouteTrack(pts.toDoubleArray(), dist.toDoubleArray(), nodes, nodeAlong, source.toIntArray())
        }

        /** Begin-koers van (lat1, lon1) naar (lat2, lon2) in graden vanaf noord, 0 tot 360. */
        fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
            val p1 = Math.toRadians(lat1)
            val p2 = Math.toRadians(lat2)
            val dl = Math.toRadians(lon2 - lon1)
            val y = sin(dl) * cos(p2)
            val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
            return ((Math.toDegrees(atan2(y, x)) + 360.0) % 360.0).toFloat()
        }

        /** Hoek tussen twee koersen, 0 tot 180 graden. */
        fun angleBetween(a: Float, b: Float): Float = abs(((a - b) % 360f + 540f) % 360f - 180f)
    }
}

/**
 * Wat er nog komt. [next] en [afterNext] zijn indexen in [RouteTrack.knooppunten];
 * [next] is null als het laatste knooppunt bereikt is. [remainingNodes] telt [next] mee.
 */
data class NavInfo(
    val next: Int?,
    val distanceToNext: Double,
    val afterNext: Int?,
    val remainingNodes: Int,
    val remainingDistance: Double,
)

/**
 * Houdt bij waar de fietser op het traject is. De eerste positie wordt gekoppeld aan het
 * dichtstbijzijnde punt van het hele traject; daarna wordt eerst vlak om de vorige plek gezocht,
 * zodat een rondje of heen-en-terug over dezelfde weg niet verspringt.
 */
class RouteProgress(val track: RouteTrack) {
    /** Meters langs het traject; null zolang er geen positie is geweest. */
    var along: Double? = null
        private set
    /** Afstand tot het traject bij de laatste positie. */
    var offset: Double = 0.0
        private set
    var onRoute: Boolean = false
        private set
    /** Waar de fietser voor het eerst op de route was, om de gefietste afstand te bepalen. */
    var startAlong: Double? = null
        private set
    /** Naast de route: waar je het best terug kunt komen. Op de route null. */
    var rejoin: Rejoin? = null
        private set
    /** Op de route, maar de verkeerde kant op: tegen de richting van het traject in. */
    var wrongWay: Boolean = false
        private set

    // Voor [wrongWay]: hoe vaak achter elkaar de koers van het toestel tegen het traject in ging
    // (en waar dat begon), hoe vaak weer mee, en de verste en de laagste plek op het traject.
    private var againstCount = 0
    private var againstFrom = 0.0
    private var withCount = 0
    private var peak: Double? = null
    private var trough = 0.0

    /**
     * Vanaf hier telt de route als 'bij het einde'. Wie de route nog niet gereden heeft en daar is
     * (navigatie aangezet op de bestemming, het eind van een rondje, een oude positie van de vorige
     * rit), wordt eerst naar het begin gestuurd in plaats van meteen aangekomen te zijn.
     */
    private val endZone = track.length - minOf(END_ZONE_M, track.length / 2)

    /**
     * Gaat verder op een aangepaste route: [along] is waar je op dit traject bent, [startAlong] waar
     * je voor het eerst op de route was. De volgende [update] zoekt vanaf daar.
     */
    fun resume(along: Double, startAlong: Double?) {
        this.along = along.coerceIn(0.0, track.length)
        this.startAlong = startAlong?.coerceAtMost(this.along!!)
    }

    /** Nieuwe positie; [gpsBearing] is de koers van het toestel als het (snel genoeg) beweegt. */
    fun update(fix: Fix, gpsBearing: Float? = null) {
        // Bij een onnauwkeurige positie niet te snel 'van de route af' melden.
        val current = along
        // Eenmaal naast de route pas weer erop als je duidelijk dichterbij bent, zodat fietsen langs
        // de grens niet steeds "van de route af" en "terug op de route" geeft.
        val threshold = max(OFF_ROUTE_M, fix.accuracy) - if (current != null && !onRoute) REJOIN_MARGIN_M else 0.0
        val near = current?.let { track.match(fix.lat, fix.lon, it - BEHIND_M, it + AHEAD_M, it - JITTER_M, gpsBearing) }
        if (near != null && near.offset <= threshold) {
            accept(near, onRoute = true)
        } else {
            // Ver van de vorige plek (begin, na een omweg of na lang scherm-uit): het hele traject.
            val any = track.match(fix.lat, fix.lon, preferFrom = current?.minus(JITTER_M) ?: 0.0, heading = gpsBearing) ?: return
            val on = any.offset <= threshold
            if (current == null || on) accept(any, on) else {
                offset = any.offset
                onRoute = false
            }
        }
        rejoin = if (onRoute) null else along?.let { rejoinFrom(fix, it) }
        checkDirection(gpsBearing)
    }

    /**
     * Verkeerd om: de koers van het toestel gaat een paar keer achter elkaar tegen het traject in
     * én de plek op het traject loopt terug, of (ook langzaam of zonder koers) de plek is flink
     * teruggelopen. Weer goed zodra de koers een paar keer meegaat of je weer een stuk vooruit bent.
     * Alleen op de route; ernaast wijst het terugkeerpunt de weg.
     */
    private fun checkDirection(gpsBearing: Float?) {
        val a = along
        if (!onRoute || a == null) {
            wrongWay = false
            againstCount = 0
            withCount = 0
            peak = null
            return
        }
        val routeBearing = track.bearingAt(a)
        if (gpsBearing != null && routeBearing != null) {
            val diff = RouteTrack.angleBetween(gpsBearing, routeBearing)
            when {
                diff >= AGAINST_DEG -> {
                    if (againstCount == 0) againstFrom = a
                    againstCount++
                    withCount = 0
                }
                diff <= ALONG_DEG -> {
                    withCount++
                    againstCount = 0
                }
                else -> withCount = 0
            }
        }
        val top = maxOf(peak ?: a, a)
        if (wrongWay) {
            trough = minOf(trough, a)
            if (withCount >= WITH_FIXES || a >= trough + RESUME_M) {
                wrongWay = false
                againstCount = 0
                peak = a
            }
        } else {
            peak = top
            val turned = againstCount >= AGAINST_FIXES && a <= againstFrom - AGAINST_BACK_M
            if (turned || a <= top - BACKTRACK_M) {
                wrongWay = true
                trough = a
                withCount = 0
            }
        }
    }

    private fun accept(m: TrackMatch, onRoute: Boolean) {
        if (startAlong == null && m.along >= endZone) {
            // Nog niet gereden en bij het einde: (nog) niet op de route, eerst naar het begin.
            along = 0.0
            offset = m.offset
            this.onRoute = false
            return
        }
        along = m.along
        offset = m.offset
        this.onRoute = onRoute
        if (onRoute && startAlong == null) startAlong = m.along
    }

    /** Terug naar de route vanaf waar je eraf ging (of, nog niet op de route geweest, vanaf het dichtstbijzijnde punt). */
    private fun rejoinFrom(fix: Fix, from: Double): Rejoin? {
        val r = track.rejoin(fix.lat, fix.lon, from)
        if (startAlong != null || r == null || r.along < endZone) return r
        val (lat, lon) = track.pointAt(0.0)
        return Rejoin(0.0, lat, lon, KnooppuntNetwork.distance(fix.lat, fix.lon, lat, lon))
    }

    companion object {
        /** Verder dan dit van het traject geldt als 'van de route af'. */
        const val OFF_ROUTE_M = 50.0
        /** Naast de route ben je pas weer op de route binnen [OFF_ROUTE_M] min zoveel meter. */
        const val REJOIN_MARGIN_M = 20.0
        private const val BEHIND_M = 60.0
        private const val AHEAD_M = 500.0
        private const val JITTER_M = 20.0
        /** Zo dicht bij het einde begin je niet: eerst naar het begin (hooguit de helft van de route). */
        private const val END_ZONE_M = 100.0

        /** Koers van het toestel die zoveel graden of meer van het traject afwijkt gaat ertegenin. */
        private const val AGAINST_DEG = 120f
        /** Koers die hooguit zoveel graden afwijkt gaat mee. */
        private const val ALONG_DEG = 60f
        private const val AGAINST_FIXES = 3
        /** …en de plek op het traject moet dan minstens zoveel meter teruggelopen zijn (niet bij een haarspeldbocht). */
        private const val AGAINST_BACK_M = 10.0
        /** Zonder koers: zoveel meter terug op het traject vanaf het verste punt is verkeerd om. */
        private const val BACKTRACK_M = 40.0
        private const val WITH_FIXES = 2
        /** Zoveel meter weer vooruit en je gaat de goede kant op. */
        private const val RESUME_M = 15.0
    }
}

private val DUTCH = Locale.forLanguageTag("nl-NL")

/** "80 m", "450 m", "1,2 km", "23,4 km", "124 km". */
fun formatDistance(meters: Double): String {
    val rounded = (meters / 10.0).roundToInt() * 10
    return when {
        rounded < 1000 -> "$rounded m"
        meters < 100_000 -> String.format(DUTCH, "%.1f km", meters / 1000.0)
        else -> "${(meters / 1000.0).roundToInt()} km"
    }
}
