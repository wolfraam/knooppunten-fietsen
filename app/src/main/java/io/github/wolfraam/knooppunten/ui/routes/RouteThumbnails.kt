package io.github.wolfraam.knooppunten.ui.routes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import io.github.wolfraam.knooppunten.navigation.RouteTrack
import io.github.wolfraam.knooppunten.ui.map.PDOK_STYLE_URI
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.Style
import org.maplibre.android.snapshotter.MapSnapshotter
import java.io.File
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sinh
import kotlin.math.tan

/**
 * Kleine kaartjes van routes voor de routelijst: het traject op dezelfde PDOK-vectorkaart als de
 * andere kaarten, gerenderd met de [MapSnapshotter] van MapLibre (die dus ook de tegelcache deelt).
 * Kaartjes worden bewaard, zodat ze na de eerste keer ook zonder internet verschijnen. Lukt de kaart
 * niet (geen internet en de tegels niet in de cache), dan komt het traject op een effen achtergrond.
 */
class RouteThumbnails(context: Context) {
    private val context = context.applicationContext
    private val thumbDir = File(context.cacheDir, DIR)
    private val memory = object : LruCache<String, Bitmap>(MEMORY_BYTES) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val renders = Semaphore(2)
    /** Eén kaart tegelijk: elke snapshot heeft zijn eigen OpenGL-omgeving. */
    private val snapshots = Mutex()
    private val main = Handler(Looper.getMainLooper())

    /**
     * Kaartje van [track] van [width] × [height] pixels; [key] verandert als de route verandert.
     * [coverTop] en [coverBottom] (pixels) worden bedekt door iets anders (statusbalk, paneel): het
     * traject past dan in het stuk daartussen, de kaart loopt eronder door.
     */
    suspend fun get(
        key: String,
        track: RouteTrack,
        width: Int,
        height: Int,
        density: Float,
        coverTop: Int = 0,
        coverBottom: Int = 0,
    ): Bitmap {
        val size = "-${width}x$height" + if (coverTop != 0 || coverBottom != 0) "-t${coverTop}b$coverBottom" else ""
        val name = "$key$size"
        memory.get(name)?.let { return it }
        return renders.withPermit {
            memory.get(name) ?: withContext(Dispatchers.IO) {
                val file = File(thumbDir, "$name.png")
                file.takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
                    ?: render(track, width, height, density, coverTop, coverBottom).let { (bitmap, complete) ->
                        // Alleen bewaren als de kaart gelukt is; anders later opnieuw proberen.
                        if (complete) save(key, file, bitmap, "$size.png")
                        bitmap
                    }
            }.also { memory.put(name, it) }
        }
    }

