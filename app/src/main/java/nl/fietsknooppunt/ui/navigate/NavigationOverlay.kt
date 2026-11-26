package nl.fietsknooppunt.ui.navigate

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Point
import android.view.MotionEvent
import nl.fietsknooppunt.navigation.Fix
import nl.fietsknooppunt.navigation.RouteTrack
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.Projection
import org.osmdroid.views.overlay.Overlay
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Tekent tijdens het navigeren het traject (gereden deel grijs, de rest groen), de knooppunten
 * van de route (het volgende oranje) en de eigen positie als pijl in de rijrichting.
 * Teksten blijven rechtop als de kaart meedraait.
 */
class NavigationOverlay(
    private val track: RouteTrack,
    private val density: Float,
) : Overlay() {

    /** Meters langs het traject; null zolang er geen positie is. */
    var along: Double? = null
    var position: Fix? = null
    /** Rijrichting in graden vanaf noord; null tekent een stip in plaats van een pijl. */
    var heading: Float? = null
    /** Index van het volgende knooppunt; null als alles gepasseerd is. */
    var next: Int? = null
    /** De gebruiker sleept de kaart (niet: knijpen om te zoomen). */
    var onDrag: () -> Unit = {}

    private fun dp(v: Float) = v * density

    private val tmp = Point()
    private val geo = GeoPoint(0.0, 0.0)
    private val donePath = Path()
    private val todoPath = Path()
    private val arrow = Path()
    private var lastX = 0f
    private var lastY = 0f

    private val casePaint = stroke(0xFFFFFFFF.toInt(), 10f)
    private val todoPaint = stroke(GREEN, 6f)
    private val donePaint = stroke(0xFF9AA59F.toInt(), 5f)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val border = stroke(0xFFFFFFFF.toInt(), 2f)
    private val arrowCase = stroke(0xFFFFFFFF.toInt(), 3f)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
        color = 0xFFFFFFFF.toInt()
    }

    private fun stroke(c: Int, widthDp: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = c
        strokeWidth = dp(widthDp)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private fun Projection.px(lat: Double, lon: Double): Point {
        geo.setCoords(lat, lon)
        return toPixels(geo, tmp)
    }

    /** Voegt een punt toe aan [path], behalve als het vrijwel op het vorige ligt (tenzij [force]). */
    private fun Projection.lineTo(path: Path, lat: Double, lon: Double, force: Boolean = false) {
        px(lat, lon)
        val x = tmp.x.toFloat(); val y = tmp.y.toFloat()
        if (!force && abs(x - lastX) + abs(y - lastY) < dp(1.5f)) return
        path.lineTo(x, y)
        lastX = x; lastY = y
    }

    private fun Projection.moveTo(path: Path, lat: Double, lon: Double) {
        px(lat, lon)
        lastX = tmp.x.toFloat(); lastY = tmp.y.toFloat()
        path.moveTo(lastX, lastY)
    }

    override fun draw(canvas: Canvas, mapView: MapView, shadow: Boolean) {
        if (shadow) return
        val pj = mapView.projection
        val orientation = mapView.mapOrientation

        // Traject, gesplitst op de huidige plek.
        val s = along ?: 0.0
        val split = track.vertexBefore(s)
        val (sLat, sLon) = track.pointAt(s)
        donePath.rewind()
        todoPath.rewind()
        if (along != null && s > 0.0) {
            pj.moveTo(donePath, track.lat(0), track.lon(0))
            for (i in 1..split) pj.lineTo(donePath, track.lat(i), track.lon(i))
            pj.lineTo(donePath, sLat, sLon, force = true)
        }
        pj.moveTo(todoPath, sLat, sLon)
        for (i in split + 1 until track.vertexCount) {
            pj.lineTo(todoPath, track.lat(i), track.lon(i), force = i == track.vertexCount - 1)
        }
        canvas.drawPath(donePath, casePaint)
        canvas.drawPath(donePath, donePaint)
        canvas.drawPath(todoPath, casePaint)
        canvas.drawPath(todoPath, todoPaint)

        // Knooppunten: eerst de gepasseerde, dan de komende van ver naar dichtbij, het volgende bovenop.
        val nodes = track.knooppunten
        val passedUntil = when {
            along == null -> 0
            else -> next ?: nodes.size
        }
        for (i in 0 until passedUntil) drawNode(canvas, pj, i, orientation, PASSED)
        for (i in nodes.indices.reversed()) {
            if (i < passedUntil || i == next) continue
            drawNode(canvas, pj, i, orientation, UPCOMING)
        }
        next?.let { drawNode(canvas, pj, it, orientation, NEXT) }

        position?.let { drawPosition(canvas, mapView, pj, it) }
    }

    private fun drawNode(canvas: Canvas, pj: Projection, i: Int, orientation: Float, style: Int) {
        val k = track.knooppunten[i]
        pj.px(k.lat, k.lon)
        val x = tmp.x.toFloat(); val y = tmp.y.toFloat()
        val r = dp(if (style == PASSED) 10f else 14f)
        if (style == NEXT) {
            fill.color = 0x55C2410C
            canvas.drawCircle(x, y, r + dp(7f), fill)
        }
        fill.color = when (style) {
            NEXT -> ORANGE
            PASSED -> 0xFF9AA59F.toInt()
            else -> GREEN
        }
        canvas.drawCircle(x, y, r, fill)
        canvas.drawCircle(x, y, r, border)
        text.textSize = dp(if (style == PASSED) 10f else 13f)
        // Het canvas is meegedraaid met de kaart; draai terug zodat het nummer rechtop staat.
        canvas.save()
        canvas.rotate(-orientation, x, y)
        canvas.drawText(k.ref, x, y - (text.descent() + text.ascent()) / 2, text)
        canvas.restore()
    }

    private fun drawPosition(canvas: Canvas, mapView: MapView, pj: Projection, fix: Fix) {
        pj.px(fix.lat, fix.lon)
        val x = tmp.x.toFloat(); val y = tmp.y.toFloat()
        if (fix.accuracy > 0) {
            val radius = pj.metersToPixels(fix.accuracy.toFloat(), fix.lat, mapView.zoomLevelDouble)
            if (radius > dp(12f)) {
                fill.color = 0x221A73E8
                canvas.drawCircle(x, y, radius, fill)
            }
        }
        val h = heading
        if (h == null) {
            fill.color = 0x40000000
            canvas.drawCircle(x, y, dp(11f), fill)
            fill.color = 0xFFFFFFFF.toInt()
            canvas.drawCircle(x, y, dp(10f), fill)
            fill.color = BLUE
            canvas.drawCircle(x, y, dp(7f), fill)
            return
        }
        arrow.rewind()
        arrow.moveTo(0f, -dp(15f))
        arrow.lineTo(dp(11f), dp(12f))
        arrow.lineTo(0f, dp(6f))
        arrow.lineTo(-dp(11f), dp(12f))
        arrow.close()
        arrow.offset(x, y)
        canvas.save()
        // Koers is t.o.v. het noorden; het canvas is al met de kaart meegedraaid.
        canvas.rotate(h, x, y)
        canvas.drawPath(arrow, arrowCase)
        fill.color = BLUE
        canvas.drawPath(arrow, fill)
        canvas.restore()
    }

    private var downX = 0f
    private var downY = 0f
    /** Dit gebaar had twee vingers (zoomen); dat telt niet als slepen. */
    private var pinch = false

    override fun onTouchEvent(event: MotionEvent, mapView: MapView): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y; pinch = false }
            MotionEvent.ACTION_POINTER_DOWN -> pinch = true
            MotionEvent.ACTION_MOVE -> if (!pinch && hypot(event.x - downX, event.y - downY) > dp(12f)) onDrag()
        }
        return false
    }

    private companion object {
        const val PASSED = 0
        const val UPCOMING = 1
        const val NEXT = 2
        const val GREEN = 0xFF1E7348.toInt()
        const val ORANGE = 0xFFC2410C.toInt()
        const val BLUE = 0xFF1A73E8.toInt()
    }
}
