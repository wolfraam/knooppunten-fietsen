package io.github.wolfraam.knooppunten.navigation

import io.github.wolfraam.knooppunten.data.KnooppuntNetwork
import java.util.Locale
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/** Soorten gesproken meldingen; elk is apart aan of uit te zetten ([VoiceSettings]). */
enum class Announcement {
    /** Bij het begin en bij het passeren van een knooppunt: waar je nu heen moet. */
    NEXT_NODE,
    /**
     * Vooraf (op de afstanden uit [VoiceSettings.warnAtM]) het volgende knooppunt, welke kant je daar
     * op gaat en het knooppunt daarna; vlak voor het knooppunt nog eens welke kant op.
     */
    WARNING,
    /** Van de route af (één keer, en om de zoveel seconden waar de route ligt) en terug op de route. */
    OFF_ROUTE,
    /** De verkeerde kant op. */
    WRONG_WAY,
    /** Elke zoveel kilometer de resterende afstand. */
    DISTANCE,
    ARRIVAL,
}

/**
 * Welke meldingen hardop gezegd worden, om de hoeveel kilometer de resterende afstand (0 = nooit),
 * op hoeveel meter voor een knooppunt de vooraankondiging komt (één of meer afstanden), en om de
 * hoeveel seconden naast de route herhaald wordt waar de route ligt (0 = niet herhalen).
 */
data class VoiceSettings(
    val enabled: Set<Announcement> = Announcement.entries.toSet(),
    val distanceEveryKm: Int = 5,
    val warnAtM: Set<Int> = DEFAULT_WARN_AT_M,
    val offRouteRepeatS: Int = DEFAULT_OFF_ROUTE_REPEAT_S,
) {
    fun allows(a: Announcement): Boolean =
        a in enabled &&
            (a != Announcement.DISTANCE || distanceEveryKm > 0) &&
            (a != Announcement.WARNING || warnAtM.isNotEmpty())

    companion object {
        /** Keuzes voor [distanceEveryKm] in de instellingen: 1 t/m 10 km. */
        val DISTANCE_CHOICES = (1..10).toList()
        /** Keuzes voor [warnAtM] in de instellingen: elke 100 m van 100 t/m 1000 m. */
        val WARN_CHOICES = (100..1000 step 100).toList()
        val DEFAULT_WARN_AT_M = setOf(300, 1000)
        /** Keuzes voor [offRouteRepeatS] in de instellingen; 0 is niet herhalen. */
        val OFF_ROUTE_REPEAT_CHOICES = listOf(0, 15, 30, 60, 120)
        const val DEFAULT_OFF_ROUTE_REPEAT_S = 30
    }
}

/**
 * Bepaalt wat er hardop gezegd wordt tijdens het navigeren. Krijgt elke nieuwe toestand van de
 * navigatie en geeft de zin(nen) terug om uit te spreken, of niets. Zegt (zie [Announcement]):
 * - bij het begin waar je heen moet;
 * - vooraf (op elke afstand uit [VoiceSettings.warnAtM]) het volgende knooppunt, welke kant je daar
 *   op gaat ("daar linksaf naar 30") en het knooppunt daarna, en vlak ervoor nog eens welke kant op;
 * - bij het passeren van een knooppunt het nieuwe doel;
 * - van de route af (met waar de route ligt, en dat om de zoveel seconden opnieuw), terug op de
 *   route en verkeerd om. "Je bent van de route af" komt één keer: ga je vlak na het terugkomen
 *   weer van de route af, dan zegt hij niets nieuws;
 * - elke paar kilometer de resterende afstand;
 * - aankomst.
 * Uitgezette meldingen worden wel bijgehouden maar niet uitgesproken, zodat ze bij weer aanzetten
 * niet alsnog komen.
 */