    private fun save(key: String, file: File, bitmap: Bitmap, sizeSuffix: String) {
        thumbDir.mkdirs()
        // Oudere kaartjes van dezelfde route en dezelfde maat opruimen (lijst en routescherm
        // hebben elk hun eigen maat).
        val routePrefix = key.substringBefore('-') + "-"
        thumbDir.listFiles()
            ?.filter { it.name.startsWith(routePrefix) && it.name.endsWith(sizeSuffix) && it.name != file.name }
            ?.forEach { it.delete() }
        runCatching { file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    /** Het kaartje, en of de achtergrondkaart gelukt is. */
    private suspend fun render(
        track: RouteTrack,
        width: Int,
        height: Int,
        density: Float,
        coverTop: Int,
        coverBottom: Int,
    ): Pair<Bitmap, Boolean> {
        // Web Mercator, genormaliseerd naar 0…1.
        var minX = Double.MAX_VALUE; var maxX = -Double.MAX_VALUE
        var minY = Double.MAX_VALUE; var maxY = -Double.MAX_VALUE
        val xs = DoubleArray(track.vertexCount)
        val ys = DoubleArray(track.vertexCount)
        for (i in 0 until track.vertexCount) {
            xs[i] = mercatorX(track.lon(i)); ys[i] = mercatorY(track.lat(i))
            minX = min(minX, xs[i]); maxX = maxOf(maxX, xs[i])
            minY = min(minY, ys[i]); maxY = maxOf(maxY, ys[i])
        }
        val pad = PADDING_DP * density
        // Pixels per genormaliseerde eenheid zodat het traject past, binnen redelijke zoomniveaus.
        val visible = height - coverTop - coverBottom
        val fit = min((width - 2 * pad) / (maxX - minX), (visible - 2 * pad) / (maxY - minY))
        val fitZoom = log2(fit / density / TILE).coerceIn(MIN_ZOOM, MAX_FIT_ZOOM)
        val scale = TILE * 2.0.pow(fitZoom) * density
        val cx = (minX + maxX) / 2
        val cy = (minY + maxY) / 2
        fun px(x: Double) = (width / 2.0 + (x - cx) * scale).toFloat()
        /** Het traject zit midden in het zichtbare stuk, dat kan uit het midden van het kaartje liggen. */
        val shift = (coverTop - coverBottom) / 2.0
        fun py(y: Double) = (height / 2.0 + shift + (y - cy) * scale).toFloat()

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(BACKGROUND)

        // Zelfde projectie als MapLibre: tegels van 512 px, dus zoom één lager dan bij 256 px.
        val center = LatLng(latitude(cy - shift / scale), cx * 360.0 - 180.0)
        val map = snapshot(width, height, density, center, fitZoom - 1)
        val complete = map != null
        if (map != null) {
            canvas.drawBitmap(map, null, Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
            map.recycle()
        }

        val path = Path()
        for (i in xs.indices) {
            if (i == 0) path.moveTo(px(xs[i]), py(ys[i])) else path.lineTo(px(xs[i]), py(ys[i]))
        }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        stroke.color = 0xFFFFFFFF.toInt(); stroke.strokeWidth = 5f * density
        canvas.drawPath(path, stroke)
        stroke.color = ROUTE; stroke.strokeWidth = 3f * density
        canvas.drawPath(path, stroke)

        // Begin (gevuld) en eind (open); bij een rondje vallen ze samen.
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val last = xs.lastIndex
        fun dot(i: Int, outer: Int, inner: Int) {
            fill.color = outer; canvas.drawCircle(px(xs[i]), py(ys[i]), 5f * density, fill)
            fill.color = inner; canvas.drawCircle(px(xs[i]), py(ys[i]), 3f * density, fill)
        }
        dot(last, ROUTE, 0xFFFFFFFF.toInt())
        dot(0, 0xFFFFFFFF.toInt(), ROUTE)
        return bitmap to complete
    }

    /** De achtergrondkaart rond [center] op [zoom] (MapLibre), of null als dat niet lukt. */
    private suspend fun snapshot(width: Int, height: Int, density: Float, center: LatLng, zoom: Double): Bitmap? =
        snapshots.withLock {
            withContext(Dispatchers.Main) {
                withTimeoutOrNull(SNAPSHOT_TIMEOUT_MS) {
                    suspendCancellableCoroutine { cont ->
                        val options = MapSnapshotter.Options((width / density).roundToInt(), (height / density).roundToInt())
                            .withPixelRatio(density)
                            .withStyleBuilder(Style.Builder().fromUri(PDOK_STYLE_URI))
                            .withCameraPosition(CameraPosition.Builder().target(center).zoom(zoom).build())
                            .withLogo(false)
                            .withAttribution(false)
                        val snapshotter = MapSnapshotter(context, options)
                        cont.invokeOnCancellation { main.post { snapshotter.cancel() } }
                        snapshotter.start(
                            { snapshot -> cont.resume(snapshot.bitmap) },
                            { _ -> cont.resume(null) },
                        )
                    }
                }
            }
        }

    companion object {
        /** Mappen in de cache van eerdere versies van de app (osmdroid- en rastertegels). */
        val OLD_DIRS = listOf("osmdroid", "pdok-tegels", "routekaartjes")

        private const val TILE = 256.0
        private const val MIN_ZOOM = 6.0
        /** Niet verder inzoomen dan dit, ook niet bij een route van één knooppunt. */
        private const val MAX_FIT_ZOOM = 14.5
        private const val SNAPSHOT_TIMEOUT_MS = 20_000L
        /** Map met bewaarde kaartjes; oudere versies (rasterkaart) staan in [OLD_DIRS]. */
        private const val DIR = "routekaartjes-vector"
        private const val PADDING_DP = 10f
        private const val MEMORY_BYTES = 12 * 1024 * 1024
        private const val BACKGROUND = 0xFFF1EFE8.toInt()
        private const val ROUTE = 0xFF1E7348.toInt()

        private fun mercatorX(lon: Double) = (lon + 180.0) / 360.0
        private fun mercatorY(lat: Double): Double {
            val phi = Math.toRadians(lat.coerceIn(-85.0, 85.0))
            return (1.0 - ln(tan(phi) + 1.0 / kotlin.math.cos(phi)) / PI) / 2.0
        }

        /** Omgekeerde van [mercatorY]. */
        private fun latitude(y: Double): Double = Math.toDegrees(atan(sinh(PI * (1.0 - 2.0 * y))))
    }
}
