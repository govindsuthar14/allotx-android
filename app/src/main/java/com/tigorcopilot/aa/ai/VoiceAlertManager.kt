package com.tigorcopilot.aa.ai

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Speaks road hazard & AI Mechanic alerts while smoothly ducking
 * music on the Tigor's Harman 8-speaker audio system.
 */
class VoiceAlertManager(context: Context) : TextToSpeech.OnInitListener {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var tts: TextToSpeech? = TextToSpeech(context.applicationContext, this)
    private var ready = false
    private var lastAlertMs = 0L

    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        ).build()

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("en", "IN")
            tts?.setSpeechRate(1.02f)
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    audioManager.abandonAudioFocusRequest(focusRequest)
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    audioManager.abandonAudioFocusRequest(focusRequest)
                }
            })
            ready = true
        }
    }

    fun speak(message: String, force: Boolean = false) {
        if (!ready || message.isBlank()) return
        val now = System.currentTimeMillis()
        if (!force && now - lastAlertMs < 7000L) return
        lastAlertMs = now
        audioManager.requestAudioFocus(focusRequest)
        tts?.speak(message, TextToSpeech.QUEUE_FLUSH, null, "tigor_${now}")
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        audioManager.abandonAudioFocusRequest(focusRequest)
    }
}
