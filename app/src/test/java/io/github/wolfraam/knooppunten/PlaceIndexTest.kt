package io.github.wolfraam.knooppunten

import io.github.wolfraam.knooppunten.data.Place
import io.github.wolfraam.knooppunten.data.PlaceIndex
import io.github.wolfraam.knooppunten.data.PlaceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceIndexTest {
    private val index = PlaceIndex.parse(
        sequenceOf(
            "'s-Hertogenbosch\tc\tNoord-Brabant\t51.68858\t5.30285\tDen Bosch",
            "Den Haag\tc\tZuid-Holland\t52.07983\t4.31130\t's-Gravenhage",
            "Amerongen\tv\tUtrecht\t52.00250\t5.46040\t",
            "Amersfoort\tc\tUtrecht\t52.15595\t5.38926\t",
            "Den Ham\tv\tOverijssel\t52.46520\t6.49790\t",
            "Den Ham\th\tGroningen\t53.30660\t6.48450\t",
            "Alphen aan den Rijn\tc\tZuid-Holland\t52.12960\t4.65650\t",
            "Mûnein\tv\tFriesland\t53.21010\t5.94170\tMuntendam",
            "Op den Bosch\th\tLimburg\t51.20000\t5.90000\t",
            "Lunetten\tw\tUtrecht\t52.06239\t5.13550\t\tUtrecht",
            "Centrum\tw\tUtrecht\t52.09100\t5.11800\t\tUtrecht",
            "Centrum\tw\tNoord-Holland\t52.36824\t4.90066\t\tAmsterdam",
            "Centrumweg\th\tDrenthe\t52.80000\t6.50000\t",
            "Amsterdam\tc\tNoord-Holland\t52.37308\t4.89245\t",
            "Zuid\tw\tNoord-Holland\t52.33734\t4.89481\t\tAmsterdam",
            "Oud-Zuid\tw\tNoord-Holland\t52.35006\t4.86444\t\tAmsterdam",
            "Zuidas\tw\tNoord-Holland\t52.33778\t4.87344\t\tAmsterdam",
            "Zuid\tw\tUtrecht\t52.06562\t5.13182\t\tUtrecht",
            "kapotte regel",
            "Onbekend\tx\tUtrecht\t52.0\t5.0\t",
        )
    )

    private fun names(query: String, lat: Double? = null, lon: Double? = null) =
        index.search(query, lat, lon).map { "${it.name} (${it.province})" }

    @Test
    fun `kapotte regels worden overgeslagen`() {
        assertEquals(18, index.places.size)
    }

    @Test
    fun `wijk met de stad erbij`() {
        val lunetten = index.search("lunetten").single()
        assertEquals(PlaceKind.DISTRICT, lunetten.kind)
        assertEquals("Utrecht", lunetten.city)
        assertEquals("Wijk in Utrecht", lunetten.kindLabel)
        assertEquals("Dorp", index.search("amerongen").single().kindLabel)
    }

    @Test
    fun `wijk zoeken met de stad erachter`() {
        assertEquals(listOf("Centrum (Utrecht)"), names("centrum utrecht"))
        // Zonder stad: dichtstbij eerst, wijken na een buurtschap met dezelfde beginletters.
        assertEquals(
            listOf("Centrum (Noord-Holland)", "Centrum (Utrecht)", "Centrumweg (Drenthe)"),
            names("centrum", 52.37, 4.90),
        )
    }

    @Test
    fun `wijk zoeken met de stad ervoor`() {
        // Eerst de wijk die precies zo heet, dan wijken die ermee beginnen, dan met de woorden door elkaar.
        assertEquals(
            listOf("Zuid (Noord-Holland)", "Zuidas (Noord-Holland)", "Oud-Zuid (Noord-Holland)"),
            names("Amsterdam Zuid"),
        )
        assertEquals(listOf("Zuid (Noord-Holland)", "Oud-Zuid (Noord-Holland)", "Zuidas (Noord-Holland)"), names("zuid amsterdam"))
        assertEquals(listOf("Oud-Zuid (Noord-Holland)"), names("amsterdam oud zuid"))
        assertEquals(listOf("Oud-Zuid (Noord-Holland)"), names("zuid oud ams"))
        assertEquals(listOf("Zuid (Utrecht)"), names("utrecht zuid"))
        // Eén woord kan niet twee zoekwoorden dekken.
        assertEquals(emptyList<String>(), names("zuid zuid"))
    }

    @Test
    fun `begin van de naam, zonder hoofdletters`() {
        assertEquals(listOf("Amersfoort (Utrecht)", "Amerongen (Utrecht)"), names("AMER"))
    }

    @Test
    fun `woord midden in de naam`() {
        assertEquals(listOf("Alphen aan den Rijn (Zuid-Holland)"), names("rijn"))
        assertEquals(listOf("Alphen aan den Rijn (Zuid-Holland)"), names("aan den rijn"))
    }

    @Test
    fun `apostrof en koppelteken mogen weg`() {
        assertEquals(listOf("'s-Hertogenbosch (Noord-Brabant)"), names("s hertogenbosch"))
        assertEquals(listOf("'s-Hertogenbosch (Noord-Brabant)"), names("hertogenbosch"))
        assertEquals(listOf("'s-Hertogenbosch (Noord-Brabant)"), names("'s-Hert"))
    }

    @Test
    fun `andere naam telt ook`() {
        assertEquals(listOf("Den Haag (Zuid-Holland)"), names("gravenhage"))
        // Andere naam die ermee begint gaat vóór een woord midden in de echte naam.
        assertEquals(listOf("'s-Hertogenbosch (Noord-Brabant)", "Op den Bosch (Limburg)"), names("den bosch"))
        // Maar na echte namen die ermee beginnen.
        assertEquals(
            listOf(
                "Den Haag (Zuid-Holland)", "Den Ham (Overijssel)", "Den Ham (Groningen)",
                "'s-Hertogenbosch (Noord-Brabant)", "Alphen aan den Rijn (Zuid-Holland)", "Op den Bosch (Limburg)",
            ),
            names("den"),
        )
    }

    @Test
    fun `accenten tellen niet mee`() {
        assertEquals(listOf("Mûnein (Friesland)"), names("munein"))
    }

    @Test
    fun `zelfde naam en soort - dichtstbijzijnde eerst`() {
        val ham = index.places.filter { it.name == "Den Ham" }
        val nearGroningen = index.search("den ham", 53.2, 6.5)
        assertEquals(PlaceKind.VILLAGE, nearGroningen.first().kind) // dorp gaat vóór buurtschap
        assertTrue(nearGroningen.containsAll(ham))
        val twoHamlets = PlaceIndex(
            listOf(
                Place("Veld", PlaceKind.HAMLET, "Drenthe", 52.8, 6.6),
                Place("Veld", PlaceKind.HAMLET, "Limburg", 51.0, 5.9),
            )
        )
        assertEquals("Limburg", twoHamlets.search("veld", 51.2, 5.8).first().province)
        assertEquals("Drenthe", twoHamlets.search("veld", 52.5, 6.5).first().province)
    }

    @Test
    fun `lege zoekterm geeft niets`() {
        assertTrue(index.search("  ").isEmpty())
        assertTrue(index.search("-").isEmpty())
    }
}