class VoiceGuide(
    /** Monotone klok in milliseconden, voor het herhalen naast de route. */
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private var track: RouteTrack? = null
    private var greeted = false
    /** Index van het knooppunt waar we heen sturen. */
    private var target: Int? = null
    /**
     * Kleinste afstand (m) tot het doel tot nu toe: vooraankondigingen op deze afstand of verder zijn
     * gedaan of voorbij. Zo komt elke afstand hooguit één keer per knooppunt, niet door GPS-gewiebel
     * opnieuw, en niet alsnog als hij pas na het passeren in de instellingen wordt aangezet.
     */
    private var warnedDownTo = 0.0
    /** Vlak voor het doel al gezegd welke kant op (zelf, of in een vooraankondiging dichtbij). */
    private var cued = false
    private var offRoute = false
    /** Naast de route nadat je er al op was (dan is het straks "terug op de route"). */
    private var leftRoute = false
    /** Naast de route: wanneer ([clock]) en waar het laatst gezegd is waar de route ligt. */
    private var routeToldAt = 0L
    private var routeToldFrom: Fix? = null
    /**
     * "Je bent van de route af" is gezegd en je bent sindsdien niet [REARM_M] meter over de route
     * gefietst: wie dan weer van de route raakt, hoort dat niet opnieuw.
     */
    private var toldOffRoute = false
    /** Waar je (langs het traject) terug op de route kwam. */
    private var backAlong: Double? = null
    /** Stil van de route af (zie [toldOffRoute]) en nog niets over gezegd: dan ook stil terug. */
    private var quietlyOff = false
    private var wrongWay = false
    private var arrived = false
    private var remainingStep: Int? = null
    /** Meters per stap van [remainingStep]. */
    private var stepM = 0.0

    fun update(s: NavigateUiState, settings: VoiceSettings = VoiceSettings()): List<String> {
        val (kind, text) = decide(s, settings) ?: return emptyList()
        return if (settings.allows(kind)) listOf(text) else emptyList()
    }

    private fun decide(s: NavigateUiState, settings: VoiceSettings): Pair<Announcement, String>? {
        val track = s.track ?: return null
        if (track !== this.track) reset(track)
        val info = s.info ?: return null
        if (s.position == null || arrived) return null
        // Andere afstand tussen de meldingen ingesteld: opnieuw tellen, zonder meteen iets te zeggen.
        val wantedStep = settings.distanceEveryKm.coerceAtLeast(1) * 1000.0
        if (wantedStep != stepM) {
            stepM = wantedStep
            if (remainingStep != null) remainingStep = step(info.remainingDistance)
        }

        if (s.arrived) {
            arrived = true
            return Announcement.ARRIVAL to "Je bent er! Je hebt ${spokenDistance(s.riddenTotal)} gefietst."
        }

        val rejoin = s.rejoin
        if (!greeted) {
            greeted = true
            remainingStep = step(info.remainingDistance)
            return if (rejoin != null) {
                offRoute = true
                leftRoute = s.started
                target = info.next
                Announcement.OFF_ROUTE to whereIsTheRoute(s, rejoin)
            } else {
                Announcement.NEXT_NODE to aimAt(track, info, "Fiets naar")
            }
        }

        if (rejoin != null) {
            if (offRoute) return repeatWhere(s, rejoin, settings)?.also { quietlyOff = false }
            offRoute = true
            leftRoute = s.started
            wrongWay = false
            if (s.started && toldOffRoute) {
                // Net terug en nu weer ernaast (langs de rand van de route): niet opnieuw melden.
                quietlyOff = true
                routeToldAt = clock()
                routeToldFrom = s.position
                return null
            }
            val where = whereIsTheRoute(s, rejoin)
            if (s.started) toldOffRoute = true
            return Announcement.OFF_ROUTE to if (s.started) "Je bent van de route af. $where" else where
        }
        if (offRoute) {
            offRoute = false
            backAlong = s.along
            remainingStep = step(info.remainingDistance)
            if (quietlyOff) {
                quietlyOff = false
                return null
            }
            // Staat "van de route af" uit, dan in elk geval het doel noemen als dat aan staat.
            val kind = if (settings.allows(Announcement.OFF_ROUTE)) Announcement.OFF_ROUTE else Announcement.NEXT_NODE
            val (way, turnAround) = wayAlongRoute(s)
            // Al gezegd dat je om moet keren: niet meteen nog eens "keer om" voor de verkeerde kant op.
            if (turnAround) wrongWay = true
            val prefix = if (kind == Announcement.OFF_ROUTE) {
                (if (leftRoute) "Je bent terug op de route. " else "Je bent op de route. ") + way
            } else way
            return kind to aimAt(track, info, prefix)
        }

        val back = backAlong
        if (toldOffRoute && back != null && (s.along ?: back) - back >= REARM_M) {
            toldOffRoute = false
            backAlong = null
        }

        if (s.wrongWay) {
            if (wrongWay) return null
            wrongWay = true
            return Announcement.WRONG_WAY to "Keer om, je fietst de verkeerde kant op."
        }
        wrongWay = false

        val next = info.next ?: return null
        val current = target
        // Alleen vooruit: wat GPS-gewiebel vlak na een knooppunt mag het vorige niet terugbrengen.
        if (current == null || next > current) {
            val passed = current?.takeIf { next == it + 1 }?.let { track.knooppunten[it].ref }
            return Announcement.NEXT_NODE to
                if (passed != null) aimAt(track, info, "Knooppunt $passed. Nu naar")
                else aimAt(track, info, "Fiets naar")
        }
        if (next < current) return null

        // Meerdere afstanden tegelijk gepasseerd (GPS-sprong): één melding, voor de kleinste.
        val due = settings.warnAtM.filter { it < warnedDownTo && info.distanceToNext <= it }.minOrNull()
        warnedDownTo = minOf(warnedDownTo, info.distanceToNext)
        val ref = track.knooppunten[next].ref
        val turn = track.turnAt(next)
        if (due != null) {
            // Zo dichtbij zegt de vooraankondiging al welke kant op; vlak ervoor hoeft dat niet nog eens.
            if (info.distanceToNext <= CUE_COVERED_M) cued = true
            val afterRef = info.afterNext?.let { track.knooppunten[it].ref }
            val then = when {
                afterRef == null -> ", het eindpunt"
                turn != null -> ", daar ${turnPhrase(turn)} naar $afterRef"
                else -> ", daarna naar $afterRef"
            }
            return Announcement.WARNING to "Over ${spokenDistance(info.distanceToNext)} knooppunt $ref$then."
        }
        if (!cued && turn != null && info.distanceToNext <= CUE_M) {
            cued = true
            val way = turnPhrase(turn).let { if (it == TURN_AROUND) "keer je om" else it }
            return Announcement.WARNING to "Bij knooppunt $ref $way."
        }

        val nowStep = step(info.remainingDistance)
        val before = remainingStep
        remainingStep = nowStep
        if (before != null && nowStep < before && info.remainingDistance >= MIN_REMAINING_M) {
            // Normaal net onder een hele kilometer; na een GPS-sprong kan het minder zijn.
            val left = if (info.remainingDistance >= 950.0) "${(info.remainingDistance / 1000.0).roundToInt()} kilometer"
            else spokenDistance(info.remainingDistance)
            return Announcement.DISTANCE to "Nog $left."
        }
        return null
    }

    /**
     * Naast de route, elke [VoiceSettings.offRouteRepeatS] seconden opnieuw: waar de route ligt.
     * Wie (bijna) stilstaat hoort het niet steeds opnieuw; dat komt pas weer als je verder fietst.
     */
    private fun repeatWhere(s: NavigateUiState, rejoin: Rejoin, settings: VoiceSettings): Pair<Announcement, String>? {
        val every = settings.offRouteRepeatS
        if (every <= 0) return null
        val now = clock()
        if (now - routeToldAt < every * 1000L) return null
        val here = s.position ?: return null
        val before = routeToldFrom
        if (before != null &&
            KnooppuntNetwork.distance(before.lat, before.lon, here.lat, here.lon) < max(MIN_MOVED_M, here.accuracy)
        ) return null
        return Announcement.OFF_ROUTE to whereIsTheRoute(s, rejoin)
    }

    /**
     * "De route ligt 300 meter rechtsvoor je." (of, nog niet begonnen, het begin van de route),
     * en onthoudt wanneer en waar dat gezegd is. Zonder koers (stilstaand) met windrichting.
     */
    private fun whereIsTheRoute(s: NavigateUiState, r: Rejoin): String {
        val here = s.position
        routeToldAt = clock()
        routeToldFrom = here
        val what = if (!s.started && r.along <= 0.0) "Het begin van de route" else "De route"
        val distance = spokenDistance(r.distance)
        if (here == null) return "$what ligt $distance hiervandaan."
        val toRoute = RouteTrack.bearing(here.lat, here.lon, r.lat, r.lon)
        val heading = s.gpsHeading
        val direction = if (heading != null) relativeDirection(toRoute - heading) else compassDirection(toRoute)
        return "$what ligt $distance $direction."
    }

    /**
     * Net (terug) op de route: welke kant je op moet, zodat je dat ook zonder scherm weet. Vergelijkt
     * je koers met de richting van de route ter plekke: "Sla hier linksaf, naar", "Fiets rechtdoor
     * naar", "Keer om, naar" (dan is het tweede deel true). Stilstaand met windrichting ("Fiets in
     * noordelijke richting naar"); zonder routerichting gewoon "Fiets naar".
     */
    private fun wayAlongRoute(s: NavigateUiState): Pair<String, Boolean> {
        val route = s.routeHeading ?: return "Fiets naar" to false
        val heading = s.gpsHeading ?: return "Fiets in ${compassAdjective(route)} richting naar" to false
        // -180..180, positief is rechts.
        val turn = ((route - heading) % 360f + 540f) % 360f - 180f
        val side = if (turn > 0) "rechtsaf" else "linksaf"
        val a = kotlin.math.abs(turn)
        return when {
            a <= STRAIGHT_DEG -> "Fiets rechtdoor naar" to false
            a <= OBLIQUE_DEG -> "Ga hier schuin $side, naar" to false
            a <= TURN_DEG -> "Sla hier $side, naar" to false
            else -> "Keer om, naar" to true
        }
    }

    /** "<prefix> knooppunt 42, 1,2 kilometer." en onthoudt dat knooppunt als doel. */
    private fun aimAt(track: RouteTrack, info: NavInfo, prefix: String): String {
        val next = info.next ?: return "Je bent er bijna."
        target = next
        cued = false
        // Vooraankondigingen die meteen zouden volgen zeggen niets nieuws: die vervallen.
        warnedDownTo = info.distanceToNext - WARN_MARGIN_M
        val ref = track.knooppunten[next].ref
        return "$prefix knooppunt $ref, ${spokenDistance(info.distanceToNext)}."
    }

    private fun reset(track: RouteTrack) {
        this.track = track
        greeted = false
        target = null
        warnedDownTo = 0.0
        offRoute = false
        leftRoute = false
        routeToldAt = 0L
        routeToldFrom = null
        toldOffRoute = false
        backAlong = null
        quietlyOff = false
        cued = false
        wrongWay = false
        arrived = false
        remainingStep = null
    }

    private fun step(remaining: Double): Int = floor(remaining / stepM).toInt()

    companion object {
        /**
         * Een vooraankondiging vervalt als het knooppunt bij het noemen van het nieuwe doel minder
         * dan zoveel meter verder was dan haar afstand.
         */
        const val WARN_MARGIN_M = 100.0
        /** Zo dicht bij het eind is de resterende afstand niet meer de moeite. */
        const val MIN_REMAINING_M = 200.0
        /** Minder dan zoveel meter verplaatst sinds de vorige keer: niet opnieuw zeggen waar de route ligt. */
        const val MIN_MOVED_M = 25.0
        /** Zoveel meter over de route na het terugkomen, en "Je bent van de route af" mag weer. */
        const val REARM_M = 150.0
        /** Zo dicht bij een knooppunt nog eens welke kant je daar op gaat ("Bij knooppunt 20 linksaf."). */
        const val CUE_M = 60.0
        /** Een vooraankondiging zo dicht bij het knooppunt maakt dat laatste zinnetje overbodig. */
        const val CUE_COVERED_M = 150.0
        /** Terug op de route: tot zoveel graden verschil tussen koers en route is het rechtdoor, schuin, af; verder omkeren. */
        const val STRAIGHT_DEG = 25f
        const val OBLIQUE_DEG = 65f
        const val TURN_DEG = 125f
    }
}

