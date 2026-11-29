package io.github.wolfraam.knooppunten.ui.navigate

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import io.github.wolfraam.knooppunten.data.KnooppuntNetwork
import io.github.wolfraam.knooppunten.navigation.Fix
import io.github.wolfraam.knooppunten.navigation.Rejoin
import io.github.wolfraam.knooppunten.navigation.RouteTrack
import io.github.wolfraam.knooppunten.ui.map.NetworkLayers
import io.github.wolfraam.knooppunten.ui.map.PDOK_BOLD_FONT
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.coalesce
import org.maplibre.android.style.expressions.Expression.eq
import org.maplibre.android.style.expressions.Expression.exponential
import org.maplibre.android.style.expressions.Expression.geometryType
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.has
import org.maplibre.android.style.expressions.Expression.interpolate
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.product
import org.maplibre.android.style.expressions.Expression.stop
import org.maplibre.android.style.expressions.Expression.switchCase
import org.maplibre.android.style.expressions.Expression.zoom
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circlePitchAlignment
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconRotate
import org.maplibre.android.style.layers.PropertyFactory.iconRotationAlignment
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineDasharray
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.symbolPlacement
import org.maplibre.android.style.layers.PropertyFactory.symbolSpacing
import org.maplibre.android.style.layers.PropertyFactory.textAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.PropertyFactory.visibility
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import kotlin.math.abs
import kotlin.math.cos

/**
 * Tekent tijdens het navigeren het traject (gereden deel grijs, de rest groen), de knooppunten
 * van de route (het volgende als knooppuntbordje: wit met groene rand en groen nummer) en de eigen positie als pijl in de rijrichting, als lagen
 * boven op de vectorkaart. Daaronder het overige knooppuntennetwerk, op elk zoomniveau zoals op het
 * bewerkscherm (zie [NetworkLayers]); de knooppunten daarvan wit met nummer vanaf
 * [NetworkLayers.MIN_ZOOM_NETWORK]. MapLibre houdt teksten vanzelf rechtop als de kaart meedraait.
 */
