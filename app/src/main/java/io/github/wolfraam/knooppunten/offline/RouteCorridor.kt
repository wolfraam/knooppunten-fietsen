package io.github.wolfraam.knooppunten.offline

import io.github.wolfraam.knooppunten.data.KnooppuntNetwork
import io.github.wolfraam.knooppunten.navigation.RouteTrack
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sinh
import kotlin.math.tan

/**
 * De strook rond een route als verzameling kaarttegels op zoomniveau [zoom] (Web Mercator, zoals
 * PDOK en MapLibre ze nummeren): elke tegel die binnen [buffer] meter van de route ligt.
 *
 * MapLibre downloadt voor een offline gebied alle tegels die een vorm raken. [rectangles] geeft die
 * vorm als niet-overlappende rechthoeken die precies (iets ingekrompen) op deze tegels vallen, zodat
 * MapLibre op [zoom] dezelfde tegels ophaalt als hier geteld en op lagere zoomniveaus de ouders ervan.
 */
class RouteCorridor private constructor(val zoom: Int, private val cells: Set<Long>) {

    val isEmpty: Boolean get() = cells.isEmpty()

    /** Aantal tegels op zoomniveau [z] (≤ [zoom]) dat de strook raakt. */
    fun tileCount(z: Int): Int {
        require(z in 0..zoom)
        val shift = zoom - z
        if (shift == 0) return cells.size
        return cells.mapTo(HashSet()) { key(x(it) shr shift, y(it) shr shift) }.size
    }

    /** Aantal tegels voor de zoomniveaus [zooms] samen. */
    fun tileCount(zooms: IntRange): Int = zooms.sumOf { tileCount(it) }

    /** Geschatte grootte in bytes (uitgepakt) van de tegels voor [zooms]; zie [TILE_BYTES]. */
    fun estimatedBytes(zooms: IntRange): Long =
        zooms.sumOf { z -> tileCount(z).toLong() * (TILE_BYTES[z] ?: TILE_BYTES.getValue(TILE_BYTES.keys.max())) }

    /**
     * De strook als rechthoeken `[west, zuid, oost, noord]` in graden. Ze overlappen niet (dan maakt
     * het niet uit hoe MapLibre overlap telt) en zijn een fractie ingekrompen, zodat een rand die
     * precies op een tegelgrens ligt niet ook de buurtegel meeneemt.
     */
    fun rectangles(): List<DoubleArray> {
        // Per rij aaneengesloten stukken; daarna stukken met dezelfde breedte in opeenvolgende rijen samenvoegen.
        val rows = cells.groupBy({ y(it) }, { x(it) }).toSortedMap()
        val open = HashMap<Long, IntArray>() // (x0, x1) → [x0, x1, y0, y1]
        val done = ArrayList<IntArray>()
        for ((y, xs) in rows) {
            val sorted = xs.sorted()
            val runs = ArrayList<Long>()
            var start = sorted[0]
            var prev = sorted[0]
            for (i in 1..sorted.size) {
                val x = sorted.getOrNull(i)
                if (x != null && x == prev + 1) { prev = x; continue }
                runs += key(start, prev)
                if (x != null) { start = x; prev = x }
            }
            val next = HashMap<Long, IntArray>()
            for (run in runs) {
                val above = open[run]
                next[run] = if (above != null && above[3] == y - 1) {
                    open.remove(run)
                    above.also { it[3] = y }
                } else {
                    intArrayOf(x(run), y(run), y, y)
                }
            }
            done += open.values
            open.clear()
            open.putAll(next)
        }
        done += open.values
        val inset = 0.01
        return done.map { (x0, x1, y0, y1) ->
            doubleArrayOf(
                tileLon(x0 + inset, zoom),
                tileLat(y1 + 1 - inset, zoom),
                tileLon(x1 + 1 - inset, zoom),
                tileLat(y0 + inset, zoom),
            )
        }
    }

