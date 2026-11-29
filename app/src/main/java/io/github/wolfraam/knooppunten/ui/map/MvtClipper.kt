package io.github.wolfraam.knooppunten.ui.map

import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/**
 * Knipt de geometrie in een Mapbox-vectortegel bij tot net buiten de tegel.
 *
 * PDOK levert in de BRT-tegels geometrie die (soms vele tegels) buiten de tegel doorloopt, zoals
 * de A27 of grote wegvlakken. MapLibre Native schaalt tegelcoördinaten naar 8192 en bewaart ze als
 * 16-bits gehele getallen; waarden buiten ±32767 lopen over. Zo'n punt springt naar de andere kant
 * en er verschijnt een lange rechte "spooklijn" over de kaart (bijv. ten zuiden van Hilversum).
 * Door alles bij te knippen tot [buffer] buiten de tegel blijft elke coördinaat ruim binnen bereik.
 */
object MvtClipper {

    /** Geeft de tegel terug met bijgeknipte geometrie; ongewijzigde features blijven byte voor byte gelijk. */
    fun clip(tile: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(tile.size)
        val r = Reader(tile, 0, tile.size)
        while (r.hasMore()) {
            val start = r.pos
            val tag = r.varint().toInt()
            if (tag ushr 3 == 3 && tag and 7 == 2) {
                val (s, e) = r.lengthDelimited()
                writeBytesField(out, 3, clipLayer(tile, s, e))
            } else {
                r.skip(tag and 7)
                out.write(tile, start, r.pos - start)
            }
        }
        return out.toByteArray()
    }

    private fun clipLayer(buf: ByteArray, from: Int, to: Int): ByteArray {
        // Eerst de extent zoeken: die mag na de features staan.
        var extent = 4096
        Reader(buf, from, to).let { r ->
            while (r.hasMore()) {
                val tag = r.varint().toInt()
                if (tag ushr 3 == 5 && tag and 7 == 0) extent = r.varint().toInt() else r.skip(tag and 7)
            }
        }
        val min = -extent / 8
        val max = extent + extent / 8
        val out = ByteArrayOutputStream(to - from)
        val r = Reader(buf, from, to)
        while (r.hasMore()) {
            val start = r.pos
            val tag = r.varint().toInt()
            if (tag ushr 3 == 2 && tag and 7 == 2) {
                val (s, e) = r.lengthDelimited()
                val feature = clipFeature(buf, s, e, min, max)
                if (feature == null) {
                    out.write(buf, start, r.pos - start)
                } else if (feature.isNotEmpty()) {
                    writeBytesField(out, 2, feature)
                } // leeg: feature valt helemaal buiten de tegel en vervalt
            } else {
                r.skip(tag and 7)
                out.write(buf, start, r.pos - start)
            }
        }
        return out.toByteArray()
    }

    /** null = niets te knippen; leeg = feature vervalt; anders de nieuwe featurebytes. */
    private fun clipFeature(buf: ByteArray, from: Int, to: Int, min: Int, max: Int): ByteArray? {
        var type = 0
        var geometry: IntArray? = null
        Reader(buf, from, to).let { r ->
            while (r.hasMore()) {
                val tag = r.varint().toInt()
                when {
                    tag ushr 3 == 3 && tag and 7 == 0 -> type = r.varint().toInt()
                    tag ushr 3 == 4 && tag and 7 == 2 -> {
                        val (s, e) = r.lengthDelimited()
                        geometry = Reader(buf, s, e).packed()
                    }
                    else -> r.skip(tag and 7)
                }
            }
        }
        val parts = decodeGeometry(geometry ?: return null)
        if (parts.all { part -> part.all { it.x in min..max && it.y in min..max } }) return null

        val clipped = when (type) {
            1 -> listOf(parts.flatten().filter { it.x in min..max && it.y in min..max }).filter { it.isNotEmpty() }
            2 -> parts.flatMap { clipLine(it, min, max) }
            3 -> clipPolygon(parts, min, max)
            else -> return null
        }
        if (clipped.isEmpty()) return ByteArray(0)

        val out = ByteArrayOutputStream(to - from)
        val r = Reader(buf, from, to)
        while (r.hasMore()) {
            val start = r.pos
            val tag = r.varint().toInt()
            r.skip(tag and 7)
            if (tag ushr 3 == 4) {
                val packed = ByteArrayOutputStream()
                encodeGeometry(type, clipped).forEach { writeVarint(packed, it.toLong() and 0xffffffffL) }
                writeBytesField(out, 4, packed.toByteArray())
            } else {
                out.write(buf, start, r.pos - start)
            }
        }
        return out.toByteArray()
    }

