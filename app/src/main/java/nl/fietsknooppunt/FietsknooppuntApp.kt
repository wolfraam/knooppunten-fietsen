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
import nl.fietsknooppunt.ui.routes.RouteThumbnails
import org.maplibre.android.MapLibre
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

    override fun onCreate() {
        super.onCreate()
        // Alle kaarten: vectortegels van PDOK via MapLibre; geen API-sleutel nodig.
        MapLibre.getInstance(this)
        // Tegels en kaartjes van de vroegere rasterkaart (osmdroid) opruimen.
        scope.launch(Dispatchers.IO) {
            RouteThumbnails.OLD_DIRS.forEach { File(cacheDir, it).deleteRecursively() }
            deleteSharedPreferences("osmdroid")
        }
    }
}

val Context.app: FietsknooppuntApp get() = applicationContext as FietsknooppuntApp
