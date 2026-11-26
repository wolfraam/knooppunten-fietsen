package nl.fietsknooppunt.navigation

import java.util.Locale
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/** Soorten gesproken meldingen; elk is apart aan of uit te zetten ([VoiceSettings]). */
enum class Announcement {
    /** Bij het begin en bij het passeren van een knooppunt: waar je nu heen moet. */
    NEXT_NODE,
    /** Vooraf ([VoiceGuide.WARN_M] meter) het volgende knooppunt en het knooppunt daarna. */
    WARNING,
    /** Van de route af en terug op de route. */
    OFF_ROUTE,
    /** De verkeerde kant op. */
    WRONG_WAY,
    /** Elke zoveel kilometer de resterende afstand. */
    DISTANCE,
    ARRIVAL,
}

/** Welke meldingen hardop gezegd worden, en om de hoeveel kilometer de resterende afstand (0 = nooit). */
data class VoiceSettings(
    val enabled: Set<Announcement> = Announcement.entries.toSet(),
    val distanceEveryKm: Int = 5,
) {
    fun allows(a: Announcement): Boolean =
        a in enabled && (a != Announcement.DISTANCE || distanceEveryKm > 0)

    companion object {
        /** Keuzes voor [distanceEveryKm] in de instellingen. */
        val DISTANCE_CHOICES = listOf(1, 2, 5, 10)
    }
}

/**
 * Bepaalt wat er hardop gezegd wordt tijdens het navigeren. Krijgt elke nieuwe toestand van de
 * navigatie en geeft de zin(nen) terug om uit te spreken, of niets. Zegt (zie [Announcement]):
 * - bij het begin waar je heen moet;
 * - vooraf ([WARN_M] meter) het volgende knooppunt en het knooppunt daarna;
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
    /** Het doel is al vooraf aangekondigd. */
    private var warned = false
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

        if (!warned && info.distanceToNext <= WARN_M) {
            warned = true
            val ref = track.knooppunten[next].ref
            val then = info.afterNext?.let { ", daarna naar ${track.knooppunten[it].ref}" } ?: ", het eindpunt"
            return Announcement.WARNING to "Over ${spokenDistance(info.distanceToNext)} knooppunt $ref$then."
        }

        val nowStep = step(info.remainingDistance)
        val before = remainingStep
        remainingStep = nowStep
        if (before != null && nowStep < before && info.remainingDistance >= 1_000.0) {
            return Announcement.DISTANCE to "Nog ${(info.remainingDistance / 1000.0).roundToInt()} kilometer."
        }
        return null
    }

    /** "<prefix> knooppunt 42, 1,2 kilometer." en onthoudt dat knooppunt als doel. */
    private fun aimAt(track: RouteTrack, info: NavInfo, prefix: String): String {
        val next = info.next ?: return "Je bent er bijna."
        target = next
        // Al dichtbij: de vooraankondiging zou meteen volgen en niets nieuws zeggen.
        warned = info.distanceToNext <= WARN_M + 100.0
        val ref = track.knooppunten[next].ref
        return "$prefix knooppunt $ref, ${spokenDistance(info.distanceToNext)}."
    }

    private fun reset(track: RouteTrack) {
        this.track = track
        greeted = false
        target = null
        warned = false
        offRoute = false
        wrongWay = false
        arrived = false
        remainingStep = null
    }

    private fun step(remaining: Double): Int = floor(remaining / stepM).toInt()

    companion object {
        /** Zo ver vooraf wordt het volgende knooppunt aangekondigd. */
        const val WARN_M = 300.0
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
