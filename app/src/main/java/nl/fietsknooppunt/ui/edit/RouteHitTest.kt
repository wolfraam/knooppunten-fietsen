package nl.fietsknooppunt.ui.edit

import kotlin.math.sqrt

object RouteHitTest {
    /**
     * Zoekt het routestuk dat het dichtst bij ([x], [y]) ligt.
     *
     * @param segments per routestuk een lijn in schermpixels als `[x0, y0, x1, y1, ...]`;
     *   een null-stuk (onbekend knooppunt) wordt overgeslagen.
     * @param maxDist maximale afstand in pixels om nog als raak te tellen.
     * @return de index in [segments] van het dichtstbijzijnde stuk, of null als niets dichtbij genoeg is.
     */
    fun nearestSegment(x: Float, y: Float, segments: List<FloatArray?>, maxDist: Float): Int? {
        var best: Int? = null
        var bestDist = maxDist
        segments.forEachIndexed { i, line ->
            if (line == null || line.size < 4) return@forEachIndexed
            for (j in 0 until line.size / 2 - 1) {
                val d = distanceToSegment(x, y, line[2 * j], line[2 * j + 1], line[2 * j + 2], line[2 * j + 3])
                if (d <= bestDist) {
                    bestDist = d
                    best = i
                }
            }
        }
        return best
    }

    /** Afstand van punt (px, py) tot het lijnstuk (ax, ay)–(bx, by). */
    fun distanceToSegment(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0f, 1f)
        val cx = ax + t * dx - px
        val cy = ay + t * dy - py
        return sqrt(cx * cx + cy * cy)
    }
}
