package io.github.wolfraam.knooppunten.navigation

import java.util.Locale

/**
 * De route als GPX 1.1: het traject over de weg als track, en elk knooppunt als waypoint met
 * zijn nummer als naam. Zo is hij te gebruiken in fietscomputers en apps als Garmin of Komoot.
 */
fun buildGpx(name: String, track: RouteTrack): String = buildString {
    append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
    append("""<gpx version="1.1" creator="Knooppunten Fietsen" xmlns="http://www.topografix.com/GPX/1/1" """)
    append("""xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" """)
    append("""xsi:schemaLocation="http://www.topografix.com/GPX/1/1 http://www.topografix.com/GPX/1/1/gpx.xsd">""").append('\n')
    append("  <metadata>\n")
    append("    <name>").append(xml(name)).append("</name>\n")
    append("    <desc>").append(xml(describe(track))).append("</desc>\n")
    append("  </metadata>\n")
    for (k in track.knooppunten) {
        append("  <wpt ").append(coordinates(k.lat, k.lon)).append(">\n")
        append("    <name>").append(xml(k.ref)).append("</name>\n")
        append("    <desc>Knooppunt ").append(xml(k.ref)).append("</desc>\n")
        append("    <type>Fietsknooppunt</type>\n")
        append("  </wpt>\n")
    }
    append("  <trk>\n")
    append("    <name>").append(xml(name)).append("</name>\n")
    append("    <type>cycling</type>\n")
    append("    <trkseg>\n")
    for (i in 0 until track.vertexCount) {
        append("      <trkpt ").append(coordinates(track.lat(i), track.lon(i))).append("/>\n")
    }
    append("    </trkseg>\n")
    append("  </trk>\n")
    append("</gpx>\n")
}

/** Bestandsnaam voor de route, zonder tekens die bestandssystemen weigeren. */
fun gpxFileName(name: String): String {
    val clean = name.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_").trim().trim('.')
    return (clean.ifEmpty { "route" }).take(80) + ".gpx"
}

private fun describe(track: RouteTrack): String =
    "${formatDistance(track.length)} via knooppunten " + track.knooppunten.joinToString(" – ") { it.ref }

private fun coordinates(lat: Double, lon: Double): String =
    String.format(Locale.ROOT, "lat=\"%.6f\" lon=\"%.6f\"", lat, lon)

private fun xml(text: String): String = buildString(text.length) {
    for (c in text) when (c) {
        '&' -> append("&amp;")
        '<' -> append("&lt;")
        '>' -> append("&gt;")
        '"' -> append("&quot;")
        '\'' -> append("&apos;")
        else -> if (c >= ' ' || c == '\t' || c == '\n') append(c)
    }
}