    companion object {
        /** Zoomniveau van de fijnste tegels die we ophalen. */
        const val DEFAULT_ZOOM = 16

        /**
         * Gemiddelde grootte (bytes, uitgepakt) van een PDOK-tegel per zoomniveau, gemeten op
         * 2026-11-27 langs een route bij Utrecht–Amersfoort (stad) en een in Drenthe (platteland).
         */
        val TILE_BYTES: Map<Int, Long> = mapOf(
            8 to 160_000L, 9 to 150_000L, 10 to 130_000L, 11 to 70_000L, 12 to 75_000L,
            13 to 40_000L, 14 to 24_000L, 15 to 19_000L, 16 to 9_000L, 17 to 5_000L,
        )

        /** Strook van [buffer] meter rond [track]. */
        fun of(track: RouteTrack, buffer: Double, zoom: Int = DEFAULT_ZOOM): RouteCorridor {
            val lats = DoubleArray(track.vertexCount) { track.lat(it) }
            val lons = DoubleArray(track.vertexCount) { track.lon(it) }
            return of(lats, lons, buffer, zoom)
        }

        /** Strook van [buffer] meter rond de lijn door ([lats], [lons]). */
        fun of(lats: DoubleArray, lons: DoubleArray, buffer: Double, zoom: Int = DEFAULT_ZOOM): RouteCorridor {
            require(lats.size == lons.size)
            val cells = HashSet<Long>()
            val n = 1 shl zoom
            fun cover(lat: Double, lon: Double) {
                // Straal in tegelbreedtes op deze breedtegraad.
                val r = buffer / (EARTH_CIRCUMFERENCE * cos(Math.toRadians(lat)) / n)
                val px = worldX(lon, zoom)
                val py = worldY(lat, zoom)
                for (cx in floor(px - r).toInt()..floor(px + r).toInt()) {
                    for (cy in floor(py - r).toInt()..floor(py + r).toInt()) {
                        if (cx !in 0 until n || cy !in 0 until n) continue
                        // Afstand van het punt tot de tegel (0 als het punt erin ligt).
                        val dx = max(0.0, max(cx - px, px - (cx + 1)))
                        val dy = max(0.0, max(cy - py, py - (cy + 1)))
                        if (dx * dx + dy * dy <= r * r) cells += key(cx, cy)
                    }
                }
            }
            for (i in lats.indices) {
                if (i == 0) { cover(lats[0], lons[0]); continue }
                // Tussenpunten om de paar honderd meter: kleiner dan een tegel, dus geen gaten.
                val d = KnooppuntNetwork.distance(lats[i - 1], lons[i - 1], lats[i], lons[i])
                val steps = max(1, ceil(d / SAMPLE_M).toInt())
                for (s in 1..steps) {
                    val f = s.toDouble() / steps
                    cover(lats[i - 1] + (lats[i] - lats[i - 1]) * f, lons[i - 1] + (lons[i] - lons[i - 1]) * f)
                }
            }
            return RouteCorridor(zoom, cells)
        }

        private const val SAMPLE_M = 100.0
        private const val EARTH_CIRCUMFERENCE = 40_075_016.686

        private fun key(x: Int, y: Int): Long = (x.toLong() shl 32) or (y.toLong() and 0xffffffffL)
        private fun x(key: Long): Int = (key shr 32).toInt()
        private fun y(key: Long): Int = key.toInt()

        fun worldX(lon: Double, z: Int): Double = (lon + 180.0) / 360.0 * (1 shl z)
        fun worldY(lat: Double, z: Int): Double {
            val r = Math.toRadians(lat)
            return (1.0 - ln(tan(r) + 1.0 / cos(r)) / PI) / 2.0 * (1 shl z)
        }
        fun tileLon(x: Double, z: Int): Double = x / (1 shl z) * 360.0 - 180.0
        fun tileLat(y: Double, z: Int): Double = Math.toDegrees(atan(sinh(PI * (1.0 - 2.0 * y / (1 shl z)))))
    }
}
