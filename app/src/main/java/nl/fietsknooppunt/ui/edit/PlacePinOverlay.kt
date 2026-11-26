package nl.fietsknooppunt.ui.edit

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Point
import android.view.MotionEvent
import nl.fietsknooppunt.data.Place
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay

/**
 * Speld op een gezochte plaats, met de naam ernaast. Alleen de kop van de speld is
 * aantikbaar ([onTap]), zodat een knooppunt vlak bij de punt gewoon te kiezen blijft.
 */
class PlacePinOverlay(private val density: Float) : Overlay() {

    var place: Place? = null
    var onTap: () -> Unit = {}

    private fun dp(v: Float) = v * density

    private val tmp = Point()
    private val path = Path()
    private var headX = Float.NaN
    private var headY = Float.NaN

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = PIN }
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFFFFFFFF.toInt()
        strokeWidth = dp(2f)
        strokeJoin = Paint.Join.ROUND
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0xFFFFFFFF.toInt() }
    private val labelHalo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(14f)
        isFakeBoldText = true
        style = Paint.Style.STROKE
        strokeWidth = dp(4f)
        strokeJoin = Paint.Join.ROUND
        color = 0xF2FFFFFF.toInt()
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(14f)
        isFakeBoldText = true
        color = 0xFF17211B.toInt()
    }

    override fun draw(canvas: Canvas, mapView: MapView, shadow: Boolean) {
        val p = place
        if (shadow || p == null) {
            headX = Float.NaN
            return
        }
        mapView.projection.toPixels(GeoPoint(p.lat, p.lon), tmp)
        val x = tmp.x.toFloat()
        val y = tmp.y.toFloat()
        val r = dp(HEAD_RADIUS_DP)
        val cy = y - dp(PIN_HEIGHT_DP) + r
        // Druppelvorm: cirkel met een punt naar beneden die precies op de plaats staat.
        // De zijkanten raken de cirkel onder hoek ±a vanaf recht omlaag (cos a = r / afstand tot de punt).
        val a = Math.toDegrees(kotlin.math.acos((r / (y - cy)).toDouble())).toFloat()
        path.reset()
        path.moveTo(x, y)
        path.arcTo(x - r, cy - r, x + r, cy + r, 90f + a, 360f - 2 * a, false)
        path.close()
        canvas.drawPath(path, fill)
        canvas.drawPath(path, outline)
        canvas.drawCircle(x, cy, r * 0.38f, dot)
        val tx = x + r + dp(6f)
        val ty = cy - (label.descent() + label.ascent()) / 2
        canvas.drawText(p.name, tx, ty, labelHalo)
        canvas.drawText(p.name, tx, ty, label)
        headX = x
        headY = cy
    }

    override fun onSingleTapConfirmed(e: MotionEvent, mapView: MapView): Boolean {
        if (place == null || headX.isNaN()) return false
        val reach = dp(HEAD_RADIUS_DP + 6f)
        val dx = e.x - headX
        val dy = e.y - headY
        if (dx * dx + dy * dy > reach * reach) return false
        onTap()
        return true
    }

    private companion object {
        const val PIN = 0xFFB3261E.toInt()
        const val HEAD_RADIUS_DP = 12f
        const val PIN_HEIGHT_DP = 36f
    }
}
