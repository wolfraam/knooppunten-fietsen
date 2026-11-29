package io.github.wolfraam.knooppunten

import io.github.wolfraam.knooppunten.ui.map.MvtClipper
import io.github.wolfraam.knooppunten.ui.map.MvtClipper.Pt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MvtClipperTest {

    /** Minimale MVT-lezer: per laag de features als (id, type, onderdelen). */
    private data class Feature(val layer: String, val id: Long, val type: Int, val parts: List<List<Pt>>)

    private class R(val b: ByteArray, var p: Int, val end: Int) {
        fun more() = p < end
        fun v(): Long { var r = 0L; var s = 0; while (true) { val c = b[p++].toInt(); r = r or ((c and 0x7f).toLong() shl s); if (c and 0x80 == 0) return r; s += 7 } }
        fun ld(): R { val n = v().toInt(); val r = R(b, p, p + n); p += n; return r }
        fun skip(w: Int) { when (w) { 0 -> v(); 1 -> p += 8; 2 -> ld(); 5 -> p += 4 } }
    }

    private fun features(tile: ByteArray): List<Feature> {
        val out = mutableListOf<Feature>()
        val t = R(tile, 0, tile.size)
        while (t.more()) {
            val tag = t.v().toInt()
            if (tag ushr 3 != 3) { t.skip(tag and 7); continue }
            val l = t.ld()
            var name = ""
            val feats = mutableListOf<R>()
            while (l.more()) {
                val lt = l.v().toInt()
                when (lt ushr 3) {
                    1 -> l.ld().let { name = String(it.b, it.p, it.end - it.p) }
                    2 -> feats.add(l.ld())
                    else -> l.skip(lt and 7)
                }
            }
            for (f in feats) {
                var id = 0L; var type = 0; var geom = IntArray(0)
                while (f.more()) {
                    val ft = f.v().toInt()
                    when (ft ushr 3) {
                        1 -> id = f.v()
                        3 -> type = f.v().toInt()
                        4 -> f.ld().let { g -> val xs = ArrayList<Int>(); while (g.more()) xs.add(g.v().toInt()); geom = xs.toIntArray() }
                        else -> f.skip(ft and 7)
                    }
                }
                out.add(Feature(name, id, type, MvtClipper.decodeGeometry(geom)))
            }
        }
        return out
    }

    private fun realTile() = javaClass.classLoader!!.getResourceAsStream("pdok-14-8427-5397.mvt")!!.readBytes()

    @Test
    fun realPdokTileStaysWithinInt16AfterMapLibreScaling() {
        val before = features(realTile())
        // De tegel bevat echt overlopende geometrie (A27 tot ver buiten de tegel).
        assertTrue(before.any { f -> f.parts.flatten().any { maxOf(kotlin.math.abs(it.x), kotlin.math.abs(it.y)) * 2 > 32767 } })

        val after = features(MvtClipper.clip(realTile()))
        for (f in after) for (p in f.parts.flatten()) {
            assertTrue("${f.layer} $p", p.x in -512..4608 && p.y in -512..4608)
        }
        // Features die al binnen de grenzen lagen blijven precies gelijk.
        val inside = before.filter { f -> f.parts.flatten().all { it.x in -512..4608 && it.y in -512..4608 } }
        assertTrue(inside.isNotEmpty())
        assertTrue(after.containsAll(inside))
        assertTrue(after.size <= before.size)
    }

    @Test
    fun clipIsIdempotent() {
        val once = MvtClipper.clip(realTile())
        assertTrue(once.contentEquals(MvtClipper.clip(once)))
    }

    @Test
    fun lineLeavingAndReturningIsSplit() {
        val line = listOf(Pt(0, 0), Pt(10000, 0), Pt(10000, 100), Pt(100, 100))
        val parts = MvtClipper.clipLine(line, -512, 4608)
        assertEquals(listOf(listOf(Pt(0, 0), Pt(4608, 0)), listOf(Pt(4608, 100), Pt(100, 100))), parts)
    }

    @Test
    fun lineEntirelyOutsideDisappears() {
        assertTrue(MvtClipper.clipLine(listOf(Pt(5000, 0), Pt(90000, 50)), -512, 4608).isEmpty())
    }

    @Test
    fun hugePolygonBecomesClipRectangleWithSameWinding() {
        // Buitenring met positieve oppervlakte (MVT: met de klok mee in schermcoördinaten).
        val ring = listOf(Pt(-100000, -100000), Pt(100000, -100000), Pt(100000, 100000), Pt(-100000, 100000))
        val out = MvtClipper.clipPolygon(listOf(ring), -512, 4608)
        assertEquals(1, out.size)
        assertEquals(setOf(Pt(-512, -512), Pt(4608, -512), Pt(4608, 4608), Pt(-512, 4608)), out[0].toSet())
        val area = out[0].indices.sumOf { i -> val a = out[0][i]; val b = out[0][(i + 1) % out[0].size]; a.x.toLong() * b.y - b.x.toLong() * a.y }
        assertTrue(area > 0)
    }

    @Test
    fun holesOfDroppedExteriorAreDropped() {
        val exterior = listOf(Pt(9000, 9000), Pt(9900, 9000), Pt(9900, 9900), Pt(9000, 9900))
        val hole = listOf(Pt(9100, 9100), Pt(9100, 9200), Pt(9200, 9200), Pt(9200, 9100))
        assertTrue(MvtClipper.clipPolygon(listOf(exterior, hole), -512, 4608).isEmpty())
    }

    @Test
    fun geometryRoundTrips() {
        val parts = listOf(listOf(Pt(1, 2), Pt(-30, 40), Pt(5, 5)), listOf(Pt(100, 100), Pt(200, 200)))
        assertEquals(parts, MvtClipper.decodeGeometry(MvtClipper.encodeGeometry(2, parts)))
        val points = listOf(listOf(Pt(1, 2), Pt(3, 4)))
        assertEquals(listOf(listOf(Pt(1, 2)), listOf(Pt(3, 4))), MvtClipper.decodeGeometry(MvtClipper.encodeGeometry(1, points)))
    }
}