private const val TURN_AROUND = "omkeren"

/**
 * Welke kant je op gaat bij een bocht van [turn] graden (positief naar rechts): "rechtdoor",
 * "schuin linksaf", "rechtsaf", "scherp linksaf" of "omkeren".
 */
fun turnPhrase(turn: Float): String {
    val side = if (turn > 0) "rechtsaf" else "linksaf"
    val a = kotlin.math.abs(turn)
    return when {
        a <= VoiceGuide.STRAIGHT_DEG -> "rechtdoor"
        a <= VoiceGuide.OBLIQUE_DEG -> "schuin $side"
        a <= VoiceGuide.TURN_DEG -> side
        a <= SHARP_DEG -> "scherp $side"
        else -> TURN_AROUND
    }
}

/** Bij een knooppunt: tot zoveel graden is het een scherpe bocht, verder omkeren. */
private const val SHARP_DEG = 160f

/** Bijvoeglijke windrichting voor een koers in graden vanaf noord: "noordoostelijke". */
fun compassAdjective(bearing: Float): String {
    val sector = Math.floorMod(Math.round(bearing / 45f), 8)
    return listOf(
        "noordelijke", "noordoostelijke", "oostelijke", "zuidoostelijke",
        "zuidelijke", "zuidwestelijke", "westelijke", "noordwestelijke",
    )[sector]
}

