package nl.fietsknooppunt.navigation

import java.util.Locale
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/** Soorten gesproken meldingen; elk is apart aan of uit te zetten ([VoiceSettings]). */
enum class Announcement {
    /** Bij het begin en bij het passeren van een knooppunt: waar je nu heen moet. */
    NEXT_NODE,
    /** Vooraf (op de afstanden uit [VoiceSettings.warnAtM]) het volgende knooppunt en het knooppunt daarna. */
    WARNING,
    /** Van de route af en terug op de route. */
    OFF_ROUTE,
    /** De verkeerde kant op. */
    WRONG_WAY,
    /** Elke zoveel kilometer de resterende afstand. */
    DISTANCE,
    ARRIVAL,
}

/**
 * Welke meldingen hardop gezegd worden, om de hoeveel kilometer de resterende afstand (0 = nooit),
 * en op hoeveel meter voor een knooppunt de vooraankondiging komt (één of meer afstanden).
 */
data class VoiceSettings(
    val enabled: Set<Announcement> = Announcement.entries.toSet(),
    val distanceEveryKm: Int = 5,
    val warnAtM: Set<Int> = DEFAULT_WARN_AT_M,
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
    }
}

/**
 * Bepaalt wat er hardop gezegd wordt tijdens het navigeren. Krijgt elke nieuwe toestand van de
 * navigatie en geeft de zin(nen) terug om uit te spreken, of niets. Zegt (zie [Announcement]):
 * - bij het begin waar je heen moet;
 * - vooraf (op elke afstand uit [VoiceSettings.warnAtM]) het volgende knooppunt en het knooppunt daarna;
 * - bij het passeren van een knooppunt het nieuwe doel;
 * - van de route af, terug op de route en verkeerd om;
 * - elke paar kilometer de resterende afstand;
 * - aankomst.
 * Uitgezette meldingen worden wel bijgehouden maar niet uitgesproken, zodat ze bij weer aanzetten
 * niet alsnog komen.
 */
class VoiceGuide {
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
    private var offRoute = false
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
            return Announcement.ARRIVAL to "Je bent er! Je hebt ${spokenDistance(s.ridden)} gefietst."
        }

        val rejoin = s.rejoin
        if (!greeted) {
            greeted = true
            remainingStep = step(info.remainingDistance)
            return if (rejoin != null) {
                offRoute = true
                target = info.next
                Announcement.OFF_ROUTE to
                    if (rejoin.along <= 0.0) "Fiets naar het begin van de route, ${spokenDistance(rejoin.distance)}."
                    else "Fiets naar de route, ${spokenDistance(rejoin.distance)}."
            } else {
                Announcement.NEXT_NODE to aimAt(track, info, "Fiets naar")
            }
        }

        if (rejoin != null) {
            if (offRoute) return null
            offRoute = true
            wrongWay = false
            return Announcement.OFF_ROUTE to
                if (s.started) "Je bent van de route af. Ga terug naar de route, ${spokenDistance(rejoin.distance)}."
                else "Fiets naar de route, ${spokenDistance(rejoin.distance)}."
        }
        if (offRoute) {
            offRoute = false
            remainingStep = step(info.remainingDistance)
            // Staat "van de route af" uit, dan in elk geval het doel noemen als dat aan staat.
            val kind = if (settings.allows(Announcement.OFF_ROUTE)) Announcement.OFF_ROUTE else Announcement.NEXT_NODE
            val prefix = if (kind == Announcement.OFF_ROUTE) "Je bent op de route. Fiets naar" else "Fiets naar"
            return kind to aimAt(track, info, prefix)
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
        if (due != null) {
            val ref = track.knooppunten[next].ref
            val then = info.afterNext?.let { ", daarna naar ${track.knooppunten[it].ref}" } ?: ", het eindpunt"
            return Announcement.WARNING to "Over ${spokenDistance(info.distanceToNext)} knooppunt $ref$then."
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

    /** "<prefix> knooppunt 42, 1,2 kilometer." en onthoudt dat knooppunt als doel. */
    private fun aimAt(track: RouteTrack, info: NavInfo, prefix: String): String {
        val next = info.next ?: return "Je bent er bijna."
        target = next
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
    }
}

private val DUTCH = Locale.forLanguageTag("nl-NL")

/** Afstand om uit te spreken: "50 meter", "350 meter", "1,2 kilometer", "2 kilometer", "23 kilometer". */
fun spokenDistance(meters: Double): String {
    if (meters < 950.0) return "${max(50, (meters / 50.0).roundToInt() * 50)} meter"
    if (meters >= 9_950.0) return "${(meters / 1000.0).roundToInt()} kilometer"
    val tenths = (meters / 100.0).roundToInt()
    return if (tenths % 10 == 0) "${tenths / 10} kilometer" else String.format(DUTCH, "%.1f kilometer", tenths / 10.0)
}
