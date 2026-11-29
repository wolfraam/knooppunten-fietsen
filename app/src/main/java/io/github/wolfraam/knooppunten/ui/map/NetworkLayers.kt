package io.github.wolfraam.knooppunten.ui.map

import io.github.wolfraam.knooppunten.data.Knooppunt
import io.github.wolfraam.knooppunten.data.KnooppuntNetwork
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.interpolate
import org.maplibre.android.style.expressions.Expression.linear
import org.maplibre.android.style.expressions.Expression.stop
import org.maplibre.android.style.expressions.Expression.zoom
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleOpacity
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineDasharray
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.MultiLineString
import org.maplibre.geojson.MultiPoint
import org.maplibre.geojson.Point

/**
 * Het knooppuntennetwerk als achtergrond, gedeeld door het bewerkscherm en de navigatie zodat
 * beide op elk zoomniveau hetzelfde laten zien:
 *  - onder [MIN_ZOOM_NETWORK] het overzicht van het hele land zonder nummers: een stip per knooppunt
 *    en vanaf [OVERVIEW_LINES_ZOOM] rechte lijnen tussen verbonden knooppunten;
 *  - vanaf [MIN_ZOOM_NETWORK] het netwerk rond het beeld: gestippelde lijnen over de weg, en de
 *    knooppunten zelf in [windowNodes] (die tekent de gebruiker van deze klasse, met nummer).
 *
 * De lagen komen in de stijl op het moment van aanmaken; maak dit dus aan vóór de lagen die erboven horen.
 */
