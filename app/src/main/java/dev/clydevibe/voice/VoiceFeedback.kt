package dev.clydevibe.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/** Process-wide speech output for explicit Hey Clyde responses. */
object VoiceFeedback {
    @Volatile private var engine: TextToSpeech? = null
    @Volatile private var ready = false
    @Volatile private var pending: String? = null

    @Synchronized
    fun speak(context: Context, message: String) {
        if (message.isBlank()) return
        val current = engine
        if (current != null && ready) {
            current.speak(message, TextToSpeech.QUEUE_FLUSH, null, "clydevibe-voice")
            return
        }
        pending = message
        if (current == null) {
            try {
                engine = TextToSpeech(context.applicationContext) { result ->
                    synchronized(this) {
                        val created = engine ?: return@synchronized
                        if (result == TextToSpeech.SUCCESS) {
                            val languageResult = created.setLanguage(Locale.getDefault())
                            ready = languageResult != TextToSpeech.LANG_MISSING_DATA &&
                                languageResult != TextToSpeech.LANG_NOT_SUPPORTED
                            val queued = pending
                            pending = null
                            if (ready && !queued.isNullOrBlank()) {
                                created.speak(queued, TextToSpeech.QUEUE_FLUSH, null, "clydevibe-voice")
                            }
                        } else {
                            pending = null
                        }
                    }
                }
            } catch (_: Exception) {
                pending = null
            }
        }
    }

    @Synchronized
    fun stop() {
        try { engine?.stop() } catch (_: Exception) {}
    }
}
