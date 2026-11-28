package nl.fietsknooppunt.ui.edit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.location.Location
import nl.fietsknooppunt.data.Knooppunt
import nl.fietsknooppunt.data.KnooppuntNetwork
import nl.fietsknooppunt.data.Place
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.Projection
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.color
import org.maplibre.android.style.expressions.Expression.eq
import org.maplibre.android.style.expressions.Expression.exponential
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.has
import org.maplibre.android.style.expressions.Expression.interpolate
import org.maplibre.android.style.expressions.Expression.linear
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.match
import org.maplibre.android.style.expressions.Expression.product
import org.maplibre.android.style.expressions.Expression.step
import org.maplibre.android.style.expressions.Expression.stop
import org.maplibre.android.style.expressions.Expression.switchCase
import org.maplibre.android.style.expressions.Expression.zoom
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleOpacity
import org.maplibre.android.style.layers.PropertyFactory.circlePitchAlignment
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconAnchor
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineDasharray
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.symbolSortKey
import org.maplibre.android.style.layers.PropertyFactory.symbolZOrder
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.MultiLineString
import org.maplibre.geojson.MultiPoint
import org.maplibre.geojson.Point
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max

/**
 * Lagen van het bewerkscherm boven op de vectorkaart: het knooppuntennetwerk rond het beeld, de
 * route, de invoegpositie, de speld van een gezochte plaats en de eigen locatie. De knooppunten
 * zelf zijn plaatjes die de app tekent (niet de lettertekens van de kaartserver), zodat de nummers
 * ook zonder internet verschijnen. [hitTest] zoekt uit wat er onder een tik ligt (knooppunt of speld;
 * de routelijn zelf is niet aan te tikken).
 */
