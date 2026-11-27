package nl.fietsknooppunt.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import nl.fietsknooppunt.navigation.Announcement
import nl.fietsknooppunt.navigation.VoiceSettings

/** Hoe er genavigeerd wordt. */
enum class NavigationMode(val keepScreenOn: Boolean, val voice: Boolean) {
    /** Kaart en aanwijzingen op het scherm; het scherm blijft aan. */
    SCREEN(keepScreenOn = true, voice = false),
    /** Op het scherm én hardop. */
    SCREEN_AND_VOICE(keepScreenOn = true, voice = true),
    /** Alleen hardop; het scherm mag uit. */
    VOICE_ONLY(keepScreenOn = false, voice = true),
}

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
        )
    )
    /** Welke meldingen hardop gezegd worden tijdens het navigeren. */
    val voice: StateFlow<VoiceSettings> = _voice.asStateFlow()

    fun setAnnouncement(announcement: Announcement, on: Boolean) {
        val current = _voice.value
        saveVoice(current.copy(enabled = if (on) current.enabled + announcement else current.enabled - announcement))
    }

    fun setDistanceEveryKm(km: Int) = saveVoice(_voice.value.copy(distanceEveryKm = km))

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
            .apply()
        _voice.value = voice
    }

    private companion object {
        const val KEY_MODE = "navigatiemodus"
        const val KEY_VOICE_ON = "meldingen_aan"
        const val KEY_DISTANCE_KM = "afstand_melding_km"
        const val KEY_WARN_M = "vooraankondiging_m"
    }
}
