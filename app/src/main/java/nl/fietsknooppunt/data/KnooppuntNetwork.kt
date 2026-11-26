package nl.fietsknooppunt.data

import kotlin.math.floor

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

    private val neighbours: Map<Long, Set<Long>> = buildMap<Long, MutableSet<Long>> {
        for ((a, b) in edges) {
            if (a !in byId || b !in byId || a == b) continue
            getOrPut(a) { mutableSetOf() }.add(b)
            getOrPut(b) { mutableSetOf() }.add(a)
        }
    }

    private val grid: Map<Long, List<Knooppunt>> = knooppunten.groupBy { cellKey(cell(it.lat), cell(it.lon)) }

    operator fun get(id: Long): Knooppunt? = byId[id]

    fun neighboursOf(id: Long): Set<Long> = neighbours[id].orEmpty()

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
