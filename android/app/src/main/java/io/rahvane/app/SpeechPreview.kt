package io.rahvane.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener

/** Installed local Persian voice only; owns one bounded utterance and its audio focus. */
internal class SpeechPreview(context: Context) {
    private val context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private var generation = 0L
    private val audio = this.context.getSystemService(AudioManager::class.java)
    private var focus: AudioFocusRequest? = null
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

    fun stop() {
        generation++
        main.removeCallbacksAndMessages(null)
        focus?.let { runCatching { audio.abandonAudioFocusRequest(it) } }
        focus = null
        val previous = engine
        engine = null
        if (previous != null) {
            runCatching { previous.stop() }
            runCatching { previous.shutdown() }
        }
    }

    fun play(
        text: String, volume: Float = 1f, eligible: () -> Boolean = { true },
        onStatus: (String) -> Unit,
    ) {
        stop()
        val ticket = generation
        fun finish(message: String) {
            if (ticket != generation) return
            stop()
            onStatus(message)
        }
        val unavailable = "صدای فارسی آفلاین در دسترس نیست."
        require(volume.isFinite() && volume in 0f..1f)
        if (!eligible() || volume == 0f) return
        onStatus("در حال آماده‌سازی صدای فارسی آفلاین")
        try {
            engine = TextToSpeech(context) { status ->
                main.post {
                    if (ticket != generation) return@post
                    if (!eligible()) {
                        finish("اعلام صوتی دیگر معتبر نیست.")
                        return@post
                    }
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
                                main.post { finish("اعلام صوتی پایان یافت.") }
                            }
                            @Deprecated("Deprecated in Java")
                            override fun onError(utteranceId: String?) {
                                main.post { finish(unavailable) }
                            }
                        }
                        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                            .setAudioAttributes(attributes)
                            .setOnAudioFocusChangeListener({ change ->
                                if (change < 0 && ticket == generation) finish("پخش صوتی متوقف شد.")
                            }, main)
                            .setAcceptsDelayedFocusGain(false).build()
                        if (audio.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                            finish("صدا در دسترس نیست؛ راهنمای متنی را بررسی کنید.")
                            return@post
                        }
                        focus = request
                        val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume) }
                        if (!eligible() || tts.setAudioAttributes(attributes) != TextToSpeech.SUCCESS ||
                            tts.setOnUtteranceProgressListener(listener) != TextToSpeech.SUCCESS ||
                            tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, "rahvane-guidance-$ticket") != TextToSpeech.SUCCESS) {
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
        val guard = object : Runnable {
            override fun run() {
                if (ticket != generation) return
                if (!eligible()) finish("اعلام صوتی دیگر معتبر نیست.")
                else main.postDelayed(this, 250)
            }
        }
        if (ticket == generation) {
            main.postDelayed(guard, 250)
            main.postDelayed({ finish(unavailable) }, 15_000)
        }
    }
}
