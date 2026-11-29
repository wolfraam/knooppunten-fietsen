package io.github.wolfraam.knooppunten.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import io.github.wolfraam.knooppunten.navigation.Announcement
import io.github.wolfraam.knooppunten.navigation.VoiceSettings

/** Hoe er genavigeerd wordt. */
enum class NavigationMode(val keepScreenOn: Boolean, val voice: Boolean) {
    /** Kaart en aanwijzingen op het scherm; het scherm blijft aan. */
    SCREEN(keepScreenOn = true, voice = false),
    /** Op het scherm én hardop. */
    SCREEN_AND_VOICE(keepScreenOn = true, voice = true),
    /** Alleen hardop; het scherm mag uit. */
    VOICE_ONLY(keepScreenOn = false, voice = true),
}

/** Laatst bekeken stuk van de bewerkkaart. */
data class MapArea(val lat: Double, val lon: Double, val zoom: Double)

/** Instellingen van de app, bewaard in SharedPreferences. */
class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("instellingen", Context.MODE_PRIVATE)

    private val _navigationMode = MutableStateFlow(
        prefs.getString(KEY_MODE, null)?.let { name -> NavigationMode.entries.firstOrNull { it.name == name } }
            ?: NavigationMode.SCREEN
    )
    val navigationMode: StateFlow<NavigationMode> = _navigationMode.asStateFlow()

    fun setNavigationMode(mode: NavigationMode) {
        prefs.edit().putString(KEY_MODE, mode.name).apply()
        _navigationMode.value = mode
    }

    /**
     * Spraak aan of uit vanuit het navigatiescherm. Uit wordt "op het scherm" (het scherm moet dan
     * aan blijven); aan gaat terug naar de spraakstand van daarvoor, of anders "op het scherm en hardop".
     */
    fun setVoiceOn(on: Boolean) {
        val current = _navigationMode.value
        if (current.voice == on) return
        if (on) {
            val last = prefs.getString(KEY_LAST_VOICE_MODE, null)
                ?.let { name -> NavigationMode.entries.firstOrNull { it.name == name && it.voice } }
            setNavigationMode(last ?: NavigationMode.SCREEN_AND_VOICE)
        } else {
            prefs.edit().putString(KEY_LAST_VOICE_MODE, current.name).apply()
            setNavigationMode(NavigationMode.SCREEN)
        }
    }

    private val _voice = MutableStateFlow(
        VoiceSettings(
            enabled = prefs.getStringSet(KEY_VOICE_ON, null)
                ?.mapNotNullTo(HashSet()) { name -> Announcement.entries.firstOrNull { it.name == name } }
                ?: Announcement.entries.toSet(),
            distanceEveryKm = prefs.getInt(KEY_DISTANCE_KM, VoiceSettings().distanceEveryKm)
                .takeIf { it in VoiceSettings.DISTANCE_CHOICES } ?: VoiceSettings().distanceEveryKm,
            warnAtM = prefs.getStringSet(KEY_WARN_M, null)
                ?.mapNotNullTo(HashSet()) { it.toIntOrNull()?.takeIf { m -> m in VoiceSettings.WARN_CHOICES } }
                ?.takeIf { it.isNotEmpty() }
                ?: VoiceSettings.DEFAULT_WARN_AT_M,
            offRouteRepeatS = prefs.getInt(KEY_OFF_ROUTE_REPEAT_S, VoiceSettings.DEFAULT_OFF_ROUTE_REPEAT_S)
                .takeIf { it in VoiceSettings.OFF_ROUTE_REPEAT_CHOICES } ?: VoiceSettings.DEFAULT_OFF_ROUTE_REPEAT_S,
        )
    )
    /** Welke meldingen hardop gezegd worden tijdens het navigeren. */
    val voice: StateFlow<VoiceSettings> = _voice.asStateFlow()

    fun setAnnouncement(announcement: Announcement, on: Boolean) {
        val current = _voice.value
        saveVoice(current.copy(enabled = if (on) current.enabled + announcement else current.enabled - announcement))
    }

    fun setDistanceEveryKm(km: Int) = saveVoice(_voice.value.copy(distanceEveryKm = km))

    fun setOffRouteRepeatS(seconds: Int) = saveVoice(_voice.value.copy(offRouteRepeatS = seconds))

    /** Zet een afstand voor de vooraankondiging aan of uit; de laatste blijft altijd aan. */
    fun setWarnAt(meters: Int, on: Boolean) {
        val current = _voice.value
        val warnAt = if (on) current.warnAtM + meters else current.warnAtM - meters
        if (warnAt.isEmpty()) return
        saveVoice(current.copy(warnAtM = warnAt))
    }

    private fun saveVoice(voice: VoiceSettings) {
        prefs.edit()
            .putStringSet(KEY_VOICE_ON, voice.enabled.mapTo(HashSet()) { it.name })
            .putInt(KEY_DISTANCE_KM, voice.distanceEveryKm)
            .putStringSet(KEY_WARN_M, voice.warnAtM.mapTo(HashSet()) { it.toString() })
            .putInt(KEY_OFF_ROUTE_REPEAT_S, voice.offRouteRepeatS)
            .apply()
        _voice.value = voice
    }

    /** Waar de bewerkkaart het laatst was; null als hij nog nooit gebruikt is. */
    var lastEditArea: MapArea?
        get() {
            if (!prefs.contains(KEY_AREA_LAT)) return null
            return MapArea(
                prefs.getFloat(KEY_AREA_LAT, 0f).toDouble(),
                prefs.getFloat(KEY_AREA_LON, 0f).toDouble(),
                prefs.getFloat(KEY_AREA_ZOOM, 0f).toDouble(),
            )
        }
        set(value) {
            if (value == null) return
            prefs.edit()
                .putFloat(KEY_AREA_LAT, value.lat.toFloat())
                .putFloat(KEY_AREA_LON, value.lon.toFloat())
                .putFloat(KEY_AREA_ZOOM, value.zoom.toFloat())
                .apply()
        }

    /** Deel van de hoogte dat de kaart krijgt op het bewerkscherm (de rest is de lijst). */
    var editMapFraction: Float
        get() = prefs.getFloat(KEY_MAP_FRACTION, DEFAULT_MAP_FRACTION)
        set(value) = prefs.edit().putFloat(KEY_MAP_FRACTION, value).apply()

    private val _askOfflineMap = MutableStateFlow(prefs.getBoolean(KEY_ASK_OFFLINE, true))
    /** Voor het navigeren vragen of de kaart gedownload moet worden als die er nog niet is. */
    val askOfflineMap: StateFlow<Boolean> = _askOfflineMap.asStateFlow()

    fun setAskOfflineMap(ask: Boolean) {
        prefs.edit().putBoolean(KEY_ASK_OFFLINE, ask).apply()
        _askOfflineMap.value = ask
    }

    companion object {
        const val DEFAULT_MAP_FRACTION = 0.55f

        private const val KEY_AREA_LAT = "bewerkkaart_lat"
        private const val KEY_AREA_LON = "bewerkkaart_lon"
        private const val KEY_AREA_ZOOM = "bewerkkaart_zoom"
        private const val KEY_MAP_FRACTION = "bewerkkaart_hoogte"
        private const val KEY_ASK_OFFLINE = "vraag_offline_kaart"
        private const val KEY_MODE = "navigatiemodus"
        private const val KEY_LAST_VOICE_MODE = "laatste_spraakmodus"
        private const val KEY_VOICE_ON = "meldingen_aan"
        private const val KEY_DISTANCE_KM = "afstand_melding_km"
        private const val KEY_WARN_M = "vooraankondiging_m"
        private const val KEY_OFF_ROUTE_REPEAT_S = "herhaal_van_route_s"
    }
}
