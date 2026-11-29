package io.github.wolfraam.knooppunten.navigation

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import io.github.wolfraam.knooppunten.R
import io.github.wolfraam.knooppunten.app
import io.github.wolfraam.knooppunten.ui.edit.hasLocationPermission
import io.github.wolfraam.knooppunten.ui.edit.recentKnownLocation

/**
 * Voorgrondservice die tijdens het navigeren de locatie blijft volgen, ook met het scherm uit of
 * in een andere app. Toont een melding met het volgende knooppunt en een knop om te stoppen, en
 * spreekt de aanwijzingen uit als de navigatiemodus dat vraagt. Stopt vanzelf als de
 * [NavigationSession] stopt.
 */
class NavigationService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val session get() = app.navigation
    private lateinit var manager: LocationManager
    private var listening = false
    private var foreground = false
    private var speaker: Speaker? = null
    private val guide = VoiceGuide { SystemClock.elapsedRealtime() }
    private var lastNotification: Pair<String, String>? = null

    private val listener = object : LocationListenerCompat {
        override fun onLocationChanged(location: Location) {
            val bearing = if (location.hasBearing() && location.hasSpeed() && location.speed > MIN_SPEED_FOR_BEARING) {
                location.bearing
            } else null
            val accuracy = if (location.hasAccuracy()) location.accuracy.toDouble() else 0.0
            val speed = if (location.hasSpeed()) location.speed else null
            session.onLocation(Fix(location.latitude, location.longitude, accuracy), bearing, speed)
        }
        override fun onProviderDisabled(provider: String) = session.onLocationStatus(LocationStatus.DISABLED)
        override fun onProviderEnabled(provider: String) = session.onLocationStatus(LocationStatus.OK)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        manager = getSystemService(LocationManager::class.java)
        createChannel()
        scope.launch {
            session.state.collect { ui ->
                if (!foreground) return@collect
                if (ui.routeId == null) {
                    shutdown()
                    return@collect
                }
                updateNotification(ui)
                val lines = guide.update(ui, app.settings.voice.value)
                if (app.settings.navigationMode.value.voice) lines.forEach { speaker()?.speak(it) }
            }
        }
        scope.launch {
            app.settings.navigationMode.collectLatest { mode ->
                if (!mode.voice) {
                    speaker?.shutdown()
                    speaker = null
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            session.stop()
            shutdown()
            return START_NOT_STICKY
        }
        val ui = session.state.value
        // Eerst altijd op de voorgrond: wie met startForegroundService gestart is en dat nalaat, crasht.
        if (!foreground) {
            try {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    buildNotification(notificationText(ui)),
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
                )
                foreground = true
            } catch (e: RuntimeException) {
                // Bijvoorbeeld als Android het starten op dit moment niet toestaat.
                shutdown()
                return START_NOT_STICKY
            }
        } else {
            // Al op de voorgrond, bv. terug van de vraag om meldingen (Android 13+): was de melding
            // toen nog niet toegestaan, dan is hij verborgen. Opnieuw plaatsen, ook als de tekst gelijk is.
            lastNotification = null
            updateNotification(ui)
        }
        if (ui.routeId == null || !hasLocationPermission(this)) {
            shutdown()
            return START_NOT_STICKY
        }
        startLocationUpdates()
        return START_NOT_STICKY
    }

    private fun speaker(): Speaker? = speaker ?: Speaker(this).also { speaker = it }

    private fun startLocationUpdates() {
        if (listening) return
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val all = manager.allProviders
        val provider = listOfNotNull(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) LocationManager.FUSED_PROVIDER else null,
            if (fine) LocationManager.GPS_PROVIDER else null,
            LocationManager.NETWORK_PROVIDER,
        ).firstOrNull { it in all }
        if (provider == null) {
            session.onLocationStatus(LocationStatus.DISABLED)
            return
        }
        val request = LocationRequestCompat.Builder(UPDATE_INTERVAL_MS)
            .setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY)
            .setMinUpdateIntervalMillis(UPDATE_INTERVAL_MS / 2)
            .build()
        try {
            // Ook een uitgeschakelde provider aanmelden: dan komt er een seintje als locatie weer aan gaat.
            LocationManagerCompat.requestLocationUpdates(manager, provider, request, ContextCompat.getMainExecutor(this), listener)
            listening = true
        } catch (_: SecurityException) {
            shutdown()
            return
        }
        val on = LocationManagerCompat.isLocationEnabled(manager)
        session.onLocationStatus(if (on) LocationStatus.OK else LocationStatus.DISABLED)
        // Meteen iets tonen terwijl de eerste echte positie onderweg is.
        if (on) recentKnownLocation(manager, maxAgeMillis = 60_000L)?.let(listener::onLocationChanged)
    }

    private fun shutdown() {
        if (listening) LocationManagerCompat.removeUpdates(manager, listener)
        listening = false
        if (foreground) ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        foreground = false
        stopSelf()
    }

    override fun onDestroy() {
        if (listening) LocationManagerCompat.removeUpdates(manager, listener)
        listening = false
        speaker?.shutdown()
        speaker = null
        scope.cancel()
        super.onDestroy()
    }

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "Navigatie", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Het volgende knooppunt tijdens het navigeren"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun updateNotification(ui: NavigateUiState) {
        if (!foreground) return
        val text = notificationText(ui)
        if (text == lastNotification) return
        lastNotification = text
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun buildNotification(text: Pair<String, String>): Notification {
        // Terug naar de app zoals hij was (met het navigatiescherm bovenop).
        val open = packageManager.getLaunchIntentForPackage(packageName)!!.apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
        }
        val openIntent = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, NavigationService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_navigation)
            .setContentTitle(text.first)
            .setContentText(text.second)
            .setContentIntent(openIntent)
            .addAction(R.drawable.ic_close, "Stoppen", stopIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    /** Titel en tekst van de melding. */
    private fun notificationText(ui: NavigateUiState): Pair<String, String> {
        val track = ui.track
        val info = ui.info
        val rejoin = ui.rejoin
        return when {
            ui.loading -> "Navigatie" to ui.routeName
            track == null -> "Navigatie" to "Deze route heeft te weinig knooppunten"
            ui.arrived -> "Je bent er!" to "${formatDistance(ui.riddenTotal)} gefietst"
            ui.locationStatus == LocationStatus.DISABLED -> "Locatie staat uit" to "Zet locatie aan om te navigeren"
            info == null -> "Locatie zoeken…" to ui.routeName
            ui.wrongWay -> "Keer om" to "Je fietst de verkeerde kant op"
            rejoin != null -> {
                val title = if (ui.started) "Terug naar de route" else "Naar de route"
                "$title · ${formatDistance(rejoin.distance)}" to
                    (info.next?.let { "dan naar knooppunt ${track.knooppunten[it].ref}" } ?: ui.routeName)
            }
            else -> {
                val next = info.next?.let { track.knooppunten[it].ref }
                val after = info.afterNext?.let { track.knooppunten[it].ref } ?: "einde"
                "Naar $next · ${formatDistance(info.distanceToNext)}" to
                    "daarna $after · nog ${formatDistance(info.remainingDistance)}"
            }
        }
    }

    companion object {
        private const val CHANNEL_ID = "navigatie"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP = "io.github.wolfraam.knooppunten.STOP_NAVIGATIE"
        private const val UPDATE_INTERVAL_MS = 1_000L
        /** Onder deze snelheid (m/s) is de koers van het toestel onbetrouwbaar. */
        private const val MIN_SPEED_FOR_BEARING = 1.5f

        /** Start de service voor de lopende navigatie; alleen vanuit de app op de voorgrond en met locatietoestemming. */
        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, NavigationService::class.java))
            } catch (_: RuntimeException) {
                // Android staat het starten nu niet toe (app niet op de voorgrond); bij terugkomen opnieuw.
            }
        }
    }
}