class EditMapLayers(
    private val style: Style,
    private val network: KnooppuntNetwork,
    private val density: Float,
    private val densityDpi: Int,
) {
    /** Wat er op de kaart aangetikt kan worden. */
    sealed interface Hit {
        data object Pin : Hit
        data class Node(val knooppunt: Knooppunt) : Hit
    }

    /** Hoe de knooppunten en de route getekend worden; zie [KnooppuntMap]. */
    data class Marks(
        val route: List<Long> = emptyList(),
        /** Routeknooppunten die alleen als automatisch tussenpunt voorkomen: lichter getekend. */
        val autoOnly: Set<Long> = emptySet(),
        val suggestions: Set<Long> = emptySet(),
        /** Zelfgekozen knooppunten vóór en na de plek waar tussengevoegd wordt: de gestippelde oranje lijn. */
        val gap: Pair<Long, Long>? = null,
        /** Knooppunten waar het volgende knooppunt naast komt: oranje ring. */
        val anchors: Set<Long> = emptySet(),
    )

    private val overviewLinesSource = GeoJsonSource(OVERVIEW_LINES)
    private val overviewNodesSource = GeoJsonSource(OVERVIEW_NODES)
    private val netSource = GeoJsonSource(NET)
    private val routeSource = GeoJsonSource(ROUTE)
    private val gapSource = GeoJsonSource(GAP)
    private val nodeSource = GeoJsonSource(NODES)
    private val pinSource = GeoJsonSource(PIN)
    private val locationSource = GeoJsonSource(LOCATION)

    private var marks = Marks()
    private var place: Place? = null
    /** Gebied waarvoor het netwerk geladen is (ruimer dan het beeld), en de knooppunten daarin. */
    private var window: LatLngBounds? = null
    private var windowNodes: List<Knooppunt> = emptyList()
    private val images = HashSet<String>()

    init {
        listOf(overviewLinesSource, overviewNodesSource, netSource, routeSource, gapSource, nodeSource, pinSource, locationSource)
            .forEach(style::addSource)
        fillOverview()

        // Uitgezoomd (onder MIN_ZOOM_NETWORK) het hele netwerk als overzicht, zonder nummers: een stip per
        // knooppunt en vanaf OVERVIEW_LINES_ZOOM rechte lijnen tussen verbonden knooppunten. Zo is de kaart
        // nooit leeg; een tik zoomt daar in (zie KnooppuntMap).
        style.addLayer(
            LineLayer("bewerk-overzicht-lijnen", OVERVIEW_LINES).withProperties(
                lineColor(OVERVIEW_LINE_COLOR),
                lineWidth(interpolate(linear(), zoom(), stop(OVERVIEW_LINES_ZOOM, 0.6f), stop(MIN_ZOOM_NETWORK, 1.6f))),
                lineOpacity(interpolate(linear(), zoom(), stop(OVERVIEW_LINES_ZOOM, 0f), stop(OVERVIEW_LINES_ZOOM + 0.5, 0.8f))),
            ).apply {
                minZoom = OVERVIEW_LINES_ZOOM.toFloat()
                maxZoom = MIN_ZOOM_NETWORK.toFloat()
            },
        )
        style.addLayer(
            CircleLayer("bewerk-overzicht-punten", OVERVIEW_NODES).withProperties(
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
            LineLayer("bewerk-netwerk", NET).withProperties(
                lineColor(NET_COLOR),
                lineWidth(1.5f),
                lineDasharray(arrayOf(4f / 1.5f, 4f / 1.5f)),
            ).apply { minZoom = MIN_ZOOM_NETWORK.toFloat() },
        )
        style.addLayer(line("bewerk-route-rand", ROUTE, WHITE, 8f))
        style.addLayer(line("bewerk-route", ROUTE, GREEN, 4f))
        style.addLayer(line("bewerk-gat-rand", GAP, WHITE, 8f))
        style.addLayer(
            LineLayer("bewerk-gat", GAP).withProperties(
                lineColor(ORANGE),
                lineWidth(4f),
                lineDasharray(arrayOf(7f / 4f, 6f / 4f)),
            ),
        )

        // Uitgezoomd alleen de knooppunten van de route; de rest van het netwerk pas vanaf MIN_ZOOM_NETWORK.
        val visible = step(zoom(), switchCase(eq(get(KIND), literal(KIND_NET)), literal(0f), literal(1f)), stop(MIN_ZOOM_NETWORK, 1f))
        style.addLayer(
            CircleLayer("bewerk-ring", NODES).withProperties(
                circleRadius(NODE_RADIUS_DP + 5f),
                circleColor(match(get(RING), literal(RING_ANCHOR), color(ANCHOR_RING), color(SUGGESTION_RING))),
                circleOpacity(visible),
            ).withFilter(has(RING)),
        )
        style.addLayer(
            SymbolLayer("bewerk-knooppunten", NODES).withProperties(
                iconImage(get(IMAGE)),
                iconAllowOverlap(true),
                iconIgnorePlacement(true),
                iconOpacity(visible),
                symbolSortKey(get(SORT)),
                symbolZOrder(Property.SYMBOL_Z_ORDER_SOURCE),
            ),
        )

        style.addLayer(
            SymbolLayer("bewerk-speld", PIN).withProperties(
                iconImage(get(IMAGE)),
                iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                iconAllowOverlap(true),
                iconIgnorePlacement(true),
            ),
        )

        // Eigen locatie: nauwkeurigheidscirkel in meters (straal verdubbelt per zoomniveau) en een blauwe stip.
        style.addLayer(
            CircleLayer("bewerk-locatie-nauwkeurigheid", LOCATION).withProperties(
                circleRadius(
                    interpolate(
                        exponential(2), zoom(),
                        stop(0, get(RADIUS_Z0)),
                        stop(22, product(get(RADIUS_Z0), literal(1 shl 22))),
                    ),
                ),
                circleColor(ACCURACY),
                circleStrokeColor(ACCURACY_EDGE),
                circleStrokeWidth(1f),
                circlePitchAlignment(Property.CIRCLE_PITCH_ALIGNMENT_MAP),
            ),
        )
        style.addLayer(
            CircleLayer("bewerk-locatie-rand", LOCATION).withProperties(
                circleRadius(10f),
                circleColor(WHITE),
                circleStrokeColor(SHADOW),
                circleStrokeWidth(1f),
            ),
        )
        style.addLayer(CircleLayer("bewerk-locatie", LOCATION).withProperties(circleRadius(7f), circleColor(BLUE)))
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

    private fun line(id: String, source: String, color: Int, width: Float) = LineLayer(id, source).withProperties(
        lineColor(color),
        lineWidth(width),
        lineCap(Property.LINE_CAP_ROUND),
        lineJoin(Property.LINE_JOIN_ROUND),
    )

    fun setMarks(new: Marks) {
        val old = marks
        marks = new
        if (new.route != old.route) routeSource.setGeoJson(routeFeature(new.route))
        if (new.gap != old.gap) {
            val features = new.gap?.let { (a, b) ->
                val ka = network[a]; val kb = network[b]
                if (ka != null && kb != null) listOf(Feature.fromGeometry(LineString.fromLngLats(trace(ka, kb)))) else null
            }.orEmpty()
            gapSource.setGeoJson(FeatureCollection.fromFeatures(features))
        }
        if (new != old) updateNodes()
    }

    fun setPlace(new: Place?) {
        if (new == place) return
        place = new
        val features = new?.let { p ->
            val image = "speld|${p.name}"
            if (images.add(image)) style.addImage(image, pinBitmap(p.name))
            listOf(Feature.fromGeometry(Point.fromLngLat(p.lon, p.lat)).apply { addStringProperty(IMAGE, image) })
        }.orEmpty()
        pinSource.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    fun setLocation(location: Location?) {
        val features = location?.let { l ->
            val feature = Feature.fromGeometry(Point.fromLngLat(l.longitude, l.latitude))
            // Meters per pixel op zoom 0 (tegels van 512 px): straal daar, de rest volgt uit de zoom.
            val metersPerPixelZ0 = EARTH_CIRCUMFERENCE * cos(Math.toRadians(l.latitude)) / 512.0
            feature.addNumberProperty(RADIUS_Z0, if (l.hasAccuracy()) l.accuracy / metersPerPixelZ0 else 0.0)
            listOf(feature)
        }.orEmpty()
        locationSource.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    /**
     * Laadt het netwerk rond het beeld als dat nodig is: pas vanaf [MIN_ZOOM_NETWORK], en ruim om het
     * beeld heen zodat er bij een beetje schuiven niets bij hoeft.
     */
    fun updateWindow(view: LatLngBounds, zoom: Double) {
        if (zoom < MIN_ZOOM_NETWORK) {
            if (window == null) return
            window = null
            windowNodes = emptyList()
            netSource.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
            updateNodes()
            return
        }
        val current = window
        // Ver uitgezoomd geladen en nu ver ingezoomd: niet nodig om opnieuw te laden.
        if (current != null && current.contains(view)) return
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
                lines += Feature.fromGeometry(LineString.fromLngLats(trace(k, other)))
            }
        }
        netSource.setGeoJson(FeatureCollection.fromFeatures(lines))
        updateNodes()
    }

    /** Wat er ligt onder ([x], [y]) in schermpixels: eerst de speld, dan een knooppunt. */
    fun hitTest(projection: Projection, x: Float, y: Float): Hit? {
        place?.let { p ->
            val tip = projection.toScreenLocation(LatLng(p.lat, p.lon))
            val headY = tip.y - dp(PIN_HEIGHT_DP - PIN_HEAD_RADIUS_DP)
            val reach = dp(PIN_HEAD_RADIUS_DP + 6f)
            if (sq(x - tip.x) + sq(y - headY) <= reach * reach) return Hit.Pin
        }

        val maxDist = dp(24f)
        var best: Knooppunt? = null
        var bestDist = maxDist * maxDist
        for (k in shownNodes().values) {
            val p = projection.toScreenLocation(LatLng(k.lat, k.lon))
            val d = sq(p.x - x) + sq(p.y - y)
            if (d <= bestDist) { bestDist = d; best = k }
        }
        return best?.let { Hit.Node(it) }
    }

    /** Knooppunten op de kaart: die van het geladen netwerk (alleen ingezoomd) plus altijd die van de route. */
    private fun shownNodes(): LinkedHashMap<Long, Knooppunt> {
        val result = LinkedHashMap<Long, Knooppunt>()
        windowNodes.forEach { result[it.id] = it }
        marks.route.forEach { id -> network[id]?.let { result[id] = it } }
        return result
    }

    private fun updateNodes() {
        val m = marks
        val steps = HashMap<Long, MutableList<Int>>()
        m.route.forEachIndexed { i, id -> steps.getOrPut(id) { mutableListOf() }.add(i + 1) }

        val features = shownNodes().values.map { k ->
            val inRoute = k.id in steps
            val auto = k.id in m.autoOnly
            val fill = when {
                auto -> AUTO_FILL
                inRoute -> GREEN
                else -> WHITE
            }
            val border = when {
                k.id in m.anchors -> ORANGE
                inRoute || k.id in m.suggestions -> GREEN
                else -> NODE_BORDER
            }
            val ink = if (inRoute && !auto) WHITE else INK
            val badge = steps[k.id]?.joinToString("·")
            Feature.fromGeometry(Point.fromLngLat(k.lon, k.lat)).apply {
                addStringProperty(IMAGE, nodeImage(k.ref, fill, border, ink, badge))
                addStringProperty(KIND, if (inRoute) KIND_ROUTE else KIND_NET)
                // Routeknooppunten boven het netwerk, het ankerpunt helemaal bovenop.
                addNumberProperty(
                    SORT,
                    when {
                        k.id in m.anchors -> 3
                        inRoute -> 2
                        k.id in m.suggestions -> 1
                        else -> 0
                    },
                )
                when {
                    k.id in m.anchors -> addStringProperty(RING, RING_ANCHOR)
                    k.id in m.suggestions -> addStringProperty(RING, RING_SUGGESTION)
                }
            }
        }
        nodeSource.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    private fun routeFeature(route: List<Long>): FeatureCollection {
        val nodes = route.mapNotNull { network[it] }
        if (nodes.size < 2) return FeatureCollection.fromFeatures(emptyList())
        val points = ArrayList<Point>()
        for (i in 1 until nodes.size) {
            val part = trace(nodes[i - 1], nodes[i])
            points.addAll(if (i == 1) part else part.subList(1, part.size))
        }
        return FeatureCollection.fromFeature(Feature.fromGeometry(LineString.fromLngLats(points)))
    }

    /** De verbinding van [from] naar [to]: over de weg als het pad bekend is, anders recht. */
    private fun trace(from: Knooppunt, to: Knooppunt): List<Point> {
        val pts = network.path(from.id, to.id)
        val inner = if (pts != null) (pts.size / 2 - 2).coerceAtLeast(0) else 0
        val out = ArrayList<Point>(inner + 2)
        out += Point.fromLngLat(from.lon, from.lat)
        // Eerste en laatste punt van het pad zijn de knooppunten zelf; die komen exact uit from/to.
        for (i in 1..inner) out += Point.fromLngLat(pts!![2 * i + 1], pts[2 * i])
        out += Point.fromLngLat(to.lon, to.lat)
        return out
    }

    private fun dp(v: Float) = v * density
    private fun sq(v: Float) = v * v

    private fun newBitmap(width: Float, height: Float): Bitmap =
        Bitmap.createBitmap(ceil(width).toInt(), ceil(height).toInt(), Bitmap.Config.ARGB_8888).apply {
            // MapLibre leidt de schaal af uit de dichtheid van de bitmap.
            density = densityDpi
        }

    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = dp(12.5f)
        isFakeBoldText = true
    }
    private val badgeText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = dp(10f)
        isFakeBoldText = true
        color = WHITE
    }

    /**
     * Plaatje van een knooppunt: cirkel met nummer, met rechtsboven eventueel een label met de
     * stappen in de route. Het midden van de cirkel valt op het midden van het plaatje.
     */
    private fun nodeImage(ref: String, fill: Int, border: Int, ink: Int, badge: String?): String {
        val id = "knooppunt|$ref|$fill|$border|$ink|${badge.orEmpty()}"
        if (!images.add(id)) return id

        val r = dp(NODE_RADIUS_DP)
        val stroke = dp(2f)
        val badgeWidth = badge?.let { badgeText.measureText(it) + dp(8f) } ?: 0f
        // Grootste afstand vanaf het midden, in beide richtingen gelijk zodat het midden klopt.
        val halfW = max(r + stroke, if (badge != null) r - dp(4f) + badgeWidth else 0f) + dp(1f)
        val halfH = max(r + stroke, if (badge != null) r + dp(6f) else 0f) + dp(1f)
        val bitmap = newBitmap(2 * halfW, 2 * halfH)
        val canvas = Canvas(bitmap)
        val x = bitmap.width / 2f
        val y = bitmap.height / 2f

        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = fill
        canvas.drawCircle(x, y, r, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.color = border
        canvas.drawCircle(x, y, r, paint)
        text.color = ink
        canvas.drawText(ref, x, y - (text.descent() + text.ascent()) / 2, text)

        if (badge != null) {
            val rect = RectF(x + r - dp(4f), y - r - dp(6f), x + r - dp(4f) + badgeWidth, y - r + dp(10f))
            paint.style = Paint.Style.FILL
            paint.color = INK
            canvas.drawRoundRect(rect, dp(8f), dp(8f), paint)
            canvas.drawText(badge, rect.centerX(), rect.centerY() - (badgeText.descent() + badgeText.ascent()) / 2, badgeText)
        }
        style.addImage(id, bitmap)
        return id
    }

    /**
     * Speld met de naam ernaast. De punt van de speld staat midden onderaan het plaatje
     * (ankerpunt "bottom"); links is het plaatje even breed leeg als de naam rechts.
     */
    private fun pinBitmap(name: String): Bitmap {
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = dp(14f)
            isFakeBoldText = true
            color = INK
        }
        val halo = Paint(label).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(4f)
            strokeJoin = Paint.Join.ROUND
            color = 0xF2FFFFFF.toInt()
        }
        val r = dp(PIN_HEAD_RADIUS_DP)
        val outline = dp(2f)
        val halfW = r + dp(6f) + label.measureText(name) + dp(3f)
        val height = dp(PIN_HEIGHT_DP) + outline
        val bitmap = newBitmap(2 * halfW, height)
        val canvas = Canvas(bitmap)
        val x = bitmap.width / 2f
        val y = bitmap.height - outline / 2
        val cy = y - dp(PIN_HEIGHT_DP) + r
        // Druppelvorm: cirkel met een punt naar beneden die precies op de plaats staat.
        // De zijkanten raken de cirkel onder hoek ±a vanaf recht omlaag (cos a = r / afstand tot de punt).
        val a = Math.toDegrees(kotlin.math.acos((r / (y - cy)).toDouble())).toFloat()
        val path = Path().apply {
            moveTo(x, y)
            arcTo(x - r, cy - r, x + r, cy + r, 90f + a, 360f - 2 * a, false)
            close()
        }
        canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PIN_COLOR })
        canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = WHITE
            strokeWidth = outline
            strokeJoin = Paint.Join.ROUND
        })
        canvas.drawCircle(x, cy, r * 0.38f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WHITE })
        val tx = x + r + dp(6f)
        val ty = cy - (label.descent() + label.ascent()) / 2
        canvas.drawText(name, tx, ty, halo)
        canvas.drawText(name, tx, ty, label)
        return bitmap
    }

    companion object {
        /** Vanaf dit zoomniveau (MapLibre, tegels van 512 px) is het hele netwerk te zien. */
        const val MIN_ZOOM_NETWORK = 11.0
        /** Daaronder het overzicht: stippen, en vanaf dit zoomniveau ook de verbindingen als rechte lijnen. */
        private const val OVERVIEW_LINES_ZOOM = 8.5

        private const val OVERVIEW_LINES = "bewerk-overzicht-lijnen"
        private const val OVERVIEW_NODES = "bewerk-overzicht-punten"
        private const val NET = "bewerk-netwerk"
        private const val ROUTE = "bewerk-route"
        private const val GAP = "bewerk-gat"
        private const val NODES = "bewerk-knooppunten"
        private const val PIN = "bewerk-speld"
        private const val LOCATION = "bewerk-locatie"

        private const val IMAGE = "plaatje"
        private const val KIND = "soort"
        private const val KIND_NET = "netwerk"
        private const val KIND_ROUTE = "route"
        private const val SORT = "volgorde"
        private const val RING = "ring"
        private const val RING_ANCHOR = "anker"
        private const val RING_SUGGESTION = "suggestie"
        private const val RADIUS_Z0 = "straal_z0"

        private const val NODE_RADIUS_DP = 14f
        private const val PIN_HEAD_RADIUS_DP = 12f
        private const val PIN_HEIGHT_DP = 36f
        private const val EARTH_CIRCUMFERENCE = 40_075_016.686

        private const val GREEN = 0xFF1E7348.toInt()
        private const val ORANGE = 0xFFC2410C.toInt()
        private const val INK = 0xFF17211B.toInt()
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val NET_COLOR = 0xFF8FA595.toInt()
        private const val OVERVIEW_LINE_COLOR = 0xFF5B8A6E.toInt()
        private const val NODE_BORDER = 0xFF6E8B78.toInt()
        private const val SUGGESTION_RING = 0x471E7348
        private const val ANCHOR_RING = 0x59C2410C
        private const val PIN_COLOR = 0xFFB3261E.toInt()
        private const val BLUE = 0xFF1A73E8.toInt()
        private const val SHADOW = 0x40000000
        private const val ACCURACY = 0x221A73E8
        private const val ACCURACY_EDGE = 0x551A73E8
        private const val AUTO_FILL = 0xFFC9E6D3.toInt()

        /** Vulkleur van automatische tussenpunten, voor de legenda. */
        val AUTO_FILL_COLOR = androidx.compose.ui.graphics.Color(AUTO_FILL)
        /** Overige kleuren van de kaart, voor de legenda (zie [updateNodes]). */
        val NODE_BORDER_COLOR = androidx.compose.ui.graphics.Color(NODE_BORDER)
        val SUGGESTION_RING_COLOR = androidx.compose.ui.graphics.Color(SUGGESTION_RING)
        val ANCHOR_RING_COLOR = androidx.compose.ui.graphics.Color(ANCHOR_RING)
        val BADGE_COLOR = androidx.compose.ui.graphics.Color(INK)
    }
}
