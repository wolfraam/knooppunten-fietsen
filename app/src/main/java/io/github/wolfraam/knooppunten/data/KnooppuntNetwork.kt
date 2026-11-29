package io.github.wolfraam.knooppunten.data

import java.util.PriorityQueue
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** Eén fysiek fietsknooppunt. [id] is stabiel (afgeleid van OSM), [ref] is het nummer op het bordje. */
data class Knooppunt(
    val id: Long,
    val ref: String,
    val lat: Double,
    val lon: Double,
)

/**
 * Alle knooppunten met hun onderlinge verbindingen, plus een eenvoudig rasterindex
 * om snel de knooppunten binnen een kaartuitsnede te vinden.
 *
 * [paths] bevat per verbinding het pad over de weg als encoded polyline, gericht
 * van het eerste naar het tweede knooppunt van de sleutel.
 */
class KnooppuntNetwork(
    knooppunten: Collection<Knooppunt>,
    edges: Collection<Pair<Long, Long>>,
    private val paths: Map<Pair<Long, Long>, String> = emptyMap(),
) {
    val byId: Map<Long, Knooppunt> = knooppunten.associateBy { it.id }

    /** Per knooppunt de buren met de lengte van de verbinding in meters. */
    private val neighbours: Map<Long, Map<Long, Double>> = buildMap<Long, MutableMap<Long, Double>> {
        for ((a, b) in edges) {
            val ka = byId[a] ?: continue
            val kb = byId[b] ?: continue
            if (a == b) continue
            // Nooit korter dan hemelsbreed, zodat de A*-schatting in [shortestRoute] klopt.
            val straight = distance(ka.lat, ka.lon, kb.lat, kb.lon)
            val length = max(straight, paths[a to b]?.let { polylineLength(decodePolyline(it)) } ?: 0.0)
            for ((from, to) in listOf(a to b, b to a)) {
                val m = getOrPut(from) { HashMap() }
                m[to] = minOf(m[to] ?: Double.MAX_VALUE, length)
            }
        }
    }

    private val grid: Map<Long, List<Knooppunt>> = knooppunten.groupBy { cellKey(cell(it.lat), cell(it.lon)) }

    operator fun get(id: Long): Knooppunt? = byId[id]

    fun neighboursOf(id: Long): Set<Long> = neighbours[id]?.keys.orEmpty()

    /**
     * De kortste route over het netwerk van [from] naar [to] (A* over de lengte van de
     * verbindingen), inclusief beide uiteinden; null als er geen verbinding is.
     * Knooppunten in [avoid] worden overgeslagen.
     */
    fun shortestRoute(from: Long, to: Long, avoid: Set<Long> = emptySet()): List<Long>? {
        val target = byId[to] ?: return null
        if (from !in byId) return null
        if (from == to) return listOf(from)
        fun estimate(id: Long): Double = byId.getValue(id).let { distance(it.lat, it.lon, target.lat, target.lon) }

        val dist = HashMap<Long, Double>().apply { put(from, 0.0) }
        val previous = HashMap<Long, Long>()
        val done = HashSet<Long>()
        val queue = PriorityQueue<Pair<Double, Long>>(compareBy { it.first })
        queue.add(estimate(from) to from)
        while (queue.isNotEmpty()) {
            val node = queue.poll()!!.second
            if (!done.add(node)) continue
            if (node == to) break
            val d = dist.getValue(node)
            for ((next, length) in neighbours[node].orEmpty()) {
                if (next in done || (next in avoid && next != to)) continue
                val nd = d + length
                if (nd < (dist[next] ?: Double.MAX_VALUE)) {
                    dist[next] = nd
                    previous[next] = node
                    queue.add(nd + estimate(next) to next)
                }
            }
        }
        if (to !in done) return null
        val route = ArrayList<Long>()
        var node: Long? = to
        while (node != null) {
            route.add(node)
            node = previous[node]
        }
        return route.asReversed()
    }

    /**
     * Lengte in meters van een route langs [points]. Opeenvolgende knooppunten die direct
     * verbonden zijn tellen met de lengte over de weg, andere (losse stukken) hemelsbreed.
     */
    fun routeLength(points: List<Long>): Double {
        var total = 0.0
        for (i in 1 until points.size) {
            val a = points[i - 1]
            val b = points[i]
            total += neighbours[a]?.get(b) ?: run {
                val ka = byId[a] ?: return@run 0.0
                val kb = byId[b] ?: return@run 0.0
                distance(ka.lat, ka.lon, kb.lat, kb.lon)
            }
        }
        return total
    }

    private val decoded = HashMap<Pair<Long, Long>, DoubleArray>()

    /**
     * Het pad over de weg van [from] naar [to] als `[lat0, lon0, lat1, lon1, …]`,
     * of null als het pad onbekend is (dan is een rechte lijn de beste benadering).
     */
    fun path(from: Long, to: Long): DoubleArray? {
        val forward = from to to
        val backward = to to from
        val key = if (forward in paths) forward else if (backward in paths) backward else return null
        val points = synchronized(decoded) { decoded.getOrPut(key) { decodePolyline(paths.getValue(key)) } }
        return if (key == forward) points else reversed(points)
    }

    /** Knooppunten binnen de gegeven grenzen (graden). */
    fun inBox(north: Double, south: Double, east: Double, west: Double): List<Knooppunt> {
        val result = ArrayList<Knooppunt>()
        for (r in cell(south)..cell(north)) {
            for (c in cell(west)..cell(east)) {
                grid[cellKey(r, c)]?.forEach { k ->
                    if (k.lat in south..north && k.lon in west..east) result.add(k)
                }
            }
        }
        return result
    }

    companion object {
        private const val CELLS_PER_DEGREE = 20.0

        private fun cell(deg: Double): Int = floor(deg * CELLS_PER_DEGREE).toInt()
        private fun cellKey(row: Int, col: Int): Long = (row.toLong() shl 32) or (col.toLong() and 0xffffffffL)

        private const val EARTH_RADIUS_M = 6_371_000.0

        /** Afstand hemelsbreed in meters (haversine). */
        fun distance(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val h = sin(dLat / 2).let { it * it } +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).let { it * it }
            return 2 * EARTH_RADIUS_M * asin(sqrt(h.coerceIn(0.0, 1.0)))
        }

        private fun polylineLength(latLon: DoubleArray): Double {
            var total = 0.0
            for (i in 1 until latLon.size / 2) {
                total += distance(latLon[2 * i - 2], latLon[2 * i - 1], latLon[2 * i], latLon[2 * i + 1])
            }
            return total
        }

        private fun reversed(latLon: DoubleArray): DoubleArray {
            val out = DoubleArray(latLon.size)
            val n = latLon.size / 2
            for (i in 0 until n) {
                out[2 * i] = latLon[2 * (n - 1 - i)]
                out[2 * i + 1] = latLon[2 * (n - 1 - i) + 1]
            }
            return out
        }

        /** Decodeert een Google encoded polyline (precisie 1e-5) naar `[lat, lon, …]`. */
        fun decodePolyline(s: String): DoubleArray {
            val out = ArrayList<Double>(s.length / 2)
            var i = 0
            var lat = 0
            var lon = 0
            while (i < s.length) {
                for (axis in 0..1) {
                    var result = 0
                    var shift = 0
                    var b: Int
                    do {
                        b = s[i++].code - 63
                        result = result or ((b and 0x1f) shl shift)
                        shift += 5
                    } while (b >= 0x20 && i < s.length)
                    val delta = if (result and 1 != 0) (result shr 1).inv() else result shr 1
                    if (axis == 0) lat += delta else lon += delta
                }
                out.add(lat / 1e5)
                out.add(lon / 1e5)
            }
            return out.toDoubleArray()
        }

        /**
         * Leest het formaat van `assets/knooppunten.csv`:
         * `N,id,nummer,lat,lon` en `E,idA,idB[,polyline]`; regels met `#` zijn commentaar.
         */
        fun parse(lines: Sequence<String>): KnooppuntNetwork {
            val nodes = ArrayList<Knooppunt>()
            val edges = ArrayList<Pair<Long, Long>>()
            val paths = HashMap<Pair<Long, Long>, String>()
            for (line in lines) {
                if (line.isBlank() || line.startsWith("#")) continue
                val parts = line.split(',')
                when (parts[0]) {
                    "N" -> if (parts.size >= 5) nodes.add(
                        Knooppunt(parts[1].toLong(), parts[2], parts[3].toDouble(), parts[4].toDouble())
                    )
                    "E" -> if (parts.size >= 3) {
                        val a = parts[1].toLong(); val b = parts[2].toLong()
                        edges.add(a to b)
                        parts.getOrNull(3)?.takeIf { it.isNotEmpty() }?.let { paths[a to b] = it }
                    }
                }
            }
            return KnooppuntNetwork(nodes, edges, paths)
        }
    }
}
