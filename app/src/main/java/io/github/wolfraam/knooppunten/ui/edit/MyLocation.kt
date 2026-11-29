package io.github.wolfraam.knooppunten.ui.edit

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat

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

/**
 * Volgt de eigen locatie voor de stip op de bewerkkaart, zolang [start] aan staat (alleen met
 * toestemming). Meldingen komen op de hoofdthread binnen via [onUpdate].
 */
internal class LocationTracker(private val context: Context) {
    private val manager = context.getSystemService(LocationManager::class.java)
    private var listening = false
    private val firstFix = ArrayList<(Location) -> Unit>()

    var last: Location? = null
        private set
    var onUpdate: (Location) -> Unit = {}

    private val listener = LocationListenerCompat { location ->
        last = location
        onUpdate(location)
        val waiting = firstFix.toList()
        firstFix.clear()
        waiting.forEach { it(location) }
    }

    fun start() {
        if (listening || !hasLocationPermission(context)) return
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val all = manager.allProviders
        // De fused provider geeft op nieuwere toestellen veel sneller een eerste positie dan gps;
        // zonder die provider gps én netwerk, zodat er snel een grove positie is.
        val providers = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && LocationManager.FUSED_PROVIDER in all) {
            listOf(LocationManager.FUSED_PROVIDER)
        } else {
            listOfNotNull(if (fine) LocationManager.GPS_PROVIDER else null, LocationManager.NETWORK_PROVIDER).filter { it in all }
        }
        val request = LocationRequestCompat.Builder(UPDATE_INTERVAL_MS)
            .setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY)
            .build()
        try {
            for (provider in providers) {
                LocationManagerCompat.requestLocationUpdates(manager, provider, request, ContextCompat.getMainExecutor(context), listener)
            }
            listening = providers.isNotEmpty()
        } catch (_: SecurityException) {
            stop()
        }
    }

    fun stop() {
        if (listening) LocationManagerCompat.removeUpdates(manager, listener)
        listening = false
    }

    /** Voert [action] uit bij de eerstvolgende positie. */
    fun runOnFirstFix(action: (Location) -> Unit) {
        firstFix += action
    }

    private companion object {
        const val UPDATE_INTERVAL_MS = 2_000L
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