    data class Pt(val x: Int, val y: Int)

    internal fun decodeGeometry(g: IntArray): List<List<Pt>> {
        val parts = mutableListOf<MutableList<Pt>>()
        var x = 0
        var y = 0
        var i = 0
        while (i < g.size) {
            val cmd = g[i++]
            val id = cmd and 7
            val count = cmd ushr 3
            if (id == 7) continue
            repeat(count) {
                if (i + 1 >= g.size) return parts
                x += zigzag(g[i]); y += zigzag(g[i + 1]); i += 2
                if (id == 1 || parts.isEmpty()) parts.add(mutableListOf())
                parts.last().add(Pt(x, y))
            }
        }
        return parts
    }

    internal fun encodeGeometry(type: Int, parts: List<List<Pt>>): IntArray {
        val g = ArrayList<Int>()
        var cx = 0
        var cy = 0
        fun add(p: Pt) { g.add(unzigzag(p.x - cx)); g.add(unzigzag(p.y - cy)); cx = p.x; cy = p.y }
        if (type == 1) {
            val pts = parts.flatten()
            g.add(1 or (pts.size shl 3)); pts.forEach(::add)
            return g.toIntArray()
        }
        for (part in parts) {
            g.add(1 or (1 shl 3)); add(part[0])
            if (part.size > 1) { g.add(2 or ((part.size - 1) shl 3)); part.drop(1).forEach(::add) }
            if (type == 3) g.add(7 or (1 shl 3))
        }
        return g.toIntArray()
    }

    /** Liang–Barsky per segment; een lijn die de rand verlaat en terugkomt wordt in delen gesplitst. */
    internal fun clipLine(line: List<Pt>, min: Int, max: Int): List<List<Pt>> {
        val result = mutableListOf<List<Pt>>()
        var cur = mutableListOf<Pt>()
        for (k in 0 until line.size - 1) {
            val a = line[k]
            val b = line[k + 1]
            val dx = (b.x - a.x).toDouble()
            val dy = (b.y - a.y).toDouble()
            var t0 = 0.0
            var t1 = 1.0
            var inside = true
            for ((p, q) in listOf(-dx to (a.x - min).toDouble(), dx to (max - a.x).toDouble(),
                    -dy to (a.y - min).toDouble(), dy to (max - a.y).toDouble())) {
                if (p == 0.0) { if (q < 0) { inside = false; break } } else {
                    val t = q / p
                    if (p < 0) { if (t > t1) { inside = false; break }; if (t > t0) t0 = t }
                    else { if (t < t0) { inside = false; break }; if (t < t1) t1 = t }
                }
            }
            if (!inside) {
                if (cur.size > 1) result.add(cur)
                cur = mutableListOf()
                continue
            }
            val p0 = if (t0 == 0.0) a else Pt((a.x + t0 * dx).roundToInt(), (a.y + t0 * dy).roundToInt())
            val p1 = if (t1 == 1.0) b else Pt((a.x + t1 * dx).roundToInt(), (a.y + t1 * dy).roundToInt())
            if (cur.isEmpty() || cur.last() != p0) {
                if (cur.size > 1) result.add(cur)
                cur = mutableListOf(p0)
            }
            if (cur.last() != p1) cur.add(p1)
            if (t1 < 1.0) { if (cur.size > 1) result.add(cur); cur = mutableListOf() }
        }
        if (cur.size > 1) result.add(cur)
        return result
    }

