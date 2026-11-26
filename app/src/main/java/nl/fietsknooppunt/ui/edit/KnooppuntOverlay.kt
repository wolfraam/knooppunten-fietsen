package nl.fietsknooppunt.ui.edit

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Point
import android.graphics.RectF
import android.view.MotionEvent
import nl.fietsknooppunt.data.Knooppunt
import nl.fietsknooppunt.data.KnooppuntNetwork
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.Projection
import org.osmdroid.views.overlay.Overlay

/**
 * Tekent het knooppuntennetwerk, de route en de invoegpositie op een osmdroid-kaart
 * en meldt tikken op een knooppunt via [onTap].
 */
class KnooppuntOverlay(
    private val network: KnooppuntNetwork,
    private val density: Float,
) : Overlay() {

    var route: List<Long> = emptyList()
    var suggestions: Set<Long> = emptySet()
    /** Knooppunten vóór en na de invoegpositie: de gestippelde oranje lijn. */
    var gap: Pair<Long, Long>? = null
    /** Het knooppunt vlak vóór de invoegpositie. */
    var anchor: Long? = null
    var onTap: (Knooppunt) -> Unit = {}

    private var drawn: List<Triple<Knooppunt, Float, Float>> = emptyList()
    private val tmp = Point()
    private val tmp2 = Point()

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
        if (showNetwork) {
            val visibleIds = visible.mapTo(HashSet()) { it.id }
            for (k in visible) {
                for (n in network.neighboursOf(k.id)) {
                    if (n in visibleIds && n < k.id) continue // elke lijn één keer
                    val other = network[n] ?: continue
                    projection.px(k, tmp); projection.px(other, tmp2)
                    canvas.drawLine(tmp.x.toFloat(), tmp.y.toFloat(), tmp2.x.toFloat(), tmp2.y.toFloat(), netPaint)
                }
            }
        }

        // Route.
        val routeNodes = route.mapNotNull { network[it] }
        if (routeNodes.size > 1) {
            for (paint in listOf(casePaint, routePaint)) {
                for (i in 1 until routeNodes.size) {
                    projection.px(routeNodes[i - 1], tmp); projection.px(routeNodes[i], tmp2)
                    canvas.drawLine(tmp.x.toFloat(), tmp.y.toFloat(), tmp2.x.toFloat(), tmp2.y.toFloat(), paint)
                }
            }
        }
        gap?.let { (a, b) ->
            val ka = network[a]; val kb = network[b]
            if (ka != null && kb != null) {
                projection.px(ka, tmp); projection.px(kb, tmp2)
                canvas.drawLine(tmp.x.toFloat(), tmp.y.toFloat(), tmp2.x.toFloat(), tmp2.y.toFloat(), casePaint)
                canvas.drawLine(tmp.x.toFloat(), tmp.y.toFloat(), tmp2.x.toFloat(), tmp2.y.toFloat(), gapPaint)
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
            when {
                k.id == anchor -> canvas.drawCircle(x, y, r + dp(5f), anchorRing)
                k.id in suggestions -> canvas.drawCircle(x, y, r + dp(5f), ring)
            }
            fill.color = if (inRoute) GREEN else 0xFFFFFFFF.toInt()
            canvas.drawCircle(x, y, r, fill)
            border.color = when {
                k.id == anchor -> ORANGE
                inRoute || k.id in suggestions -> GREEN
                else -> 0xFF6E8B78.toInt()
            }
            canvas.drawCircle(x, y, r, border)
            text.color = if (inRoute) 0xFFFFFFFF.toInt() else INK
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
            ?: return false
        onTap(hit.first)
        return true
    }

    companion object {
        const val MIN_ZOOM_NETWORK = 12.0
        private const val GREEN = 0xFF1E7348.toInt()
        private const val ORANGE = 0xFFC2410C.toInt()
        private const val INK = 0xFF17211B.toInt()
    }
}
