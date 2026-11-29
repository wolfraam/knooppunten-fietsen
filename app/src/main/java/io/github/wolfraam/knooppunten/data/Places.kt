package io.github.wolfraam.knooppunten.data

import java.text.Normalizer
import kotlin.math.cos

enum class PlaceKind(val label: String) {
    CITY("Stad"),
    TOWN("Plaats"),
    VILLAGE("Dorp"),
    HAMLET("Buurtschap"),
    /** Wijk van een stad of dorp ([Place.city]), zoals Lunetten in Utrecht. */
    DISTRICT("Wijk"),
}

/** Een plaats uit de meegeleverde lijst (assets/plaatsen.tsv, gemaakt door tools/generate_plaatsen.py). */
data class Place(
    val name: String,
    val kind: PlaceKind,
    val province: String,
    val lat: Double,
    val lon: Double,
    /** Andere namen, zoals 's-Gravenhage bij Den Haag. */
    val altNames: List<String> = emptyList(),
    /** Bij een wijk: de stad of het dorp waar hij bij hoort. */
    val city: String? = null,
) {
    /** "Stad", "Dorp", of bij een wijk "Wijk in Utrecht". */
    val kindLabel: String get() = if (kind == PlaceKind.DISTRICT && !city.isNullOrEmpty()) "Wijk in $city" else kind.label
}

/**
 * Zoekt plaatsen op naam. Hoofdletters, accenten, koppeltekens en apostroffen tellen
 * niet mee, en een zoekterm mag ook midden in de naam beginnen, zolang dat aan het
 * begin van een woord is ("bosch" vindt 's-Hertogenbosch niet, "hertogenbosch" wel).
 * Een wijk is ook te vinden met de stad ervoor of erachter, en met de woorden in een andere
 * volgorde: "amsterdam zuid", "zuid amsterdam" en "amsterdam oud zuid" vinden allemaal wat.
 */
class PlaceIndex(val places: List<Place>) {

    private val keys: List<String> = places.map { normalize(it.name) }
    // Een wijk is ook te vinden met de stad erachter of ervoor: "centrum utrecht", "utrecht centrum".
    private val altKeys: List<List<String>> = places.map { p ->
        val city = p.city?.takeIf { it.isNotEmpty() }
        (p.altNames + listOfNotNull(city?.let { "${p.name} $it" }, city?.let { "$it ${p.name}" })).map(::normalize)
    }
    /** De woorden van naam en stad, voor zoeken met de woorden in een andere volgorde. */
    private val words: List<List<String>> = places.map { p ->
        normalize(listOfNotNull(p.name, p.city).joinToString(" ")).split(' ')
    }

    /**
     * Beste treffers eerst: exacte naam, dan naam die met [query] begint, dan een woord
     * midden in de naam; per stap gaat de echte naam vóór een andere naam ("den bosch"
     * geeft eerst 's-Hertogenbosch, dan pas "Op den Bosch"). Daarbinnen steden vóór
     * dorpen vóór gehuchten vóór wijken en plaatsen dichter bij ([nearLat], [nearLon]) eerst.
     */
    fun search(query: String, nearLat: Double? = null, nearLon: Double? = null, limit: Int = 50): List<Place> {
        val q = normalize(query)
        if (q.isEmpty()) return emptyList()
        val queryWords = q.split(' ')
        val hits = ArrayList<Pair<Int, Int>>() // (index, matchniveau)
        for (i in places.indices) {
            val name = level(keys[i], q)?.let { 2 * it }
            val alt = altKeys[i].mapNotNull { level(it, q) }.minOrNull()?.let { 2 * it + 1 }
            val level = listOfNotNull(name, alt).minOrNull()
                ?: (2 * ALL_WORDS).takeIf { queryWords.size > 1 && allWordsMatch(queryWords, words[i]) }
            if (level != null) hits.add(i to level)
        }
        val cosLat = cos(Math.toRadians(nearLat ?: 52.0))
        fun dist2(p: Place): Double {
            if (nearLat == null || nearLon == null) return 0.0
            val dLat = p.lat - nearLat
            val dLon = (p.lon - nearLon) * cosLat
            return dLat * dLat + dLon * dLon
        }
        return hits
            .sortedWith(
                compareBy<Pair<Int, Int>>({ it.second }, { places[it.first].kind.ordinal })
                    .thenBy { dist2(places[it.first]) }
                    .thenBy { keys[it.first] }
            )
            .take(limit)
            .map { places[it.first] }
    }

    /** Elk zoekwoord is het begin van een ander woord van de plaats ("ams zuid oud" past op Oud-Zuid in Amsterdam). */
    private fun allWordsMatch(query: List<String>, words: List<String>): Boolean {
        val used = BooleanArray(words.size)
        // Langste zoekwoorden eerst, zodat "zuid" niet het woord inpikt dat "z" ook had gekund.
        for (w in query.sortedByDescending { it.length }) {
            val j = words.indices.firstOrNull { !used[it] && words[it].startsWith(w) } ?: return false
            used[j] = true
        }
        return true
    }

    private fun level(key: String, q: String): Int? = when {
        key == q -> EXACT
        key.startsWith(q) -> PREFIX
        key.contains(" $q") -> WORD
        else -> null
    }

    companion object {
        private const val EXACT = 0
        private const val PREFIX = 1
        private const val WORD = 2
        private const val ALL_WORDS = 3

        private val MARKS = Regex("\\p{Mn}+")
        private val SEPARATORS = Regex("[\\s\\-‐‑–/.,()]+")
        private val APOSTROPHES = Regex("['’‘`´]")

        /** "'s-Hertogenbosch" → "s hertogenbosch", "Nijkerk (Gld)" → "nijkerk gld". */
        fun normalize(s: String): String =
            Normalizer.normalize(s, Normalizer.Form.NFD)
                .replace(MARKS, "")
                .replace(APOSTROPHES, "")
                .lowercase()
                .replace(SEPARATORS, " ")
                .trim()

        /** Leest regels in het formaat van tools/generate_plaatsen.py; kapotte regels worden overgeslagen. */
        fun parse(lines: Sequence<String>): PlaceIndex {
            val places = lines.mapNotNull { line ->
                val f = line.split('\t')
                if (f.size < 5) return@mapNotNull null
                val kind = when (f[1]) {
                    "c" -> PlaceKind.CITY
                    "t" -> PlaceKind.TOWN
                    "v" -> PlaceKind.VILLAGE
                    "h" -> PlaceKind.HAMLET
                    "w" -> PlaceKind.DISTRICT
                    else -> return@mapNotNull null
                }
                val lat = f[3].toDoubleOrNull() ?: return@mapNotNull null
                val lon = f[4].toDoubleOrNull() ?: return@mapNotNull null
                val alts = f.getOrNull(5)?.split(';')?.filter { it.isNotBlank() }.orEmpty()
                val city = f.getOrNull(6)?.takeIf { it.isNotBlank() }
                Place(f[0], kind, f[2], lat, lon, alts, city)
            }.toList()
            return PlaceIndex(places)
        }
    }
}