class NetworkLayers(
    private val style: Style,
    private val network: KnooppuntNetwork,
    /** Voorvoegsel voor de namen van bronnen en lagen, uniek per kaart. */
    prefix: String,
) {
    private val overviewLinesSource = GeoJsonSource("$prefix-overzicht-lijnen")
    private val overviewNodesSource = GeoJsonSource("$prefix-overzicht-punten")
    private val netSource = GeoJsonSource("$prefix-netwerk")

    /** Gebied waarvoor het netwerk geladen is (ruimer dan het beeld). */
    private var window: LatLngBounds? = null

    /** Knooppunten in het geladen gebied; leeg onder [MIN_ZOOM_NETWORK]. */
    var windowNodes: List<Knooppunt> = emptyList()
        private set

    init {
        listOf(overviewLinesSource, overviewNodesSource, netSource).forEach(style::addSource)
        fillOverview()

        style.addLayer(
            LineLayer("$prefix-overzicht-lijnen", overviewLinesSource.id).withProperties(
                lineColor(OVERVIEW_LINE_COLOR),
                lineWidth(interpolate(linear(), zoom(), stop(OVERVIEW_LINES_ZOOM, 0.6f), stop(MIN_ZOOM_NETWORK, 1.6f))),
                lineOpacity(interpolate(linear(), zoom(), stop(OVERVIEW_LINES_ZOOM, 0f), stop(OVERVIEW_LINES_ZOOM + 0.5, 0.8f))),
            ).apply {
                minZoom = OVERVIEW_LINES_ZOOM.toFloat()
                maxZoom = MIN_ZOOM_NETWORK.toFloat()
            },
        )
        style.addLayer(
            CircleLayer("$prefix-overzicht-punten", overviewNodesSource.id).withProperties(
                circleRadius(
                    interpolate(linear(), zoom(), stop(6, 1.2f), stop(OVERVIEW_LINES_ZOOM, 2f), stop(MIN_ZOOM_NETWORK, 4f)),
                ),
                circleColor(GREEN),
                circleOpacity(interpolate(linear(), zoom(), stop(6, 0.6f), stop(9, 0.95f))),
                circleStrokeColor(WHITE),
                circleStrokeWidth(interpolate(linear(), zoom(), stop(9, 0f), stop(10, 1f))),
            ).apply { maxZoom = MIN_ZOOM_NETWORK.toFloat() },
        )
        // Netwerk: dunne gestippelde lijnen tussen verbonden knooppunten (streepjes in lijndiktes).
        style.addLayer(
            LineLayer("$prefix-netwerk", netSource.id).withProperties(
                lineColor(NET_COLOR),
                lineWidth(1.5f),
                lineDasharray(arrayOf(4f / 1.5f, 4f / 1.5f)),
            ).apply { minZoom = MIN_ZOOM_NETWORK.toFloat() },
        )
    }

    /**
     * Het overzicht van het hele land, één keer bij het laden: alle knooppunten als één MultiPoint en alle
     * verbindingen als één MultiLineString van rechte stukken (de echte paden pas vanaf [MIN_ZOOM_NETWORK]).
     */
    private fun fillOverview() {
        val nodes = network.byId.values
        val lines = ArrayList<List<Point>>()
        for (k in nodes) {
            for (n in network.neighboursOf(k.id)) {
                if (n < k.id) continue // elke verbinding één keer
                val other = network[n] ?: continue
                lines += listOf(Point.fromLngLat(k.lon, k.lat), Point.fromLngLat(other.lon, other.lat))
            }
        }
        overviewNodesSource.setGeoJson(Feature.fromGeometry(MultiPoint.fromLngLats(nodes.map { Point.fromLngLat(it.lon, it.lat) })))
        overviewLinesSource.setGeoJson(Feature.fromGeometry(MultiLineString.fromLngLats(lines)))
    }

    /**
     * Laadt het netwerk rond het beeld als dat nodig is: pas vanaf [MIN_ZOOM_NETWORK], en ruim om het
     * beeld heen zodat er bij een beetje schuiven niets bij hoeft. Geeft true als [windowNodes] veranderd is.
     */
    fun updateWindow(view: LatLngBounds, zoom: Double): Boolean {
        if (zoom < MIN_ZOOM_NETWORK) {
            if (window == null) return false
            window = null
            windowNodes = emptyList()
            netSource.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
            return true
        }
        val current = window
        // Ver uitgezoomd geladen en nu ver ingezoomd: niet nodig om opnieuw te laden.
        if (current != null && current.contains(view)) return false
        val latPad = view.latitudeSpan
        val lonPad = view.longitudeSpan
        val w = LatLngBounds.from(
            view.latitudeNorth + latPad, view.longitudeEast + lonPad,
            view.latitudeSouth - latPad, view.longitudeWest - lonPad,
        )
        window = w
        windowNodes = network.inBox(w.latitudeNorth, w.latitudeSouth, w.longitudeEast, w.longitudeWest)

        val ids = windowNodes.mapTo(HashSet()) { it.id }
        val lines = ArrayList<Feature>()
        for (k in windowNodes) {
            for (n in network.neighboursOf(k.id)) {
                if (n in ids && n < k.id) continue // elke lijn één keer
                val other = network[n] ?: continue
                lines += Feature.fromGeometry(LineString.fromLngLats(network.trace(k, other)))
            }
        }
        netSource.setGeoJson(FeatureCollection.fromFeatures(lines))
        return true
    }

    companion object {
        /** Vanaf dit zoomniveau (MapLibre, tegels van 512 px) is het hele netwerk met nummers te zien. */
        const val MIN_ZOOM_NETWORK = 11.0
        /** Daaronder het overzicht: stippen, en vanaf dit zoomniveau ook de verbindingen als rechte lijnen. */
        const val OVERVIEW_LINES_ZOOM = 8.5

        private const val GREEN = 0xFF1E7348.toInt()
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val NET_COLOR = 0xFF8FA595.toInt()
        private const val OVERVIEW_LINE_COLOR = 0xFF5B8A6E.toInt()

        /** Rand van een knooppunt dat niet bij de route hoort. */
        const val NODE_BORDER = 0xFF6E8B78.toInt()
    }
}

/** De verbinding van [from] naar [to]: over de weg als het pad bekend is, anders recht. */
fun KnooppuntNetwork.trace(from: Knooppunt, to: Knooppunt): List<Point> {
    val pts = path(from.id, to.id)
    val inner = if (pts != null) (pts.size / 2 - 2).coerceAtLeast(0) else 0
    val out = ArrayList<Point>(inner + 2)
    out += Point.fromLngLat(from.lon, from.lat)
    // Eerste en laatste punt van het pad zijn de knooppunten zelf; die komen exact uit from/to.
    for (i in 1..inner) out += Point.fromLngLat(pts!![2 * i + 1], pts[2 * i])
    out += Point.fromLngLat(to.lon, to.lat)
    return out
}