class NavigationLayers(
    private val style: Style,
    private var track: RouteTrack,
    network: KnooppuntNetwork,
    private val density: Float,
    private val densityDpi: Int,
) {
    /** Overzicht en netwerk rond het beeld, onder alle andere lagen. */
    private val background = NetworkLayers(style, network, "nav")
    private var routeIds = track.knooppunten.mapTo(HashSet()) { it.id }
    private val netNodeSource = GeoJsonSource(NET_NODES)
    private val routeSource = GeoJsonSource(ROUTE)
    private val nodeSource = GeoJsonSource(NODES)
    private val positionSource = GeoJsonSource(POSITION)
    private val rejoinSource = GeoJsonSource(REJOIN)
    // Het hele traject, één keer gezet (en opnieuw als de route verandert): zo blijven de richtingspijltjes op hun plek staan.
    private val directionSource = GeoJsonSource(DIRECTION, wholeTrack(track))

    // Alleen opnieuw opbouwen wat echt veranderd is: het traject is de duurste bron.
    private var routeDrawn = false
    private var drawnAlong: Double? = null
    private var drawnNodes: Pair<Boolean, Int?>? = null
    private var directionShown: Boolean? = null
    private val directionLayer: SymbolLayer

    init {
        style.addSource(netNodeSource)
        style.addSource(routeSource)
        style.addSource(nodeSource)
        style.addSource(positionSource)
        style.addSource(rejoinSource)
        style.addSource(directionSource)
        style.addImage(ARROW, arrowBitmap())
        style.addImage(DOT, dotBitmap())
        style.addImage(CHEVRON, chevronBitmap())

        val done = eq(get(DONE), literal(true))
        val todo = eq(get(DONE), literal(false))
        style.addLayer(routeLine("route-done-rand", WHITE, 10f).withFilter(done))
        style.addLayer(routeLine("route-done", GREY, 5f).withFilter(done))
        // Het komende deel boven het gereden deel: bij heen-en-terug over dezelfde weg telt wat nog komt.
        style.addLayer(routeLine("route-todo-rand", WHITE, 10f).withFilter(todo))
        style.addLayer(routeLine("route-todo", GREEN, 6f).withFilter(todo))
        // Pijltjes op de lijn in de richting van de route: zo zie je ook op de kaart welke kant je op moet.
        // Alleen nodig als je er niet al goed op rijdt; zie [update].
        directionLayer = SymbolLayer("route-richting", DIRECTION).withProperties(
                symbolPlacement(Property.SYMBOL_PLACEMENT_LINE),
                symbolSpacing(CHEVRON_SPACING_DP),
                iconImage(CHEVRON),
                iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                iconAllowOverlap(true),
                iconIgnorePlacement(true),
            )
        style.addLayer(directionLayer)

        // Knooppunten naast de route: wit, boven de routelijn maar onder de knooppunten van de route.
        style.addLayer(
            CircleLayer("netwerk-knooppunt", NET_NODES).withProperties(
                circleRadius(12f),
                circleColor(WHITE),
                circleStrokeColor(NetworkLayers.NODE_BORDER),
                circleStrokeWidth(2f),
            ).apply { minZoom = NetworkLayers.MIN_ZOOM_NETWORK.toFloat() },
        )
        style.addLayer(
            SymbolLayer("netwerk-knooppunt-nummer", NET_NODES).withProperties(
                textField(get(REF)),
                textFont(arrayOf(PDOK_BOLD_FONT)),
                textSize(11f),
                textColor(INK),
                textAllowOverlap(true),
                textIgnorePlacement(true),
            ).apply { minZoom = NetworkLayers.MIN_ZOOM_NETWORK.toFloat() },
        )

        // Naast de route: stippellijn hemelsbreed naar het terugkeerpunt, met een stip op de route.
        style.addLayer(
            LineLayer("terug-lijn", REJOIN).withFilter(eq(geometryType(), literal("LineString"))).withProperties(
                lineColor(ORANGE),
                lineWidth(4f),
                lineCap(Property.LINE_CAP_BUTT),
                lineDasharray(arrayOf(1.5f, 1.2f)),
            ),
        )
        style.addLayer(
            CircleLayer("terug-punt", REJOIN).withFilter(eq(geometryType(), literal("Point"))).withProperties(
                circleRadius(7f),
                circleColor(ORANGE),
                circleStrokeColor(WHITE),
                circleStrokeWidth(2.5f),
            ),
        )

        // Eerst de gepasseerde knooppunten, dan de komende, het volgende bovenop.
        addNodeLayers(PASSED, radius = 10f, color = GREY, textSize = 10f)
        addNodeLayers(UPCOMING, radius = 14f, color = GREEN, textSize = 13f)
        style.addLayer(
            CircleLayer("knooppunt-next-gloed", NODES)
                .withFilter(eq(get(STATE), literal(NEXT)))
                .withProperties(circleRadius(21f), circleColor(NEXT_NODE_GLOW)),
        )
        addNodeLayers(NEXT, radius = 14f, color = WHITE, textSize = 13f, strokeColor = GREEN, strokeWidth = 3f, textColor = GREEN)

        // Nauwkeurigheidscirkel in meters: straal in pixels verdubbelt met elk zoomniveau.
        style.addLayer(
            CircleLayer("positie-nauwkeurigheid", POSITION)
                .withProperties(
                    circleRadius(
                        interpolate(
                            exponential(2), zoom(),
                            stop(0, get(RADIUS_Z0)),
                            stop(22, product(get(RADIUS_Z0), literal(1 shl 22))),
                        ),
                    ),
                    circleColor(ACCURACY),
                    circlePitchAlignment(Property.CIRCLE_PITCH_ALIGNMENT_MAP),
                ),
        )
        style.addLayer(
            SymbolLayer("positie", POSITION).withProperties(
                iconImage(switchCase(has(HEADING), literal(ARROW), literal(DOT))),
                // Koers is t.o.v. het noorden: draaien met de kaart mee.
                iconRotate(coalesce(get(HEADING), literal(0f))),
                iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                iconAllowOverlap(true),
                iconIgnorePlacement(true),
            ),
        )
        update(along = null, position = null, heading = null, next = null, rejoin = null, showDirection = true)
    }

    private fun routeLine(id: String, color: Int, width: Float) = LineLayer(id, ROUTE).withProperties(
        lineColor(color),
        lineWidth(width),
        lineCap(Property.LINE_CAP_ROUND),
        lineJoin(Property.LINE_JOIN_ROUND),
    )

    private fun addNodeLayers(
        state: String,
        radius: Float,
        color: Int,
        textSize: Float,
        strokeColor: Int = WHITE,
        strokeWidth: Float = 2f,
        textColor: Int = WHITE,
    ) {
        val filter = eq(get(STATE), literal(state))
        style.addLayer(
            CircleLayer("knooppunt-$state", NODES).withFilter(filter).withProperties(
                circleRadius(radius),
                circleColor(color),
                circleStrokeColor(strokeColor),
                circleStrokeWidth(strokeWidth),
            ),
        )
        style.addLayer(
            SymbolLayer("knooppunt-$state-nummer", NODES).withFilter(filter).withProperties(
                textField(get(REF)),
                textFont(arrayOf(PDOK_BOLD_FONT)),
                textSize(textSize),
                textColor(textColor),
                textAllowOverlap(true),
                textIgnorePlacement(true),
            ),
        )
    }

    /**
     * Route aangepast tijdens het navigeren: vanaf nu dit traject. De volgende [update] tekent het
     * helemaal opnieuw.
     */
    fun setTrack(new: RouteTrack) {
        if (new === track) return
        track = new
        routeIds = new.knooppunten.mapTo(HashSet()) { it.id }
        directionSource.setGeoJson(wholeTrack(new))
        routeDrawn = false
        drawnNodes = null
        drawNetNodes()
    }

    private fun wholeTrack(t: RouteTrack): Feature = Feature.fromGeometry(
        LineString.fromLngLats((0 until t.vertexCount).map { Point.fromLngLat(t.lon(it), t.lat(it)) }),
    )

    /** Laadt het netwerk rond het beeld als dat nodig is; zie [NetworkLayers.updateWindow]. */
    fun updateWindow(view: LatLngBounds, zoom: Double) {
        if (background.updateWindow(view, zoom)) drawNetNodes()
    }

    /** De knooppunten van het netwerk rond het beeld die niet in de route zitten. */
    private fun drawNetNodes() {
        val features = background.windowNodes.filter { it.id !in routeIds }.map { k ->
            Feature.fromGeometry(Point.fromLngLat(k.lon, k.lat)).apply { addStringProperty(REF, k.ref) }
        }
        netNodeSource.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    /**
     * Werkt de lagen bij. [along] is de afstand langs het traject (null zolang er geen positie is),
     * [heading] de rijrichting vanaf noord (null: stip in plaats van pijl), [next] het volgende knooppunt,
     * [rejoin] het terugkeerpunt als je naast de route zit. [showDirection]: de richtingspijltjes op de
     * route tonen (niet nodig als je al de goede kant op over de route rijdt).
     */
    fun update(along: Double?, position: Fix?, heading: Float?, next: Int?, rejoin: Rejoin?, showDirection: Boolean) {
        if (showDirection != directionShown) {
            directionLayer.setProperties(visibility(if (showDirection) Property.VISIBLE else Property.NONE))
            directionShown = showDirection
        }
        val last = drawnAlong
        val routeChanged = !routeDrawn || (along == null) != (last == null) ||
            (along != null && last != null && abs(along - last) >= ROUTE_STEP_M)
        if (routeChanged) {
            routeSource.setGeoJson(routeFeatures(along))
            drawnAlong = along
            routeDrawn = true
        }
        val nodes = (along != null) to next
        if (nodes != drawnNodes) {
            nodeSource.setGeoJson(nodeFeatures(along != null, next))
            drawnNodes = nodes
        }
        positionSource.setGeoJson(positionFeatures(position, heading))
        rejoinSource.setGeoJson(rejoinFeatures(position, rejoin))
    }

    private fun rejoinFeatures(fix: Fix?, rejoin: Rejoin?): FeatureCollection {
        if (fix == null || rejoin == null) return FeatureCollection.fromFeatures(emptyList())
        val target = Point.fromLngLat(rejoin.lon, rejoin.lat)
        return FeatureCollection.fromFeatures(
            listOf(
                Feature.fromGeometry(LineString.fromLngLats(listOf(Point.fromLngLat(fix.lon, fix.lat), target))),
                Feature.fromGeometry(target),
            ),
        )
    }

    private fun routeFeatures(along: Double?): FeatureCollection {
        val s = along ?: 0.0
        val split = track.vertexBefore(s)
        val (sLat, sLon) = track.pointAt(s)
        val features = ArrayList<Feature>(2)
        if (along != null && s > 0.0) {
            val done = ArrayList<Point>(split + 2)
            for (i in 0..split) done += Point.fromLngLat(track.lon(i), track.lat(i))
            done += Point.fromLngLat(sLon, sLat)
            features += lineFeature(done, done = true)
        }
        val todo = ArrayList<Point>(track.vertexCount - split + 1)
        todo += Point.fromLngLat(sLon, sLat)
        for (i in split + 1 until track.vertexCount) todo += Point.fromLngLat(track.lon(i), track.lat(i))
        if (todo.size >= 2) features += lineFeature(todo, done = false)
        return FeatureCollection.fromFeatures(features)
    }

    private fun lineFeature(points: List<Point>, done: Boolean) =
        Feature.fromGeometry(LineString.fromLngLats(points)).apply { addBooleanProperty(DONE, done) }

    private fun nodeFeatures(hasPosition: Boolean, next: Int?): FeatureCollection {
        val nodes = track.knooppunten
        val passedUntil = if (!hasPosition) 0 else next ?: nodes.size
        // Van ver naar dichtbij, zodat bij overlap het eerstvolgende knooppunt bovenop ligt.
        val features = nodes.indices.reversed().map { i ->
            val k = nodes[i]
            Feature.fromGeometry(Point.fromLngLat(k.lon, k.lat)).apply {
                addStringProperty(REF, k.ref)
                addStringProperty(
                    STATE,
                    when {
                        i == next -> NEXT
                        i < passedUntil -> PASSED
                        else -> UPCOMING
                    },
                )
            }
        }
        return FeatureCollection.fromFeatures(features)
    }

    private fun positionFeatures(fix: Fix?, heading: Float?): FeatureCollection {
        fix ?: return FeatureCollection.fromFeatures(emptyList())
        val feature = Feature.fromGeometry(Point.fromLngLat(fix.lon, fix.lat)).apply {
            heading?.let { addNumberProperty(HEADING, it) }
            // Meters per pixel op zoom 0 (tegels van 512 px): straal daar, de rest volgt uit de zoom.
            val metersPerPixelZ0 = EARTH_CIRCUMFERENCE * cos(Math.toRadians(fix.lat)) / 512.0
            addNumberProperty(RADIUS_Z0, if (fix.accuracy > 0) fix.accuracy / metersPerPixelZ0 else 0.0)
        }
        return FeatureCollection.fromFeature(feature)
    }

    private fun dp(v: Float) = v * density

    private fun newBitmap(sizeDp: Float): Bitmap =
        Bitmap.createBitmap(dp(sizeDp).toInt(), dp(sizeDp).toInt(), Bitmap.Config.ARGB_8888).apply {
            // MapLibre leidt de schaal af uit de dichtheid van de bitmap.
            density = densityDpi
        }

    private fun arrowBitmap(): Bitmap {
        val bitmap = newBitmap(34f)
        val c = bitmap.width / 2f
        val arrow = Path().apply {
            moveTo(0f, -dp(15f))
            lineTo(dp(11f), dp(12f))
            lineTo(0f, dp(6f))
            lineTo(-dp(11f), dp(12f))
            close()
            offset(c, c)
        }
        val canvas = Canvas(bitmap)
        canvas.drawPath(arrow, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = WHITE
            strokeWidth = dp(3f)
            strokeJoin = Paint.Join.ROUND
        })
        canvas.drawPath(arrow, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BLUE })
        return bitmap
    }

    /**
     * Witte pijlpunt met donkergroene rand, naar rechts: MapLibre legt de rechterkant langs de
     * looprichting van de lijn. Door de rand ook zichtbaar op de witte rand van de lijn.
     */
    private fun chevronBitmap(): Bitmap {
        val bitmap = newBitmap(20f)
        val c = bitmap.width / 2f
        val head = Path().apply {
            moveTo(c + dp(5.5f), c)
            lineTo(c - dp(5f), c - dp(6f))
            lineTo(c - dp(2f), c)
            lineTo(c - dp(5f), c + dp(6f))
            close()
        }
        val canvas = Canvas(bitmap)
        canvas.drawPath(head, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = DARK_GREEN
            strokeWidth = dp(3f)
            strokeJoin = Paint.Join.ROUND
        })
        canvas.drawPath(head, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WHITE })
        return bitmap
    }

    private fun dotBitmap(): Bitmap {
        val bitmap = newBitmap(22f)
        val c = bitmap.width / 2f
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = 0x40000000
        canvas.drawCircle(c, c, dp(11f), paint)
        paint.color = WHITE
        canvas.drawCircle(c, c, dp(10f), paint)
        paint.color = BLUE
        canvas.drawCircle(c, c, dp(7f), paint)
        return bitmap
    }

    private companion object {
        const val ROUTE = "nav-route"
        const val NODES = "nav-knooppunten"
        const val NET_NODES = "nav-netwerk-knooppunten"
        const val POSITION = "nav-positie"
        const val REJOIN = "nav-terug"
        const val DIRECTION = "nav-richting-lijn"
        const val ARROW = "nav-pijl"
        const val DOT = "nav-stip"
        const val CHEVRON = "nav-richting"
        /** Afstand tussen de richtingspijltjes op de route. */
        const val CHEVRON_SPACING_DP = 90f

        const val DONE = "gereden"
        const val STATE = "status"
        const val REF = "ref"
        const val HEADING = "koers"
        const val RADIUS_Z0 = "straal_z0"

        const val PASSED = "gepasseerd"
        const val UPCOMING = "komend"
        const val NEXT = "volgend"

        /** Het traject pas opnieuw opbouwen na zoveel meter voortgang. */
        const val ROUTE_STEP_M = 1.0
        const val EARTH_CIRCUMFERENCE = 40_075_016.686

        const val GREEN = 0xFF1E7348.toInt()
        const val DARK_GREEN = 0xFF124A2E.toInt()
        const val GREY = 0xFF9AA59F.toInt()
        const val ORANGE = 0xFFC2410C.toInt()
        const val ORANGE_GLOW = 0x55C2410C
        /** Gloed rond het volgende knooppunt (wit bordje met groene rand). */
        const val NEXT_NODE_GLOW = 0x551E7348
        const val BLUE = 0xFF1A73E8.toInt()
        const val WHITE = 0xFFFFFFFF.toInt()
        const val INK = 0xFF17211B.toInt()
        const val ACCURACY = 0x221A73E8
    }
}
