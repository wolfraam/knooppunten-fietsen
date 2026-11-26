package nl.fietsknooppunt.ui.edit

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Point
import android.graphics.RectF
import android.view.MotionEvent
import nl.fietsknooppunt.data.Knooppunt
import nl.fietsknooppunt.data.KnooppuntNetwork
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.Projection
import org.osmdroid.views.overlay.Overlay
import kotlin.math.abs

/**
 * Tekent het knooppuntennetwerk, de route en de invoegpositie op een osmdroid-kaart
 * en meldt tikken op een knooppunt via [onTap]. Verbindingen volgen de weg als het
 * pad bekend is ([KnooppuntNetwork.path]), anders lopen ze recht.
 */
class KnooppuntOverlay(
    private val network: KnooppuntNetwork,
    private val density: Float,
) : Overlay() {

    var route: List<Long> = emptyList()
    /** Routeknooppunten die alleen als automatisch tussenpunt voorkomen: lichter getekend. */
    var autoOnly: Set<Long> = emptySet()
    var suggestions: Set<Long> = emptySet()
    /** Knooppunten vóór en na de invoegpositie: de gestippelde oranje lijn. */
    var gap: Pair<Long, Long>? = null
    /** Het knooppunt vlak vóór de invoegpositie. */
    var anchor: Long? = null
    var onTap: (Knooppunt) -> Unit = {}
    /**
     * Tik op de routelijn (niet op een knooppunt): [position] is de invoegpositie tussen
     * `route[position - 1]` en `route[position]`, [at] de plek van de tik.
     */
    var onRouteTap: (position: Int, at: GeoPoint) -> Unit = { _, _ -> }

    private var drawn: List<Triple<Knooppunt, Float, Float>> = emptyList()
    private val tmp = Point()
    private val geo = GeoPoint(0.0, 0.0)
    private val path = Path()
    private var lastX = 0f
    private var lastY = 0f

    private fun dp(v: Float) = v * density

    private val netPaint = stroke(0xFF8FA595.toInt(), 1.5f).apply { pathEffect = DashPathEffect(floatArrayOf(dp(4f), dp(4f)), 0f) }
    private val casePaint = stroke(0xFFFFFFFF.toInt(), 8f)
    private val routePaint = stroke(GREEN, 4f)
    private val gapPaint = stroke(ORANGE, 4f).apply { pathEffect = DashPathEffect(floatArrayOf(dp(7f), dp(6f)), 0f) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val border = stroke(GREEN, 2f)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0x471E7348 }
    private val anchorRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0x59C2410C }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = dp(12.5f)
        isFakeBoldText = true
    }
    private val badgeText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = dp(10f)
        isFakeBoldText = true
        color = 0xFFFFFFFF.toInt()
    }
    private val rect = RectF()

    private fun stroke(c: Int, widthDp: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = c
        strokeWidth = dp(widthDp)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private fun Projection.px(k: Knooppunt, out: Point): Point = toPixels(GeoPoint(k.lat, k.lon), out)

    /**
     * Voegt de verbinding van [from] naar [to] toe aan [out]: over de weg als het pad
     * bekend is, anders recht. Met [moveFirst] begint een nieuw stuk bij [from], anders
     * loopt de lijn door vanaf het vorige punt.
     */
    private fun Projection.trace(from: Knooppunt, to: Knooppunt, out: Path, moveFirst: Boolean) {
        if (moveFirst) {
            px(from, tmp)
            lastX = tmp.x.toFloat(); lastY = tmp.y.toFloat()
            out.moveTo(lastX, lastY)
        }
        val pts = network.path(from.id, to.id)
        if (pts != null) {
            val minStep = dp(1.5f)
            // Eerste en laatste punt zijn de knooppunten zelf; die komen exact uit from/to.
            for (i in 1 until pts.size / 2 - 1) {
                geo.setCoords(pts[2 * i], pts[2 * i + 1])
                toPixels(geo, tmp)
                val x = tmp.x.toFloat(); val y = tmp.y.toFloat()
                if (abs(x - lastX) + abs(y - lastY) < minStep) continue
                out.lineTo(x, y)
                lastX = x; lastY = y
            }
        }
        px(to, tmp)
        lastX = tmp.x.toFloat(); lastY = tmp.y.toFloat()
        out.lineTo(lastX, lastY)
    }

    override fun draw(canvas: Canvas, mapView: MapView, shadow: Boolean) {
        if (shadow) return
        val projection = mapView.projection
        val showNetwork = mapView.zoomLevelDouble >= MIN_ZOOM_NETWORK

        val box = mapView.boundingBox
        val latPad = (box.latNorth - box.latSouth) * 0.1
        val lonPad = (box.lonEast - box.lonWest) * 0.1
        val visible = if (showNetwork) {
            network.inBox(box.latNorth + latPad, box.latSouth - latPad, box.lonEast + lonPad, box.lonWest - lonPad)
        } else emptyList()

        // Netwerk: dunne gestippelde lijnen tussen verbonden knooppunten.
        // Eén Path per verbinding: lange gestreepte paden zijn traag op de GPU.
        if (showNetwork) {
            val visibleIds = visible.mapTo(HashSet()) { it.id }
            for (k in visible) {
                for (n in network.neighboursOf(k.id)) {
                    if (n in visibleIds && n < k.id) continue // elke lijn één keer
                    val other = network[n] ?: continue
                    path.rewind()
                    projection.trace(k, other, path, moveFirst = true)
                    canvas.drawPath(path, netPaint)
                }
            }
        }

        // Route.
        val routeNodes = route.mapNotNull { network[it] }
        if (routeNodes.size > 1) {
            path.rewind()
            for (i in 1 until routeNodes.size) {
                projection.trace(routeNodes[i - 1], routeNodes[i], path, moveFirst = i == 1)
            }
            canvas.drawPath(path, casePaint)
            canvas.drawPath(path, routePaint)
        }
        gap?.let { (a, b) ->
            val ka = network[a]; val kb = network[b]
            if (ka != null && kb != null) {
                path.rewind()
                projection.trace(ka, kb, path, moveFirst = true)
                canvas.drawPath(path, casePaint)
                canvas.drawPath(path, gapPaint)
            }
        }

        // Knooppunten: zichtbare uit het netwerk plus altijd die van de route.
        val steps = HashMap<Long, MutableList<Int>>()
        route.forEachIndexed { i, id -> steps.getOrPut(id) { mutableListOf() }.add(i + 1) }
        val toDraw = LinkedHashMap<Long, Knooppunt>()
        visible.forEach { toDraw[it.id] = it }
        routeNodes.forEach { toDraw[it.id] = it }

        val r = dp(14f)
        val result = ArrayList<Triple<Knooppunt, Float, Float>>(toDraw.size)
        for (k in toDraw.values) {
            projection.px(k, tmp)
            val x = tmp.x.toFloat(); val y = tmp.y.toFloat()
            val inRoute = k.id in steps
            val auto = k.id in autoOnly
            when {
                k.id == anchor -> canvas.drawCircle(x, y, r + dp(5f), anchorRing)
                k.id in suggestions -> canvas.drawCircle(x, y, r + dp(5f), ring)
            }
            fill.color = when {
                auto -> AUTO_FILL
                inRoute -> GREEN
                else -> 0xFFFFFFFF.toInt()
            }
            canvas.drawCircle(x, y, r, fill)
            border.color = when {
                k.id == anchor -> ORANGE
                inRoute || k.id in suggestions -> GREEN
                else -> 0xFF6E8B78.toInt()
            }
            canvas.drawCircle(x, y, r, border)
            text.color = if (inRoute && !auto) 0xFFFFFFFF.toInt() else INK
            canvas.drawText(k.ref, x, y - (text.descent() + text.ascent()) / 2, text)

            steps[k.id]?.let { list ->
                val label = list.joinToString("·")
                val w = badgeText.measureText(label) + dp(8f)
                rect.set(x + r - dp(4f), y - r - dp(6f), x + r - dp(4f) + w, y - r + dp(10f))
                fill.color = INK
                canvas.drawRoundRect(rect, dp(8f), dp(8f), fill)
                canvas.drawText(label, rect.centerX(), rect.centerY() - (badgeText.descent() + badgeText.ascent()) / 2, badgeText)
            }
            result.add(Triple(k, x, y))
        }
        drawn = result
    }

    override fun onSingleTapConfirmed(e: MotionEvent, mapView: MapView): Boolean {
        val maxDist = dp(24f)
        val hit = drawn.minByOrNull { (_, x, y) -> (x - e.x) * (x - e.x) + (y - e.y) * (y - e.y) }
            ?.takeIf { (_, x, y) -> (x - e.x) * (x - e.x) + (y - e.y) * (y - e.y) <= maxDist * maxDist }
        if (hit != null) {
            onTap(hit.first)
            return true
        }
        // Geen knooppunt geraakt: misschien de routelijn, om daar de invoegpositie te zetten.
        if (route.size < 2) return false
        val projection = mapView.projection
        val segments = (1 until route.size).map { i ->
            val a = network[route[i - 1]]
            val b = network[route[i]]
            if (a == null || b == null) null else projection.screenLine(a, b)
        }
        val segment = RouteHitTest.nearestSegment(e.x, e.y, segments, dp(16f)) ?: return false
        val at = projection.fromPixels(e.x.toInt(), e.y.toInt())
        onRouteTap(segment + 1, GeoPoint(at.latitude, at.longitude))
        return true
    }

    /** De verbinding van [from] naar [to] in schermpixels, zoals [trace] hem tekent. */
    private fun Projection.screenLine(from: Knooppunt, to: Knooppunt): FloatArray {
        val pts = network.path(from.id, to.id)
        val inner = if (pts != null) (pts.size / 2 - 2).coerceAtLeast(0) else 0
        val out = FloatArray(2 * (inner + 2))
        px(from, tmp); out[0] = tmp.x.toFloat(); out[1] = tmp.y.toFloat()
        for (i in 1..inner) {
            geo.setCoords(pts!![2 * i], pts[2 * i + 1])
            toPixels(geo, tmp)
            out[2 * i] = tmp.x.toFloat(); out[2 * i + 1] = tmp.y.toFloat()
        }
        px(to, tmp); out[out.size - 2] = tmp.x.toFloat(); out[out.size - 1] = tmp.y.toFloat()
        return out
    }

    companion object {
        const val MIN_ZOOM_NETWORK = 12.0
        private const val GREEN = 0xFF1E7348.toInt()
        private const val ORANGE = 0xFFC2410C.toInt()
        private const val INK = 0xFF17211B.toInt()
        private const val AUTO_FILL = 0xFFC9E6D3.toInt()
        /** Vulkleur van automatische tussenpunten, voor de legenda. */
        val AUTO_FILL_COLOR = androidx.compose.ui.graphics.Color(AUTO_FILL)
    }
}