/** Richting ten opzichte van de rijrichting, [degrees] met de klok mee vanaf recht vooruit. */
fun relativeDirection(degrees: Float): String {
    val sector = Math.floorMod(Math.round(degrees / 45f), 8)
    return listOf(
        "recht voor je", "rechtsvoor je", "rechts van je", "rechtsachter je",
        "achter je", "linksachter je", "links van je", "linksvoor je",
    )[sector]
}

/** Windrichting voor een koers in graden vanaf noord: "ten noordoosten van je". */
fun compassDirection(bearing: Float): String {
    val sector = Math.floorMod(Math.round(bearing / 45f), 8)
    val name = listOf("noorden", "noordoosten", "oosten", "zuidoosten", "zuiden", "zuidwesten", "westen", "noordwesten")[sector]
    return "ten $name van je"
}

private val DUTCH = Locale.forLanguageTag("nl-NL")

/** Afstand om uit te spreken: "50 meter", "350 meter", "1,2 kilometer", "2 kilometer", "23 kilometer". */
fun spokenDistance(meters: Double): String {
    if (meters < 950.0) return "${max(50, (meters / 50.0).roundToInt() * 50)} meter"
    if (meters >= 9_950.0) return "${(meters / 1000.0).roundToInt()} kilometer"
    val tenths = (meters / 100.0).roundToInt()
    return if (tenths % 10 == 0) "${tenths / 10} kilometer" else String.format(DUTCH, "%.1f kilometer", tenths / 10.0)
}
