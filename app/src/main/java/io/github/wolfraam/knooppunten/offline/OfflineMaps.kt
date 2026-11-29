package io.github.wolfraam.knooppunten.offline

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.wolfraam.knooppunten.navigation.RouteTrack
import io.github.wolfraam.knooppunten.ui.map.PDOK_STYLE_ASSET
import org.json.JSONObject
import org.maplibre.android.offline.OfflineGeometryRegionDefinition
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.geojson.MultiPolygon
import org.maplibre.geojson.Point
import java.security.MessageDigest

/** Hoe het staat met de offline kaart van een route. */
data class OfflineMap(
    val routeId: Long,
    /** Welke knooppunten de route had bij het downloaden; zie [OfflineMaps.nodesKey]. */
    val nodesKey: String,
    /** Geschatte grootte vooraf, in bytes. */
    val estimatedBytes: Long,
    val completedBytes: Long = 0,
    val completedResources: Long = 0,
    val requiredResources: Long = 0,
    val complete: Boolean = false,
    /** Geen internet, of de laatste poging mislukte; MapLibre probeert het zelf opnieuw. */
    val waiting: Boolean = false,
) {
    val progress: Float
        get() = when {
            complete -> 1f
            requiredResources <= 0 -> 0f
            else -> (completedResources.toFloat() / requiredResources).coerceIn(0f, 1f)
        }

    /** Hoort bij de route zoals die nu is (anders is de route sindsdien bewerkt). */
    fun isCurrent(nodeIds: List<Long>): Boolean = nodesKey == OfflineMaps.nodesKey(nodeIds)
}

/**
 * Offline kaarten per route: de PDOK-tegels in een strook van [BUFFER_M] meter rond het traject,
 * op zoomniveau [MIN_ZOOM] tot en met [MAX_ZOOM], als offline gebied van MapLibre. Die tegels staan
 * los van de gewone tegelcache en worden dus nooit vanzelf weggegooid; alle kaarten in de app
 * gebruiken ze automatisch.
 *
 * Bij een bewerkte route wordt een nieuw gebied gedownload; het oude blijft tot het nieuwe klaar is.
 * Alle aanroepen op de hoofdthread.
 */
class OfflineMaps(context: Context, private val scope: CoroutineScope) {
    private val context = context.applicationContext
    private val manager = OfflineManager.getInstance(this.context)

    private class Entry(val region: OfflineRegion, var map: OfflineMap)

    /** Per gebied-id; een route kan tijdelijk twee gebieden hebben (oud en bijgewerkt). */
    private val entries = HashMap<Long, Entry>()
    /** Routes waarvoor een gebied wordt aangemaakt, met een volgnummer om intrekken te herkennen. */
    private val pending = HashMap<Long, Pair<Int, OfflineMap>>()
    private var requestCounter = 0

    private val _maps = MutableStateFlow<Map<Long, OfflineMap>>(emptyMap())
    /** Per route-id de nieuwste offline kaart (ook als die nog downloadt). */
    val maps: StateFlow<Map<Long, OfflineMap>> = _maps.asStateFlow()

    /**
     * Of er een netwerk is. Zonder netwerk pauzeert MapLibre de download stilletjes (geen fout), dus
     * houden we het zelf bij om "wacht op internet" te kunnen tonen.
     */
    private var online = true

