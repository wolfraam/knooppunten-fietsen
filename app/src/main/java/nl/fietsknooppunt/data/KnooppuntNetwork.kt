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
 */
class KnooppuntNetwork(
    knooppunten: Collection<Knooppunt>,
    edges: Collection<Pair<Long, Long>>,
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

        /**
         * Leest het formaat van `assets/knooppunten.csv`:
         * `N,id,nummer,lat,lon` en `E,idA,idB`; regels met `#` zijn commentaar.
         */
        fun parse(lines: Sequence<String>): KnooppuntNetwork {
            val nodes = ArrayList<Knooppunt>()
            val edges = ArrayList<Pair<Long, Long>>()
            for (line in lines) {
                if (line.isBlank() || line.startsWith("#")) continue
                val parts = line.split(',')
                when (parts[0]) {
                    "N" -> if (parts.size >= 5) nodes.add(
                        Knooppunt(parts[1].toLong(), parts[2], parts[3].toDouble(), parts[4].toDouble())
                    )
                    "E" -> if (parts.size >= 3) edges.add(parts[1].toLong() to parts[2].toLong())
                }
            }
            return KnooppuntNetwork(nodes, edges)
        }
    }
}
