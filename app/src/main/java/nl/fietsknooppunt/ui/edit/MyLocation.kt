package nl.fietsknooppunt.ui.edit

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay

/** Verzoek om de kaart naar de eigen locatie te brengen; [nonce] maakt herhaalde verzoeken uniek. */
data class LocateRequest(val nonce: Long = System.nanoTime()) {
    val requestedAt: Long = SystemClock.elapsedRealtime()
}

val LOCATION_PERMISSIONS = arrayOf(
    Manifest.permission.ACCESS_FINE_LOCATION,
    Manifest.permission.ACCESS_COARSE_LOCATION,
)

/** Ook alleen "bij benadering" (grove locatie) is genoeg om op de eigen plek in te zoomen. */
fun hasLocationPermission(context: Context): Boolean = LOCATION_PERMISSIONS.any {
    ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
}

/** Overlay met een blauwe stip op de eigen locatie; zet hem pas aan met toestemming. */
internal fun createMyLocationOverlay(context: Context, mapView: MapView, density: Float): MyLocationNewOverlay {
    val provider = GpsMyLocationProvider(context).apply {
        // De fused provider geeft op nieuwere toestellen veel sneller een eerste positie dan gps.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) addLocationSource(LocationManager.FUSED_PROVIDER)
    }
    return MyLocationNewOverlay(provider, mapView).apply {
        val dot = locationDot(density)
        setPersonIcon(dot)
        setDirectionIcon(dot)
        setPersonAnchor(0.5f, 0.5f)
        setDirectionAnchor(0.5f, 0.5f)
        setDrawAccuracyEnabled(true)
    }
}

/**
 * Laatst bekende positie van het toestel, zodat de kaart meteen kan verspringen terwijl de
 * eerste echte fix nog onderweg is. Te oude posities worden genegeerd.
 */
internal fun recentKnownLocation(manager: LocationManager, maxAgeMillis: Long = 5 * 60_000L): Location? {
    val now = SystemClock.elapsedRealtimeNanos()
    return manager.getProviders(true)
        .mapNotNull { provider ->
            // Met alleen grove toestemming gooit de gps-provider een SecurityException.
            try { manager.getLastKnownLocation(provider) } catch (_: SecurityException) { null }
        }
        .filter { (now - it.elapsedRealtimeNanos) / 1_000_000 <= maxAgeMillis }
        .maxByOrNull { it.elapsedRealtimeNanos }
}

private fun locationDot(density: Float): Bitmap {
    val size = (22 * density).toInt()
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val c = size / 2f
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = 0x40000000
    canvas.drawCircle(c, c, c, paint)
    paint.color = 0xFFFFFFFF.toInt()
    canvas.drawCircle(c, c, c - 1 * density, paint)
    paint.color = 0xFF1A73E8.toInt()
    canvas.drawCircle(c, c, c - 4 * density, paint)
    return bitmap
}
