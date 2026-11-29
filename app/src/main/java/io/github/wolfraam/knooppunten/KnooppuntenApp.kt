package io.github.wolfraam.knooppunten

import android.app.Application
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import io.github.wolfraam.knooppunten.data.AppSettings
import io.github.wolfraam.knooppunten.data.KnooppuntRepository
import io.github.wolfraam.knooppunten.data.PlaceRepository
import io.github.wolfraam.knooppunten.data.RouteDatabase
import io.github.wolfraam.knooppunten.navigation.NavigationSession
import io.github.wolfraam.knooppunten.offline.OfflineMaps
import io.github.wolfraam.knooppunten.ui.routes.RouteThumbnails
import io.github.wolfraam.knooppunten.ui.map.PdokTileClipInterceptor
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil
import org.maplibre.android.offline.OfflineManager
import java.io.File

class KnooppuntenApp : Application() {
    val database by lazy { RouteDatabase.create(this) }
    val knooppunten by lazy { KnooppuntRepository(this) }
    val plaatsen by lazy { PlaceRepository(this) }
    val settings by lazy { AppSettings(this) }
    val thumbnails by lazy { RouteThumbnails(this) }

    /** Werk dat zo lang loopt als de app (de lopende navigatie). */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val navigation by lazy { NavigationSession(scope, database.routeDao(), knooppunten) }
    /** Gedownloade kaarten per route; alleen op de hoofdthread gebruiken. */
    val offlineMaps by lazy { OfflineMaps(this, scope) }

    override fun onCreate() {
        super.onCreate()
        // Alle kaarten: vectortegels van PDOK via MapLibre; geen API-sleutel nodig.
        MapLibre.getInstance(this)
        // PDOK-tegels bevatten geometrie ver buiten de tegel; MapLibre laat die overlopen tot
        // spooklijnen. Daarom knippen we elke tegel bij (zie MvtClipper).
        HttpRequestUtil.setOkHttpClient(
            OkHttpClient.Builder()
                .dispatcher(Dispatcher().apply { maxRequestsPerHost = 20 })
                .addInterceptor(PdokTileClipInterceptor())
                .build()
        )
        // Eenmalig: tegels van vóór het bijknippen uit de cache gooien.
        val kaartPrefs = getSharedPreferences("kaart", MODE_PRIVATE)
        if (kaartPrefs.getInt("tegelcache", 0) < 1) {
            OfflineManager.getInstance(this).clearAmbientCache(object : OfflineManager.FileSourceCallback {
                override fun onSuccess() { kaartPrefs.edit().putInt("tegelcache", 1).apply() }
                override fun onError(message: String) {}
            })
        }
        // Onderbroken kaartdownloads hervatten; kaarten van verwijderde routes opruimen.
        offlineMaps.start { id -> database.routeDao().get(id) != null }
        // Tegels en kaartjes van de vroegere rasterkaart (osmdroid) opruimen.
        scope.launch(Dispatchers.IO) {
            RouteThumbnails.OLD_DIRS.forEach { File(cacheDir, it).deleteRecursively() }
            deleteSharedPreferences("osmdroid")
        }
    }
}

val Context.app: KnooppuntenApp get() = applicationContext as KnooppuntenApp
