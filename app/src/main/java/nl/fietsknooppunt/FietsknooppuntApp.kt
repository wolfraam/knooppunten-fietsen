package nl.fietsknooppunt

import android.app.Application
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import nl.fietsknooppunt.data.AppSettings
import nl.fietsknooppunt.data.KnooppuntRepository
import nl.fietsknooppunt.data.PlaceRepository
import nl.fietsknooppunt.data.RouteDatabase
import nl.fietsknooppunt.navigation.NavigationSession
import nl.fietsknooppunt.offline.OfflineMaps
import nl.fietsknooppunt.ui.routes.RouteThumbnails
import nl.fietsknooppunt.ui.map.PdokTileClipInterceptor
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil
import org.maplibre.android.offline.OfflineManager
import java.io.File

class FietsknooppuntApp : Application() {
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

val Context.app: FietsknooppuntApp get() = applicationContext as FietsknooppuntApp
