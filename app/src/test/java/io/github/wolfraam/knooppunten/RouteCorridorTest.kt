package io.github.wolfraam.knooppunten

import io.github.wolfraam.knooppunten.offline.RouteCorridor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.floor

class RouteCorridorTest {
    // Rechte lijn van ~10 km naar het oosten bij Utrecht, en een L-vorm.
    private val lats = doubleArrayOf(52.09, 52.09)
    private val lons = doubleArrayOf(5.10, 5.10 + 10_000 / (111_195.0 * Math.cos(Math.toRadians(52.09))))

    @Test
    fun coversLineWithBuffer() {
        val c = RouteCorridor.of(lats, lons, buffer = 1000.0)
        // Tegels op z16 zijn hier ~376 m breed: 10 km + 2 × 1 km ≈ 32 kolommen, 2 km hoog ≈ 6 rijen.
        val n = c.tileCount(16)
        assertTrue("tegels: $n", n in 32 * 5..34 * 7)
        // Elke ouder telt één keer.
        assertTrue(c.tileCount(15) < n)
        assertTrue(c.tileCount(10) in 1..2)
        assertEquals((10..16).sumOf { c.tileCount(it) }, c.tileCount(10..16))
    }

    @Test
    fun rectanglesCoverExactlyTheTiles() {
        val lLats = doubleArrayOf(52.0, 52.0, 52.08)
        val lLons = doubleArrayOf(5.0, 5.1, 5.1)
        val c = RouteCorridor.of(lLats, lLons, buffer = 800.0)
        val z = c.zoom
        val fromRects = HashSet<Pair<Int, Int>>()
        val rects = c.rectangles()
        for ((w, s, e, n) in rects) {
            assertTrue(w < e && s < n)
            // Ingekrompen rechthoeken: hoeken vallen binnen de tegel, nooit op een grens.
            val x0 = floor(RouteCorridor.worldX(w, z)).toInt()
            val x1 = floor(RouteCorridor.worldX(e, z)).toInt()
            val y0 = floor(RouteCorridor.worldY(n, z)).toInt()
            val y1 = floor(RouteCorridor.worldY(s, z)).toInt()
            for (x in x0..x1) for (y in y0..y1) assertTrue("overlap op $x,$y", fromRects.add(x to y))
        }
        assertEquals(c.tileCount(z), fromRects.size)
        // Rijen met dezelfde breedte worden samengevoegd: veel minder rechthoeken dan rijen × stukken.
        assertTrue("rechthoeken: ${rects.size}", rects.size < 40)
    }

    @Test
    fun estimateGrowsWithLength() {
        val short = RouteCorridor.of(lats, lons, 1000.0).estimatedBytes(10..16)
        val longLons = doubleArrayOf(lons[0], lons[0] + 3 * (lons[1] - lons[0]))
        val long = RouteCorridor.of(lats, longLons, 1000.0).estimatedBytes(10..16)
        assertTrue(short in 1_000_000L..10_000_000L)
        assertTrue(long > 2 * short)
    }
}
