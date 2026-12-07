package io.rahvane.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener

/** Explicit pre-departure preview; never subscribes to location updates. */
internal class SpeechPreview(context: Context) {
    private val context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private var generation = 0L

    fun stop() {
        generation++
        main.removeCallbacksAndMessages(null)
        val previous = engine
        engine = null
        if (previous != null) {
            runCatching { previous.stop() }
            runCatching { previous.shutdown() }
        }
    }

    fun play(text: String, onStatus: (String) -> Unit) {
        stop()
        val ticket = generation
        fun finish(message: String) {
            if (ticket != generation) return
            stop()
            onStatus(message)
        }
        val unavailable = "صدای فارسی آفلاین در دسترس نیست."
        onStatus("در حال آماده‌سازی پیش‌نمایش صوتی")
        try {
            engine = TextToSpeech(context) { status ->
                main.post {
                    if (ticket != generation) return@post
                    val tts = engine ?: return@post
                    try {
                        val voice = if (status == TextToSpeech.SUCCESS) tts.voices.orEmpty()
                            .filter {
                                isPreviewVoice(it.locale.language, it.isNetworkConnectionRequired,
                                    TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED in it.features.orEmpty())
                            }.maxByOrNull { it.quality } else null
                        if (voice == null || tts.setVoice(voice) != TextToSpeech.SUCCESS ||
                            tts.voice?.name != voice.name) {
                            finish(unavailable)
                            return@post
                        }
                        val listener = object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) = Unit
                            override fun onDone(utteranceId: String?) {
                                main.post { finish("پیش‌نمایش صوتی تمام شد.") }
                            }
                            @Deprecated("Deprecated in Java")
                            override fun onError(utteranceId: String?) {
                                main.post { finish(unavailable) }
                            }
                        }
                        if (tts.setOnUtteranceProgressListener(listener) != TextToSpeech.SUCCESS ||
                            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "rahvane-preview") != TextToSpeech.SUCCESS) {
                            finish(unavailable)
                        }
                    } catch (_: RuntimeException) {
                        finish(unavailable)
                    }
                }
            }
        } catch (_: RuntimeException) {
            finish(unavailable)
        }
        main.postDelayed({ finish(unavailable) }, 15_000)
    }
}
