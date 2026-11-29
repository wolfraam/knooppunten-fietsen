package io.github.wolfraam.knooppunten.navigation

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

enum class VoiceStatus {
    LOADING,
    READY,
    /** Er is spraak, maar geen Nederlandse stem: die moet nog geïnstalleerd worden. */
    NO_DUTCH,
    /** Geen spraakmachine op dit toestel. */
    UNAVAILABLE,
}

/**
 * Spreekt Nederlandse tekst uit via de spraakmachine van het toestel. Andere audio (muziek,
 * podcast) wordt tijdens het spreken zachter gezet. Roep [shutdown] aan als hij niet meer nodig is.
 */
class Speaker(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes)
        .build()

    private val _status = MutableStateFlow(VoiceStatus.LOADING)
    val status: StateFlow<VoiceStatus> = _status.asStateFlow()

    /** Wat gezegd moest worden voordat de spraakmachine klaar was. */
    private val waiting = ArrayList<String>()
    private val ids = AtomicInteger()
    private val speaking = AtomicInteger()
    private var tts: TextToSpeech? = null

    init {
        tts = TextToSpeech(context.applicationContext) { result ->
            val engine = tts
            if (result != TextToSpeech.SUCCESS || engine == null) {
                _status.value = VoiceStatus.UNAVAILABLE
                return@TextToSpeech
            }
            engine.setAudioAttributes(attributes)
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    Log.i(TAG, "begint $utteranceId")
                }
                override fun onDone(utteranceId: String?) {
                    Log.i(TAG, "klaar $utteranceId")
                    finished()
                }
                @Deprecated("Vervangen door onError(String, Int)")
                override fun onError(utteranceId: String?) = onError(utteranceId, TextToSpeech.ERROR)
                override fun onError(utteranceId: String?, errorCode: Int) {
                    Log.w(TAG, "fout $errorCode bij $utteranceId")
                    finished()
                }
                override fun onStop(utteranceId: String?, interrupted: Boolean) {
                    Log.i(TAG, "gestopt $utteranceId")
                    finished()
                }
            })
            val language = engine.setLanguage(DUTCH)
            _status.value = if (language == TextToSpeech.LANG_MISSING_DATA || language == TextToSpeech.LANG_NOT_SUPPORTED) {
                VoiceStatus.NO_DUTCH
            } else {
                VoiceStatus.READY
            }
            if (_status.value == VoiceStatus.READY) useOfflineVoice(engine)
            val queued = synchronized(waiting) { waiting.toList().also { waiting.clear() } }
            if (_status.value == VoiceStatus.READY) queued.forEach(::speak)
        }
    }

    /** Spreekt [text] uit na wat er al gezegd wordt; [interrupt] onderbreekt dat eerst. */
    fun speak(text: String, interrupt: Boolean = false) {
        val engine = tts
        if (engine == null || _status.value == VoiceStatus.LOADING) {
            synchronized(waiting) { waiting.add(text) }
            return
        }
        if (_status.value != VoiceStatus.READY) {
            Log.w(TAG, "geen stem (${_status.value}), niet gezegd: $text")
            return
        }
        if (speaking.getAndIncrement() == 0) audio.requestAudioFocus(focus)
        val mode = if (interrupt) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        val id = "zin-${ids.incrementAndGet()}"
        Log.i(TAG, "zegt $id: $text")
        val result = engine.speak(text, mode, Bundle(), id)
        if (result != TextToSpeech.SUCCESS) {
            Log.w(TAG, "spraakmachine weigert $id")
            finished()
        }
    }

    /**
     * Kiest een Nederlandse stem die op het toestel staat. Een stem die via internet spreekt, valt
     * midden in een zin weg als het bereik onderweg wegvalt. Zonder offline stem blijft de gewone.
     */
    private fun useOfflineVoice(engine: TextToSpeech) {
        val voices = try {
            engine.voices.orEmpty()
        } catch (e: RuntimeException) {
            // Sommige spraakmachines gooien hier een fout in plaats van een lege lijst te geven.
            Log.w(TAG, "stemmen opvragen mislukt", e)
            return
        }
        val offline = voices.filter { voice ->
            voice.locale.language == DUTCH.language &&
                !voice.isNetworkConnectionRequired &&
                TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in voice.features.orEmpty()
        }
        val best = offline.maxWithOrNull(
            compareBy<Voice>(
                { it.locale.country == DUTCH.country },
                { it.quality },
                { -it.latency },
            ),
        )
        if (best == null) {
            Log.i(TAG, "geen offline Nederlandse stem, gewone stem blijft (${engine.voice?.name})")
            return
        }
        if (best.name == engine.voice?.name) {
            Log.i(TAG, "stem ${best.name} is al offline")
            return
        }
        val result = engine.setVoice(best)
        Log.i(TAG, "stem ${best.name}: ${if (result == TextToSpeech.SUCCESS) "gekozen" else "geweigerd"}")
    }

    private fun finished() {
        if (speaking.decrementAndGet() <= 0) {
            speaking.set(0)
            audio.abandonAudioFocusRequest(focus)
        }
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        speaking.set(0)
        audio.abandonAudioFocusRequest(focus)
    }

    private companion object {
        val DUTCH: Locale = Locale.forLanguageTag("nl-NL")
        const val TAG = "Spraak"
    }
}
