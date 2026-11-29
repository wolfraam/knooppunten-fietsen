package io.github.wolfraam.knooppunten

import io.github.wolfraam.knooppunten.data.Place
import io.github.wolfraam.knooppunten.data.PlaceIndex
import io.github.wolfraam.knooppunten.data.PlaceKind
import io.github.wolfraam.knooppunten.data.RouteNames
import io.github.wolfraam.knooppunten.data.nearest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RouteNamesTest {
    private val places = PlaceIndex(
        listOf(
            Place("Hilversum", PlaceKind.TOWN, "Noord-Holland", 52.2242, 5.1758),
            Place("Baarn", PlaceKind.TOWN, "Utrecht", 52.2117, 5.2878),
            Place("De Hooge Vuursche", PlaceKind.HAMLET, "Utrecht", 52.1810, 5.2340),
            Place("Lage Vuursche", PlaceKind.VILLAGE, "Utrecht", 52.1797, 5.2108),
        ),
    )

    @Test
    fun startAndEndInDifferentPlaces() {
        assertEquals(
            "Hilversum – Baarn",
            RouteNames.name(places, 52.225 to 5.17, 52.21 to 5.29, "55", "31"),
        )
    }

    @Test
    fun loopInOnePlace() {
        assertEquals(
            "Rondje Hilversum",
            RouteNames.name(places, 52.225 to 5.17, 52.23 to 5.18, "55", "31"),
        )
    }

    @Test
    fun noPlaceNearbyUsesNodeNumbers() {
        assertEquals("55 → 31", RouteNames.name(places, 53.5 to 6.5, 52.21 to 5.29, "55", "31"))
    }

    @Test
    fun prefersVillageOverCloserHamlet() {
        // Vlak bij het gehucht, maar het dorp ligt ook binnen de voorkeursafstand.
        assertEquals("Lage Vuursche", places.nearest(52.1812, 5.2330)?.name)
    }

    @Test
    fun hamletWhenNothingBiggerIsNear() {
        val only = PlaceIndex(listOf(Place("Gehucht", PlaceKind.HAMLET, "Drenthe", 52.8, 6.5)))
        assertEquals("Gehucht", only.nearest(52.81, 6.51)?.name)
        assertNull(only.nearest(53.5, 6.5))
    }

    @Test
    fun districtsDoNotNameRoutes() {
        val utrecht = PlaceIndex(
            listOf(
                Place("Utrecht", PlaceKind.CITY, "Utrecht", 52.0908, 5.1222),
                Place("Lunetten", PlaceKind.DISTRICT, "Utrecht", 52.0624, 5.1355, city = "Utrecht"),
            ),
        )
        assertEquals("Utrecht", utrecht.nearest(52.0624, 5.1355)?.name)
    }
}
