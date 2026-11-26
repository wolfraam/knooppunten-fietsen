package nl.fietsknooppunt.ui.edit

import org.osmdroid.tileprovider.tilesource.XYTileSource

/**
 * Achtergrondkaart van het Kadaster (BRT-Achtergrondkaart via PDOK): open data, geen API-sleutel.
 * Dekt alleen Nederland; buiten Nederland levert PDOK lege tegels.
 */
object PdokTiles {
    private const val BASE = "https://service.pdok.nl/brt/achtergrondkaart/wmts/v2_0"
    private const val ATTRIBUTION = "Kaartgegevens © Kadaster · Knooppunten © OpenStreetMap-bijdragers"

    private fun variant(name: String) = XYTileSource(
        "PDOK-$name",
        6,
        19,
        256,
        ".png",
        arrayOf("$BASE/$name/EPSG:3857/"),
        ATTRIBUTION,
    )

    val PASTEL = variant("pastel")
}