    /**
     * Sutherland–Hodgman per ring tegen een rechthoek; de draairichting blijft behouden. Valt een
     * buitenring weg, dan vallen de gaten erna ook weg.
     */
    internal fun clipPolygon(rings: List<List<Pt>>, min: Int, max: Int): List<List<Pt>> {
        val result = mutableListOf<List<Pt>>()
        var keepHoles = false
        for (ring in rings) {
            val area = area(ring)
            if (area == 0L) continue
            val exterior = area > 0
            if (!exterior && !keepHoles) continue
            var pts = ring
            pts = edge(pts, { it.x >= min }) { a, b -> crossX(a, b, min) }
            pts = edge(pts, { it.x <= max }) { a, b -> crossX(a, b, max) }
            pts = edge(pts, { it.y >= min }) { a, b -> crossY(a, b, min) }
            pts = edge(pts, { it.y <= max }) { a, b -> crossY(a, b, max) }
            val clean = pts.filterIndexed { i, p -> i == 0 || p != pts[i - 1] }.let {
                if (it.size > 1 && it.first() == it.last()) it.dropLast(1) else it
            }
            val ok = clean.size >= 3 && area(clean) != 0L
            if (exterior) keepHoles = ok
            if (ok) result.add(clean)
        }
        return result
    }

    private inline fun edge(pts: List<Pt>, inside: (Pt) -> Boolean, cross: (Pt, Pt) -> Pt): List<Pt> {
        if (pts.isEmpty()) return pts
        val out = ArrayList<Pt>(pts.size + 4)
        var prev = pts.last()
        for (cur in pts) {
            val ci = inside(cur)
            val pi = inside(prev)
            if (ci) { if (!pi) out.add(cross(prev, cur)); out.add(cur) } else if (pi) out.add(cross(prev, cur))
            prev = cur
        }
        return out
    }

    private fun crossX(a: Pt, b: Pt, x: Int) =
        Pt(x, (a.y + (b.y - a.y).toDouble() * (x - a.x) / (b.x - a.x)).roundToInt())

    private fun crossY(a: Pt, b: Pt, y: Int) =
        Pt((a.x + (b.x - a.x).toDouble() * (y - a.y) / (b.y - a.y)).roundToInt(), y)

    private fun area(ring: List<Pt>): Long {
        var s = 0L
        for (i in ring.indices) {
            val a = ring[i]
            val b = ring[(i + 1) % ring.size]
            s += a.x.toLong() * b.y - b.x.toLong() * a.y
        }
        return s
    }

    private fun zigzag(n: Int) = (n ushr 1) xor -(n and 1)
    private fun unzigzag(n: Int) = (n shl 1) xor (n shr 31)

    private fun writeVarint(out: ByteArrayOutputStream, value: Long) {
        var v = value
        while (v and 0x7fL.inv() != 0L) { out.write(((v and 0x7f) or 0x80).toInt()); v = v ushr 7 }
        out.write(v.toInt())
    }

    private fun writeBytesField(out: ByteArrayOutputStream, field: Int, bytes: ByteArray) {
        writeVarint(out, ((field shl 3) or 2).toLong())
        writeVarint(out, bytes.size.toLong())
        out.write(bytes)
    }

    private class Reader(val buf: ByteArray, var pos: Int, val end: Int) {
        fun hasMore() = pos < end

        fun varint(): Long {
            var result = 0L
            var shift = 0
            while (true) {
                val b = buf[pos++].toInt()
                result = result or ((b and 0x7f).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
            }
        }

        fun lengthDelimited(): Pair<Int, Int> {
            val len = varint().toInt()
            val s = pos
            pos += len
            return s to pos
        }

        fun skip(wireType: Int) {
            when (wireType) {
                0 -> varint()
                1 -> pos += 8
                2 -> lengthDelimited()
                5 -> pos += 4
                else -> error("Onbekend wiretype $wireType")
            }
        }

        fun packed(): IntArray {
            val out = ArrayList<Int>()
            while (hasMore()) out.add(varint().toInt())
            return out.toIntArray()
        }
    }
}
