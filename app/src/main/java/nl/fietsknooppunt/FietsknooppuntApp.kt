package nl.fietsknooppunt

import android.app.Application
import android.content.Context
import nl.fietsknooppunt.data.KnooppuntRepository
import nl.fietsknooppunt.data.PlaceRepository
import nl.fietsknooppunt.data.RouteDatabase
import org.maplibre.android.MapLibre
import org.osmdroid.config.Configuration
import java.io.File

class FietsknooppuntApp : Application() {
    val database by lazy { RouteDatabase.create(this) }
    val knooppunten by lazy { KnooppuntRepository(this) }
    val plaatsen by lazy { PlaceRepository(this) }

    override fun onCreate() {
        super.onCreate()
        Configuration.getInstance().apply {
            load(this@FietsknooppuntApp, getSharedPreferences("osmdroid", Context.MODE_PRIVATE))
            // De OSM-tileservers vereisen een herkenbare user agent.
            userAgentValue = packageName
            osmdroidBasePath = File(cacheDir, "osmdroid")
            osmdroidTileCache = File(osmdroidBasePath, "tiles")
        }
        // Navigatiekaart (vectortegels van PDOK); geen API-sleutel nodig.
        MapLibre.getInstance(this)
    }
}

val Context.app: FietsknooppuntApp get() = applicationContext as FietsknooppuntApp