    init {
        val connectivity = this.context.getSystemService(ConnectivityManager::class.java)
        online = connectivity.activeNetwork != null
        connectivity.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = setOnline(true)
                override fun onLost(network: Network) = setOnline(false)
            },
            Handler(Looper.getMainLooper()),
        )
    }

    private fun setOnline(value: Boolean) {
        if (online == value) return
        online = value
        publish()
    }

    /**
     * Laadt de bestaande gebieden, gaat verder met onvoltooide downloads en ruimt gebieden op van
     * routes die niet meer bestaan.
     */
    fun start(routeExists: suspend (Long) -> Boolean) {
        putStyle()
        manager.listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
            override fun onList(offlineRegions: Array<OfflineRegion>?) {
                scope.launch {
                    for (region in offlineRegions.orEmpty()) {
                        val meta = parseMeta(region.metadata)
                        val styleUrl = (region.definition as? OfflineGeometryRegionDefinition)?.styleURL
                        if (meta == null || styleUrl != OFFLINE_STYLE_URL || !routeExists(meta.routeId)) {
                            deleteRegion(region)
                            continue
                        }
                        entries[region.id] = Entry(region, meta)
                        region.getStatus(object : OfflineRegion.OfflineRegionStatusCallback {
                            override fun onStatus(status: OfflineRegionStatus?) {
                                val entry = entries[region.id] ?: return
                                if (status != null) entry.map = entry.map.withStatus(status)
                                if (!entry.map.complete) activate(entry)
                                else removeOlderThan(entry)
                                publish()
                            }
                            override fun onError(error: String?) = Unit
                        })
                    }
                    publish()
                }
            }
            override fun onError(error: String) {
                Log.w(TAG, "Offline gebieden niet te lezen: $error")
            }
        })
    }

    /** Geschatte downloadgrootte (bytes) voor [track]. */
    suspend fun estimate(track: RouteTrack): Long = withContext(Dispatchers.Default) {
        RouteCorridor.of(track, BUFFER_M).estimatedBytes(MIN_ZOOM..MAX_ZOOM)
    }

    /** Download (opnieuw) de kaart langs [track] voor route [routeId] met knooppunten [nodeIds]. */
    fun download(routeId: Long, nodeIds: List<Long>, track: RouteTrack) {
        checkMainThread()
        val request = ++requestCounter
        val key = nodesKey(nodeIds)
        pending[routeId] = request to OfflineMap(routeId, key, estimatedBytes = 0)
        publish()
        scope.launch {
            val (geometry, estimate) = withContext(Dispatchers.Default) {
                val corridor = RouteCorridor.of(track, BUFFER_M)
                val polygons = corridor.rectangles().map { (w, s, e, n) ->
                    listOf(
                        listOf(
                            Point.fromLngLat(w, s), Point.fromLngLat(e, s), Point.fromLngLat(e, n),
                            Point.fromLngLat(w, n), Point.fromLngLat(w, s),
                        ),
                    )
                }
                MultiPolygon.fromLngLats(polygons) to corridor.estimatedBytes(MIN_ZOOM..MAX_ZOOM)
            }
            if (pending[routeId]?.first != request) return@launch
            val map = OfflineMap(routeId, key, estimate)
            pending[routeId] = request to map
            publish()
            putStyle()
            val definition = OfflineGeometryRegionDefinition(
                OFFLINE_STYLE_URL,
                geometry,
                MIN_ZOOM.toDouble(),
                MAX_ZOOM.toDouble(),
                context.resources.displayMetrics.density,
            )
            manager.createOfflineRegion(definition, encodeMeta(map), object : OfflineManager.CreateOfflineRegionCallback {
                override fun onCreate(offlineRegion: OfflineRegion) {
                    if (pending[routeId]?.first != request) {
                        // Intussen geannuleerd of opnieuw gevraagd.
                        deleteRegion(offlineRegion)
                        return
                    }
                    pending.remove(routeId)
                    val entry = Entry(offlineRegion, map)
                    entries[offlineRegion.id] = entry
                    activate(entry)
                    publish()
                }
                override fun onError(error: String) {
                    Log.w(TAG, "Offline gebied niet aangemaakt: $error")
                    if (pending[routeId]?.first == request) pending.remove(routeId)
                    publish()
                }
            })
        }
    }

    /** Verwijdert de offline kaart(en) van route [routeId], ook als die nog downloaden. */
    fun delete(routeId: Long) {
        checkMainThread()
        pending.remove(routeId)
        entries.values.filter { it.map.routeId == routeId }.forEach {
            entries.remove(it.region.id)
            deleteRegion(it.region)
        }
        publish()
    }

    /**
     * Een offline download haalt de stijl via HTTP op en kan geen `asset://` lezen. Wat al in de
     * database staat haalt MapLibre niet opnieuw op; daarom zetten we de stijl uit de assets er zelf
     * in onder [OFFLINE_STYLE_URL]. De tegel- en letteradressen erin zijn dezelfde als die van de
     * kaarten (die de stijl via `asset://` laden), dus die vinden de gedownloade tegels.
     */
    private fun putStyle() {
        val bytes = runCatching { context.assets.open(PDOK_STYLE_ASSET).use { it.readBytes() } }.getOrNull() ?: return
        val now = System.currentTimeMillis() / 1000
        manager.putResourceWithUrl(OFFLINE_STYLE_URL, bytes, now, now + STYLE_EXPIRES_S, null, false)
    }

    private fun activate(entry: Entry) {
        entry.region.setObserver(object : OfflineRegion.OfflineRegionObserver {
            override fun onStatusChanged(status: OfflineRegionStatus) {
                if (entries[entry.region.id] !== entry) return
                entry.map = entry.map.withStatus(status)
                if (status.isComplete) {
                    entry.region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                    removeOlderThan(entry)
                }
                publish()
            }

            override fun onError(error: OfflineRegionError) {
                if (entries[entry.region.id] !== entry) return
                // Geen verbinding of serverfout: MapLibre probeert het zelf opnieuw.
                Log.i(TAG, "Offline download: ${error.reason} ${error.message}")
                entry.map = entry.map.copy(waiting = true)
                publish()
            }

            // Geldt alleen voor tegels van Mapbox, niet voor PDOK.
            override fun mapboxTileCountLimitExceeded(limit: Long) = Unit
        })
        entry.region.setDownloadState(OfflineRegion.STATE_ACTIVE)
    }

    /** Oudere gebieden van dezelfde route zijn overbodig zodra [entry] klaar is. */
    private fun removeOlderThan(entry: Entry) {
        if (!entry.map.complete) return
        entries.values
            .filter { it.map.routeId == entry.map.routeId && it.region.id < entry.region.id }
            .forEach {
                entries.remove(it.region.id)
                deleteRegion(it.region)
            }
    }

    private fun deleteRegion(region: OfflineRegion) {
        region.setDownloadState(OfflineRegion.STATE_INACTIVE)
        region.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
            override fun onDelete() = Unit
            override fun onError(error: String) {
                Log.w(TAG, "Offline gebied niet verwijderd: $error")
            }
        })
    }

    private fun publish() {
        val result = HashMap<Long, OfflineMap>()
        // Per route het nieuwste gebied; een aanvraag die nog loopt gaat voor.
        entries.values.sortedBy { it.region.id }.forEach { result[it.map.routeId] = it.map }
        pending.forEach { (routeId, p) -> result[routeId] = p.second }
        _maps.value = if (online) result else result.mapValues { (_, m) -> if (m.complete) m else m.copy(waiting = true) }
    }

    private fun OfflineMap.withStatus(status: OfflineRegionStatus): OfflineMap = copy(
        completedBytes = status.completedResourceSize,
        completedResources = status.completedResourceCount,
        requiredResources = status.requiredResourceCount,
        complete = status.isComplete,
        // Weer voortgang: de verbinding is terug.
        waiting = waiting && status.completedResourceCount == completedResources,
    )

    private fun checkMainThread() = check(Looper.myLooper() == Looper.getMainLooper()) { "OfflineMaps alleen op de hoofdthread" }

    private fun encodeMeta(map: OfflineMap): ByteArray = JSONObject()
        .put("route", map.routeId)
        .put("nodes", map.nodesKey)
        .put("estimate", map.estimatedBytes)
        .toString()
        .toByteArray()

    private fun parseMeta(bytes: ByteArray): OfflineMap? = runCatching {
        val json = JSONObject(String(bytes))
        OfflineMap(json.getLong("route"), json.getString("nodes"), json.optLong("estimate"))
    }.getOrNull()

    companion object {
        private const val TAG = "OfflineMaps"
        /** Strook aan weerszijden van de route, in meters. */
        const val BUFFER_M = 1000.0
        const val MIN_ZOOM = 10
        const val MAX_ZOOM = 16
        /** Adres waaronder de stijl in de offline database staat; wordt nooit echt opgevraagd. */
        private const val OFFLINE_STYLE_URL = "https://knooppunten.invalid/pdok-pastel.json"
        private const val STYLE_EXPIRES_S = 10L * 365 * 24 * 3600
        /** Vanaf deze geschatte grootte eerst vragen of downloaden goed is. */
        const val CONFIRM_BYTES = 50_000_000L

        /** Korte vingerafdruk van de knooppuntenlijst, om een bewerkte route te herkennen. */
        fun nodesKey(nodeIds: List<Long>): String {
            val digest = MessageDigest.getInstance("SHA-1").digest(nodeIds.joinToString(",").toByteArray())
            return digest.take(8).joinToString("") { "%02x".format(it) }
        }
    }
}
