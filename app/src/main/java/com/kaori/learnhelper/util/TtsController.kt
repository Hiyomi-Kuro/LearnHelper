package com.kaori.learnhelper.util

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

class TtsController(context: Context) : TextToSpeech.OnInitListener {
    private var ready = false
    private var pendingText: String? = null
    private val tts = TextToSpeech(context.applicationContext, this)

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            ready = true
            tts.language = Locale.SIMPLIFIED_CHINESE
            pendingText?.let { speak(it) }
            pendingText = null
        }
    }

    fun configure(speed: Float, languageTag: String) {
        if (!ready) return
        tts.setSpeechRate(speed.coerceIn(0.5f, 2.0f))
        val locale = Locale.forLanguageTag(languageTag.ifBlank { "zh-CN" })
        if (tts.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE) tts.language = locale
    }

    fun speak(text: String) {
        if (text.isBlank()) return
        if (!ready) {
            pendingText = text
            return
        }
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "learnhelper_${System.currentTimeMillis()}")
    }

    fun stop() {
        pendingText = null
        tts.stop()
    }

    fun shutdown() {
        tts.stop()
        tts.shutdown()
    }
}
